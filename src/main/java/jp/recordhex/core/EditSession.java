package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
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
 * History stays until {@link #close()}. A failure leaves the target, the edits, and the history as
 * they were. An atomic replace that the platform cannot do throws {@link AtomicReplaceException}
 * and does not fall back to a non-atomic overwrite.
 */
public final class EditSession implements AutoCloseable {
    static final int MEMORY_BUDGET = 1024 * 1024;
    static final int INLINE_LIMIT = 64 * 1024;

    private ByteSource source;
    private Path boundPath;
    private final Clipboard clipboard;
    private LogicalBytes bytes;
    private final ArrayDeque<EditCommand> undo = new ArrayDeque<>();
    private final ArrayDeque<EditCommand> redo = new ArrayDeque<>();
    private final HistorySpill spill;
    private final long memoryBudget;
    private final int inlineLimit;
    private long inlineBytes;
    private long revision;

    public EditSession(ByteSource source, Clipboard clipboard) {
        this(source, clipboard, MEMORY_BUDGET, INLINE_LIMIT, null);
    }

    /** @param spillDirectory temp history location; null creates one on the first spill. */
    EditSession(ByteSource source, Clipboard clipboard, long memoryBudget, int inlineLimit, Path spillDirectory) {
        this.source = Objects.requireNonNull(source);
        this.clipboard = Objects.requireNonNull(clipboard);
        this.bytes = new LogicalBytes(source);
        if (memoryBudget < 0 || inlineLimit < 1) throw new IllegalArgumentException();
        this.memoryBudget = memoryBudget;
        this.inlineLimit = inlineLimit;
        this.spill = new HistorySpill(spillDirectory);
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
     * only after the temp file has been atomically renamed into place.
     * The saved file inherits the original file's mode when that file is still there.
     */
    public void save(Path target) throws IOException {
        save(target, SaveIo.STANDARD);
    }

    void save(Path target, SaveIo io) throws IOException {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(io, "io");
        Path userPath = target.toAbsolutePath().normalize();
        Path replaced = replacedFile(userPath);
        Path temp = Files.createTempFile(directoryOf(replaced), ".record-hex-", ".tmp");
        var attempt = new SaveAttempt();
        try {
            io.write(temp, bytes);
            io.preservePermissions(temp, replaced, boundPath);
            attempt.replace(io, temp, replaced);
            adoptSaved(io, replaced, userPath);
            closePrevious(attempt.previous);
        } catch (Exception failure) {
            attempt.recover(temp, failure);
        }
    }

    /** The file whose bytes are replaced. A symlink names the link; the bytes live in its target. */
    private static Path replacedFile(Path userPath) throws IOException {
        if (Files.isDirectory(userPath)) throw new IOException("保存先がディレクトリです");
        return Files.isSymbolicLink(userPath) ? userPath.toRealPath() : userPath;
    }

    private static Path directoryOf(Path replaced) throws IOException {
        Path dir = replaced.getParent();
        if (dir == null) throw new IOException("保存先のディレクトリがありません");
        return dir;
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
        EditCommand incoming = EditCommand.inline(index[0], count, index, original, before, after);
        EditCommand stored = reserve(incoming);
        incoming.apply(bytes, true, spill);
        push(stored);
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
        EditCommand incoming = EditCommand.insertion(caret, at, count);
        EditCommand stored = reserve(incoming);
        incoming.apply(bytes, true, spill);
        stored.takeRuntimeFrom(incoming);
        push(stored);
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
        EditCommand incoming = EditCommand.deletion(at, at, count);
        EditCommand stored = reserve(incoming);
        incoming.apply(bytes, true, spill);
        stored.takeRuntimeFrom(incoming);
        // where to put the caret: first removed byte if a following record remains, else last remaining row start
        long newSize = bytes.size();
        long cursor;
        if (newSize == 0) {
            cursor = -1;
        } else if (at < newSize) {
            cursor = at;
        } else {
            cursor = layout.index(layout.row(newSize - 1), 0, newSize);
        }
        incoming.redoAnchor(cursor);
        stored.redoAnchor(cursor);
        push(stored);
        revision++;
        return cursor;
    }

    public long undo() {
        EditCommand command = undo.peekFirst();
        if (command == null) return -1;
        command.apply(bytes, false, spill);
        undo.removeFirst();
        redo.addFirst(command);
        revision++;
        return placed(command.anchor());
    }

    public long redo() {
        EditCommand command = redo.peekFirst();
        if (command == null) return -1;
        command.apply(bytes, true, spill);
        redo.removeFirst();
        undo.addFirst(command);
        revision++;
        return placed(command.redoAnchor());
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

    /**
     * Makes room for {@code incoming} before it is applied. Redo is discarded by {@link #push}
     * and is not spilled. Storage is published only after every temp write has succeeded.
     */
    private EditCommand reserve(EditCommand incoming) {
        try {
            var victims = new ArrayList<EditCommand>();
            boolean spillIncoming = spillPlan(incoming, victims);
            long[] tokens = storePayloads(victims);
            long incomingToken = spillIncoming ? spill.store(incoming.payload()) : -1;
            publish(victims, tokens);
            return spillIncoming ? incoming.spilled(incomingToken) : incoming;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Chooses which undo commands leave memory, without writing them yet.
     * A later temp-file failure therefore leaves both stacks as they were.
     * Returns whether {@code incoming} itself must be spilled.
     */
    private boolean spillPlan(EditCommand incoming, ArrayList<EditCommand> victims) {
        if (incoming.inlineBytes() > inlineLimit) return true;
        long excess = undoInlineBytes() + incoming.inlineBytes() - memoryBudget;
        if (excess <= 0) return false;
        return selectOldest(undo, excess, victims) > 0;
    }

    /** Inline bytes held by the undo stack. Redo bytes stay in {@link #inlineBytes} until {@link #push}. */
    private long undoInlineBytes() {
        long redoBytes = 0;
        for (EditCommand command : redo)
            redoBytes += command.inlineBytes();
        return inlineBytes - redoBytes;
    }

    private long[] storePayloads(ArrayList<EditCommand> victims) throws IOException {
        var tokens = new long[victims.size()];
        for (int i = 0; i < victims.size(); i++)
            tokens[i] = spill.store(victims.get(i).payload());
        return tokens;
    }

    private void publish(ArrayList<EditCommand> victims, long[] tokens) {
        if (victims.isEmpty()) return;
        replace(undo, victims, tokens);
        for (EditCommand victim : victims)
            inlineBytes -= victim.inlineBytes();
    }

    private void push(EditCommand command) {
        undo.addFirst(command);
        inlineBytes += command.inlineBytes();
        for (EditCommand discarded : redo) {
            inlineBytes -= discarded.inlineBytes();
            discarded.release(spill);
        }
        redo.clear();
    }

    /** @return bytes still over budget after the oldest inline commands are chosen */
    private static long selectOldest(ArrayDeque<EditCommand> stack, long excess, ArrayList<EditCommand> victims) {
        Object[] items = stack.toArray();
        for (int i = items.length - 1; i >= 0 && excess > 0; i--) {
            var command = (EditCommand) items[i];
            if (command.inlineBytes() == 0) continue;
            victims.add(command);
            excess -= command.inlineBytes();
        }
        return Math.max(excess, 0);
    }

    private static void replace(ArrayDeque<EditCommand> stack, ArrayList<EditCommand> victims, long[] tokens) {
        var swapped = new IdentityHashMap<EditCommand, EditCommand>();
        for (int i = 0; i < victims.size(); i++)
            swapped.put(victims.get(i), victims.get(i).spilled(tokens[i]));
        var rebuilt = new ArrayDeque<EditCommand>(stack.size());
        for (EditCommand command : stack)
            rebuilt.addLast(swapped.getOrDefault(command, command));
        stack.clear();
        stack.addAll(rebuilt);
    }

    /**
     * One save attempt. {@link #replace} is the only step that can remove the previous file.
     * {@link #recover} runs when that step did not finish: the temp file is removed, and a channel
     * closed for a retry is opened again. Redo and the rest of the history stay on the session.
     */
    private final class SaveAttempt {
        private final ByteSource previous = source;
        private boolean moved;
        private boolean closed;

        private void replace(SaveIo io, Path temp, Path replaced) throws IOException {
            try {
                io.replace(temp, replaced);
                moved = true;
            } catch (AtomicReplaceException unsupported) {
                throw unsupported;
            } catch (IOException failure) {
                retryReplaceAfterClose(io, temp, replaced, failure);
            }
        }

        /** The open channel can block a replace. Close it and try the same atomic move once. */
        private void retryReplaceAfterClose(SaveIo io, Path temp, Path replaced, IOException first) throws IOException {
            if (!overwritesOpenFile(replaced)) throw first;
            closed = true;
            source.close();
            io.replace(temp, replaced);
            moved = true;
        }

        private void recover(Path temp, Exception failure) throws IOException {
            if (!moved) deleteTemp(temp, failure);
            if (closed && !moved) reopenBound(failure);
            rethrow(failure);
        }
    }

    private static void rethrow(Exception failure) throws IOException {
        if (failure instanceof IOException io) throw io;
        if (failure instanceof RuntimeException runtime) throw runtime;
        throw new IllegalStateException(failure);
    }

    private boolean overwritesOpenFile(Path target) {
        if (boundPath == null) return false;
        try {
            return Files.isSameFile(boundPath, target);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * The replace has already succeeded, so this save is committed even if a later close fails.
     * Opening the saved file is retried because that is what installs the new baseline.
     */
    private void adoptSaved(SaveIo io, Path replaced, Path userPath) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                ByteSource fresh = io.open(replaced);
                rebase(fresh);
                boundPath = userPath;
                return;
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException("保存したファイルを開き直せません", last);
    }

    /** Drop the channel that this save replaced. A close error cannot roll back the new baseline. */
    private void closePrevious(ByteSource previous) {
        if (previous == source) return;
        try {
            previous.close();
        } catch (IOException ignored) {
            // The saved file is already the baseline.
        }
    }

    /** The saved file is the new baseline. Applied inserts are part of it; undone inserts are not. */
    private void rebase(ByteSource fresh) {
        source = fresh;
        bytes = new LogicalBytes(fresh);
        for (EditCommand command : undo)
            command.acceptSavedInsert();
        for (EditCommand command : redo)
            command.releaseSavedInsert();
    }

    private static void closeQuietly(ByteSource source, Exception failure) {
        try {
            source.close();
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
    }

    private static void deleteTemp(Path temp, Exception failure) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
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
            spill.close();
        } finally {
            source.close();
        }
    }
}
