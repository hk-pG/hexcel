package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Objects;

/**
 * The UI issues editing intents here and never receives writable storage.
 * <p>
 * {@link #edit} writes any number of bytes as one command. {@link #insertRecord} splices a row of
 * 0x20 after a logical row and records the splice, not a copy of the bytes that slide forward.
 * Payloads stay in memory until the retained history passes 1 MiB, and a single command larger
 * than 64 KiB is written out immediately. Older commands then move to a temp directory so the
 * history has no count limit and lasts until {@link #close()}. If that directory cannot be
 * allocated, the edit is refused: content, the unsaved flag, and redo stay as they were. An edit
 * whose values already match is ignored the same way.
 * <p>
 * {@link #save} writes the current bytes to a temp file in the target directory, then replaces the
 * target atomically. Only after that replacement does the saved file become the comparison baseline.
 * History stays until {@link #close()}. A failure before replacement preserves the target, edits,
 * and history. If replacement succeeds but reopening fails, the target has already changed and
 * the session keeps its previous comparison baseline. An unsupported atomic replace throws
 * {@link AtomicReplaceException} and does not fall back to a non-atomic overwrite.
 */
public final class EditSession implements AutoCloseable {
    private ByteSource source;
    private Path boundPath;
    private final Clipboard clipboard;
    private LogicalBytes bytes;
    private final EditHistory history;
    private long revision;

    public EditSession(ByteSource source, Clipboard clipboard) {
        this(source, clipboard, EditHistory.MEMORY_BUDGET, EditHistory.INLINE_LIMIT, null);
    }

    /** @param spillDirectory temp history location; null creates one on the first spill. */
    EditSession(ByteSource source, Clipboard clipboard, long memoryBudget, int inlineLimit, Path spillDirectory) {
        this.source = Objects.requireNonNull(source);
        this.clipboard = Objects.requireNonNull(clipboard);
        this.bytes = new LogicalBytes(source);
        this.history = new EditHistory(memoryBudget, inlineLimit, spillDirectory);
    }

    public long size() { return bytes.size(); }

    public boolean dirty() { return bytes.dirty(); }

    public boolean changed(long index) { return bytes.changed(index); }

    /** File this session last opened or successfully saved, or null when the bytes have no path. */
    public Path file() {
        return boundPath;
    }

    /** Records the file {@code source} reads. Null clears it. */
    public void bind(Path path) {
        boundPath = path == null ? null : path.toAbsolutePath().normalize();
    }

    /** Increases only when stored bytes change, so a search can drop a stale hit. */
    public long revision() {
        return revision;
    }

    /**
     * Writes the current bytes over {@code target}. The path and the comparison baseline change
     * after the temp file has been atomically renamed into place and the saved file can be opened.
     * The saved file inherits the original file's mode when that file is still there.
     */
    public void save(Path target) throws IOException {
        save(target, SaveIo.STANDARD);
    }

    void save(Path target, SaveIo io) throws IOException {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(io, "io");
        Path userPath = target.toAbsolutePath().normalize();
        var save = new SessionSave(io, boundPath, source);
        Path replaced = save.replace(userPath, bytes, this::reopenBound);
        rebase(save.openSaved(replaced));
        boundPath = userPath;
        save.closePrevious(source);
    }

    public byte get(long index) { return bytes.get(index); }

    public void overwrite(long index, byte value) {
        edit(new long[] { index }, new byte[] { value });
    }

