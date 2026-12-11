package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;

/** Transfers clipboard text and prepares clipboard or character input for a single edit. */
final class SessionClipboard {
    private final Clipboard clipboard;
    private final LongSupplier size;
    private final LongFunction<Byte> read;
    private final BiConsumer<long[], byte[]> edit;

    SessionClipboard(Clipboard clipboard, LongSupplier size, LongFunction<Byte> read,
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

    void copyByte(long index) {
        clipboard.setContents(new StringSelection(HexFormat.of().withUpperCase().toHexDigits(read.apply(index))), null);
    }

    void copyRegion(long originRow, int originColumn, int rowCount, int columnCount, int recordWidth) {
        TsvCopy.Region region = TsvCopy.region(
                originRow, originColumn, rowCount, columnCount, recordWidth, size.getAsLong());
        clipboard.setContents(new StringSelection(TsvCopy.tsv(region, read)), null);
    }

    PasteResult paste(long originRow, int originColumn, int recordWidth) {
        if (originRow < 0 || originColumn < 0) throw new IllegalArgumentException();
        try {
            if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) return PasteResult.noText();
            Object data = clipboard.getData(DataFlavor.stringFlavor);
            if (!(data instanceof String text)) return PasteResult.noText();
            return pasteText(text, originRow, originColumn, recordWidth);
        } catch (UnsupportedFlavorException | IOException | IllegalStateException e) {
            return PasteResult.noText();
        }
    }

    /** Applies a finished {@link TsvPaste} plan. A rejection never reaches the edit callback. */
    private PasteResult pasteText(String text, long originRow, int originColumn, int recordWidth) {
        TsvPaste.Plan plan = TsvPaste.plan(text, originRow, originColumn, recordWidth, size.getAsLong());
        if (plan.result().kind() != PasteResult.Kind.APPLIED) return plan.result();
        if (plan.indexes().length > 0) edit.accept(plan.indexes(), plan.values());
        return plan.result();
    }
}
