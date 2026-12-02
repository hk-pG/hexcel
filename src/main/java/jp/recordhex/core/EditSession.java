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
    public Path file() { return boundPath; }

    /** Records the file {@code source} reads. Null clears it. */
    public void bind(Path path) {
        boundPath = path == null ? null : path.toAbsolutePath().normalize();
    }

    /** Increases only when stored bytes change, so a search can drop a stale hit. */
    public long revision() { return revision; }

    /**
     * Writes the current bytes over {@code target}. The path and the comparison baseline change
     * only after the temp file has been atomically renamed into place.
     */
    public void save(Path target) throws IOException {
        save(target, SaveIo.STANDARD);
    }

    void save(Path target, SaveIo io) throws IOException {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(io, "io");
        Path userPath = target.toAbsolutePath().normalize();
        if (Files.isDirectory(userPath)) throw new IOException("保存先がディレクトリです");
        // A symlink is the name the user opened. The bytes live in the file it points at.
        Path replaced = Files.isSymbolicLink(userPath) ? userPath.toRealPath() : userPath;
        Path dir = replaced.getParent();
        if (dir == null) throw new IOException("保存先のディレクトリがありません");
        Path temp = Files.createTempFile(dir, ".record-hex-", ".tmp");
        boolean moved = false;
        boolean closed = false;
        ByteSource previous = source;
        try {
            io.write(temp, bytes);
            io.preservePermissions(temp, replaced, boundPath);
            try {
                io.replace(temp, replaced);
                moved = true;
            } catch (AtomicReplaceException e) {
                throw e;
            } catch (IOException e) {
                if (!overwritesOpenFile(replaced)) throw e;
                // The open channel can block a replace. Close it and try the same atomic move once.
                closed = true;
                source.close();
                io.replace(temp, replaced);
                moved = true;
            }
            adoptSaved(io, replaced, userPath);
            closePrevious(previous);
        } catch (Exception e) {
            if (!moved) deleteTemp(temp, e);
            if (closed && !moved) reopenBound(e);
            if (e instanceof IOException ioException) throw ioException;
            if (e instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(e);
        }
    }

    public byte get(long index) { return bytes.get(index); }

    public void overwrite(long index, byte value) {
        edit(new long[] {index}, new byte[] {value});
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
                for (int n = 0; n < encoded.length; n++) indexes[n] = index + n;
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
        EditCommand incoming = EditCommand.insertion(caret, at, count, bytes.splitsSpan(at));
        EditCommand stored = reserve(incoming);
        incoming.apply(bytes, true, spill);
        stored.takeRuntimeFrom(incoming);
        push(stored);
        revision++;
        return caret;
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
        return placed(command.anchor());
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
     */
    public void copyRegion(long originRow, int originColumn, int rowCount, int columnCount, int recordWidth) {
        if (originRow < 0 || originColumn < 0 || rowCount < 1 || columnCount < 1) {
            throw new IllegalArgumentException();
        }
        WrapLayout layout = new WrapLayout(recordWidth);
        var text = new StringBuilder();
        for (int r = 0; r < rowCount; r++) {
            if (r > 0) text.append('\n');
            long logicalRow = originRow + r;
            for (int c = 0; c < columnCount; c++) {
                if (c > 0) text.append('\t');
                long column = (long) originColumn + c;
                if (column >= layout.width()) continue;
                long index = layout.index(logicalRow, (int) column, size());
                if (index >= 0) text.append(HexFormat.of().withUpperCase().toHexDigits(get(index)));
            }
        }
        clipboard.setContents(new StringSelection(text.toString()), null);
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

    private PasteResult pasteText(String text, long originRow, int originColumn, int recordWidth) {
        WrapLayout layout = new WrapLayout(recordWidth);
        String body = stripOneTrailingBreak(text);
        if (body.isEmpty()) return PasteResult.applied(false, false);
        String[] lines = body.split("\r\n|\n|\r", -1);
        var indexes = new ArrayList<Long>();
        var values = new ArrayList<Byte>();
        boolean trimRight = false;
        boolean trimEnd = false;
        for (int r = 0; r < lines.length; r++) {
            String[] cells = lines[r].split("\t", -1);
            for (int c = 0; c < cells.length; c++) {
                String cell = cells[c];
                if (!cell.isEmpty() && !isHexByte(cell)) return PasteResult.invalid(r + 1, c + 1, cell);
                long column = (long) originColumn + c;
                if (column >= layout.width()) {
                    trimRight = true;
                    continue;
                }
                long logicalRow;
                try {
                    logicalRow = Math.addExact(originRow, r);
                } catch (ArithmeticException ex) {
                    trimEnd = true;
                    continue;
                }
                long index = layout.index(logicalRow, (int) column, size());
                if (index < 0) {
                    trimEnd = true;
                    continue;
                }
                if (cell.isEmpty()) continue;
                indexes.add(index);
                values.add(parseHex(cell));
            }
        }
        if (!indexes.isEmpty()) {
            long[] at = new long[indexes.size()];
            byte[] bytes = new byte[values.size()];
            for (int i = 0; i < at.length; i++) {
                at[i] = indexes.get(i);
                bytes[i] = values.get(i);
            }
            edit(at, bytes);
        }
        return PasteResult.applied(trimRight, trimEnd);
    }

    /** Drops one trailing CR, LF, or CRLF so a spreadsheet's final line break is not an extra row. */
    private static String stripOneTrailingBreak(String text) {
        if (text.endsWith("\r\n")) return text.substring(0, text.length() - 2);
        if (text.endsWith("\n") || text.endsWith("\r")) return text.substring(0, text.length() - 1);
        return text;
    }

    private static boolean isHexByte(String cell) {
        return cell.length() == 2 && hexDigit(cell.charAt(0)) >= 0 && hexDigit(cell.charAt(1)) >= 0;
    }

    private static byte parseHex(String cell) {
        return (byte) ((hexDigit(cell.charAt(0)) << 4) | hexDigit(cell.charAt(1)));
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }

    /**
     * Makes room for {@code incoming} before it is applied. Redo is discarded by {@link #push}
     * and is not spilled. Storage is published only after every temp write has succeeded.
     */
    private EditCommand reserve(EditCommand incoming) {
        try {
            long redoBytes = 0;
            for (EditCommand command : redo) redoBytes += command.inlineBytes();
            long undoBytes = inlineBytes - redoBytes;
            boolean spillIncoming = incoming.inlineBytes() > inlineLimit;
            var victims = new ArrayList<EditCommand>();
            if (!spillIncoming) {
                long excess = undoBytes + incoming.inlineBytes() - memoryBudget;
                if (excess > 0) {
                    excess = selectOldest(undo, excess, victims);
                    if (excess > 0) spillIncoming = true;
                }
            }
            var tokens = new long[victims.size()];
            for (int i = 0; i < victims.size(); i++) tokens[i] = spill.store(victims.get(i).payload());
            long incomingToken = spillIncoming ? spill.store(incoming.payload()) : -1;
            if (!victims.isEmpty()) replace(undo, victims, tokens);
            for (EditCommand victim : victims) inlineBytes -= victim.inlineBytes();
            return spillIncoming ? incoming.spilled(incomingToken) : incoming;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
        for (int i = 0; i < victims.size(); i++) swapped.put(victims.get(i), victims.get(i).spilled(tokens[i]));
        var rebuilt = new ArrayDeque<EditCommand>(stack.size());
        for (EditCommand command : stack) rebuilt.addLast(swapped.getOrDefault(command, command));
        stack.clear();
        stack.addAll(rebuilt);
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
        for (EditCommand command : undo) command.acceptSavedInsert();
        for (EditCommand command : redo) command.releaseSavedInsert();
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