    /**
     * Overwrites the bytes at {@code index} with {@code text} in {@code charset}, as one undo step.
     * The whole string is encoded and checked before any byte changes. Unmappable text, a write that
     * would leave the current record, or a write past the end of the file is rejected. A rejection,
     * or an encoding that already matches, leaves content, the unsaved flag, and redo unchanged.
     */
    public TextCommit commitText(long index, int recordWidth, Charset charset, String text) {
        byte[] encoded = RecordText.encode(text, charset);
        if (encoded == null || index < 0 || index >= size()) return TextCommit.rejected();
        if (encoded.length > 0 && !fitsInRecord(index, encoded.length, recordWidth)) return TextCommit.rejected();
        for (int i = 0; i < encoded.length; i++) {
            if (get(index + i) != encoded[i]) {
                var indexes = new long[encoded.length];
                for (int n = 0; n < encoded.length; n++)
                    indexes[n] = index + n;
                edit(indexes, encoded);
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
            return Math.addExact(index, length) <= size();
        } catch (ArithmeticException e) {
            return false;
        }
    }

    /**
     * Confirms every byte as one undo step. Indexes must be unique and inside the file.
     * A rejected call leaves content, the unsaved flag, and redo unchanged.
     */
    public void edit(long[] indexes, byte[] values) {
        Objects.requireNonNull(indexes, "indexes");
        Objects.requireNonNull(values, "values");
        if (indexes.length != values.length) throw new IllegalArgumentException("位置と値の件数が一致しません");
        var seen = new HashSet<Long>();
        var index = new long[indexes.length];
        var original = new byte[indexes.length];
        var before = new byte[indexes.length];
        var after = new byte[indexes.length];
        int count = 0;
        for (int i = 0; i < indexes.length; i++) {
            long at = indexes[i];
            if (!seen.add(at)) throw new IllegalArgumentException("同じ位置が複数あります: " + at);
            byte baseline = bytes.baseline(at);
            byte prior = bytes.get(at);
            if (prior == values[i]) continue;
            index[count] = at;
            original[count] = baseline;
            before[count] = prior;
            after[count] = values[i];
            count++;
        }
        if (count == 0) return;
        byte[] payload = EditPayload.values(count, index, original, before, after);
        EditCommand incoming = new EditCommand(index[0], payload, false);
        history.apply(bytes, incoming);
        revision++;
    }

    /**
     * Inserts {@code width} bytes of 0x20 immediately after logical row {@code afterRow}, as one
     * undo step. A short final row is filled with 0x20 before the new row is added, and that
     * padding is part of the same step. An empty file ignores {@code afterRow} and gains its
     * first row. Returns the first byte of the new row. A rejected call leaves content, the
     * unsaved flag, and redo unchanged.
     */
    public long insertRecord(long afterRow, int width) {
        WrapLayout layout = new WrapLayout(width);
        long fileSize = bytes.size();
        long at;
        int pad;
        if (fileSize == 0) {
            at = 0;
            pad = 0;
        } else {
            if (afterRow < 0 || afterRow >= layout.rows(fileSize)) throw new IndexOutOfBoundsException();
            long start = layout.index(afterRow, 0, fileSize);
            long rowLimit = Math.addExact(start, (long) width);
            long rowEnd = Math.min(rowLimit, fileSize);
            pad = Math.toIntExact(rowLimit - rowEnd);
            at = rowEnd;
        }
        int count = Math.addExact(pad, width);
        Math.addExact(fileSize, count);
        long caret = Math.addExact(at, pad);
        EditCommand incoming = new EditCommand(caret, EditPayload.insertion(at, count), true);
        history.apply(bytes, incoming);
        revision++;
        return caret;
    }

    /**
     * Deletes every full row of the inclusive logical range {@code firstRow..lastRow} at
     * {@code width}, as one undo step. Byte range comes from {@link WrapLayout}; a short final
     * row removes only its existing bytes; a range covering every row empties the file.
     * Bytes that only slide forward are not marked changed; retained overwritten bytes keep
     * their marks. Unsaved inserted bytes inside the range are removed and restored by undo.
     * A rejected call leaves content, the unsaved flag, and redo unchanged.
     * Returns the logical byte to reveal afterwards, or -1 when nothing is selected.
     */
    public long deleteRecords(long firstRow, long lastRow, int width) {
        WrapLayout layout = new WrapLayout(width);
        WrapLayout.Range range = layout.recordRange(firstRow, lastRow, bytes.size());
        long at = range.start();
        long count = range.end() - range.start();
        byte[] payload = EditPayload.deletion(at, count);
        // First removed byte if a following record remains, otherwise the last remaining row start.
        long newSize = bytes.size() - count;
        long cursor;
        if (newSize == 0) {
            cursor = -1;
        } else if (at < newSize) {
            cursor = at;
        } else {
            cursor = layout.index(layout.row(newSize - 1), 0, newSize);
        }
        EditCommand incoming = new EditCommand(at, payload, cursor);
        history.apply(bytes, incoming);
        revision++;
        return cursor;
    }

    public long undo() {
        return replay(false);
    }

    public long redo() {
        return replay(true);
    }

    private long replay(boolean forward) {
        var anchor = history.replay(bytes, forward);
        if (anchor.isEmpty()) return -1;
        revision++;
        return placed(anchor.getAsLong());
    }

    /** An insertion caret can sit past the end once that row has been removed. */
    private long placed(long index) {
        long n = bytes.size();
        if (index < 0 || n <= 0) return -1;
        return Math.min(index, n - 1);
    }

    public void copyByte(long index) {
        clipboard.setContents(new StringSelection(HexFormat.of().withUpperCase().toHexDigits(get(index))), null);
    }

    /**
     * Copies a rectangle as uppercase hex TSV. Padding cells are empty fields.
     * Rows are separated by LF, and a trailing line break is not added.
     * {@link TsvCopy} chooses the cells and renders the text. This method only publishes it.
     */
    public void copyRegion(long originRow, int originColumn, int rowCount, int columnCount, int recordWidth) {
        TsvCopy.Region region = TsvCopy.region(
                originRow, originColumn, rowCount, columnCount, recordWidth, size());
        clipboard.setContents(new StringSelection(TsvCopy.tsv(region, this::get)), null);
    }

    /**
     * Pastes clipboard TSV at the top-left cell. Every field is checked before any byte changes,
     * including fields past the record's right edge or the end of the file. A blank field does not
     * overwrite. Valid fields that do not fit are dropped and reported. Fitting changes are one undo
     * step. A rejected paste leaves content, the unsaved flag, and redo unchanged.
     */
    public PasteResult paste(long originRow, int originColumn, int recordWidth) {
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

    /** Applies a finished {@link TsvPaste} plan. A rejection never reaches {@link #edit}. */
    private PasteResult pasteText(String text, long originRow, int originColumn, int recordWidth) {
        TsvPaste.Plan plan = TsvPaste.plan(text, originRow, originColumn, recordWidth, size());
        if (plan.result().kind() != PasteResult.Kind.APPLIED) return plan.result();
        if (plan.indexes().length > 0) edit(plan.indexes(), plan.values());
        return plan.result();
    }

    /** The saved file is the new baseline. Applied inserts are part of it; undone inserts are not. */
    private void rebase(ByteSource fresh) {
        source = fresh;
        bytes = new LogicalBytes(fresh);
        history.acceptSavedBaseline();
    }

    private void reopenBound(Exception failure) {
        try {
            source = ByteSource.open(boundPath);
            bytes.rebind(source);
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
    }

    public void close() throws IOException {
        try {
            history.close();
        } finally {
            source.close();
        }
    }
}
