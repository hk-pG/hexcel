package jp.hexcel.core.edit;

import java.nio.charset.Charset;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import jp.hexcel.core.RecordText;
import jp.hexcel.core.WrapLayout;

/** Transfers clipboard text and prepares clipboard or character input for a single edit. */
final class SessionClipboard {
    private final ClipboardPort clipboard;
    private final LongSupplier size;
    private final LongFunction<Byte> read;
    private final BiConsumer<long[], byte[]> edit;

    SessionClipboard(ClipboardPort clipboard, LongSupplier size, LongFunction<Byte> read,
            BiConsumer<long[], byte[]> edit) {
        this.clipboard = Objects.requireNonNull(clipboard);
        this.size = size;
        this.read = read;
        this.edit = edit;
    }

    TextCommit commitText(long index, int recordWidth, Charset charset, String text) {
        byte[] encoded = RecordText.encode(text, charset);
        if (encoded == null || index < 0 || index >= size.getAsLong()) return TextCommit.rejected();
        if (encoded.length > 0 && !fitsInRecord(index, encoded.length, recordWidth)) return TextCommit.rejected();
        for (int i = 0; i < encoded.length; i++) {
            if (read.apply(index + i) != encoded[i]) {
                var indexes = new long[encoded.length];
                for (int n = 0; n < encoded.length; n++)
                    indexes[n] = index + n;
                edit.accept(indexes, encoded);
                return TextCommit.applied(encoded.length);
            }
        }
        return TextCommit.unchanged(encoded.length);
    }

    /** The encoded run must stay on this record and inside the file. */
    private boolean fitsInRecord(long index, int length, int recordWidth) {
        WrapLayout layout = new WrapLayout(recordWidth);
        if ((long) layout.column(index) + length > layout.width()) return false;
        try {
            return Math.addExact(index, length) <= size.getAsLong();
        } catch (ArithmeticException e) {
            return false;
        }
    }

    String readTextPasteClipboard() {
        try {
            return clipboard.text();
        } catch (IllegalStateException ex) {
            return null;
        }
    }

    void copyByte(long index) {
        clipboard.setText(HexFormat.of().withUpperCase().toHexDigits(read.apply(index)));
    }

    void copyRegion(long originRow, int originColumn, int rowCount, int columnCount, int recordWidth) {
        TsvCopy.Region region = TsvCopy.region(
                originRow, originColumn, rowCount, columnCount, recordWidth, size.getAsLong());
        String text = TsvCopy.tsv(region, read);
        // With one column, an empty final row has no tab to distinguish it from a line ending.
        // End the blank row explicitly so our usual single-terminator rule retains its shape.
        clipboard.setText(columnCount == 1 && text.endsWith("\n") ? text + "\n" : text);
    }

    PasteResult paste(long originRow, int originColumn, int recordWidth) {
        return paste(originRow, originColumn, recordWidth, 1, 1);
    }

    PasteResult paste(long originRow, int originColumn, int recordWidth, int rows, int columns) {
        if (originRow < 0 || originColumn < 0 || rows < 1 || columns < 1) throw new IllegalArgumentException();
        try {
            String text = clipboard.text();
            return text == null ? PasteResult.noText()
                    : pasteText(text, originRow, originColumn, recordWidth, rows, columns);
        } catch (IllegalStateException e) {
            return PasteResult.noText();
        }
    }

    /** Applies only a completely validated plan, as one edit. */
    private PasteResult pasteText(String text, long originRow, int originColumn, int recordWidth, int rows,
            int columns) {
        TsvPaste.Plan plan = TsvPaste.plan(text, originRow, originColumn, recordWidth, size.getAsLong(),
                rows, columns);
        if (plan.result().kind() == PasteResult.Kind.APPLIED && plan.indexes().length > 0)
            edit.accept(plan.indexes(), plan.values());
        return plan.result();
    }
}
