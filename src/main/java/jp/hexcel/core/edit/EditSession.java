package jp.hexcel.core.edit;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import jp.hexcel.core.AtomicReplaceException;
import jp.hexcel.core.WrapLayout;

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
    private final SessionClipboard clipboard;
    private LogicalBytes bytes;
    private final EditHistory history;
    private long revision;

    public EditSession(ByteSource source, ClipboardPort clipboard) {
        this(source, clipboard, EditHistory.MEMORY_BUDGET, EditHistory.INLINE_LIMIT, null);
    }

    /** @param spillDirectory temp history location; null creates one on the first spill. */
    EditSession(ByteSource source, ClipboardPort clipboard, long memoryBudget, int inlineLimit, Path spillDirectory) {
        this.source = Objects.requireNonNull(source);
        this.clipboard = new SessionClipboard(clipboard, this::size, this::get, this::edit);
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
        return clipboard.commitText(index, recordWidth, charset, text);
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
        clipboard.copyByte(index);
    }

    /**
     * Copies a rectangle as uppercase hex TSV. Padding cells are empty fields.
     * Rows are separated by LF. Only a final empty one-column row needs an explicit termination
     * to distinguish it from a single trailing line break.
     * {@link TsvCopy} chooses the cells and renders the text. This method only publishes it.
     */
    public void copyRegion(long originRow, int originColumn, int rowCount, int columnCount, int recordWidth) {
        clipboard.copyRegion(originRow, originColumn, rowCount, columnCount, recordWidth);
    }

    /**
     * Pastes clipboard TSV at the top-left cell. Every field is checked before any byte changes,
     * including fields past the record's right edge or the end of the file. A blank field does not
     * overwrite. Valid fields that do not fit are dropped and reported. Fitting changes are one undo
     * step. A rejected paste leaves content, the unsaved flag, and redo unchanged.
     */
    public PasteResult paste(long originRow, int originColumn, int recordWidth) {
        return clipboard.paste(originRow, originColumn, recordWidth);
    }

    /**
     * Uses ordinary anchor paste for a single cell; otherwise fills the selection from a validated
     * source rectangle. An incompatible or out-of-range selection causes no writes.
     */
    public PasteResult paste(long originRow, int originColumn, int recordWidth, int rows, int columns) {
        return clipboard.paste(originRow, originColumn, recordWidth, rows, columns);
    }

    /** Reads the Unicode clipboard snapshot for an explicitly chosen text paste. */
    public String readTextPasteClipboard() {
        return clipboard.readTextPasteClipboard();
    }

    /** Plans text edits without creating an edit command or touching HEX paste. */
    public TextPastePlan prepareTextPaste(TextPasteInput input, TextPastePlan.Target target,
            List<TextPastePlan.Slot> mapping, TextPastePlan.Tail tail, Charset charset) throws TextPasteException {
        return TextPastePlan.prepare(input, target, mapping, tail, charset, size(), this::get);
    }

    /** An accepted plan is a single history command; a stale plan never reaches the edit path. */
    public boolean applyTextPaste(TextPastePlan plan, long expectedRevision, long expectedSize) {
        if (revision != expectedRevision || size() != expectedSize) return false;
        if (plan.changedBytes() != 0) edit(plan.indexes(), plan.values());
        return true;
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
