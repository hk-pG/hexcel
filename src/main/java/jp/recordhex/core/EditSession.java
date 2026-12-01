package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Objects;

/**
 * The UI issues editing intents here and never receives writable storage.
 * <p>
 * {@link #edit} writes any number of bytes as one command. Payloads stay in memory until the
 * retained history passes 1 MiB, and a single command larger than 64 KiB is written out immediately.
 * Older commands then move to a temp directory so the history has no count limit and lasts until
 * {@link #close()}. If that directory cannot be allocated, the edit is refused: content, the unsaved
 * flag, and redo stay as they were. An edit whose values already match is ignored the same way.
 */
public final class EditSession implements AutoCloseable {
    static final int MEMORY_BUDGET = 1024 * 1024;
    static final int INLINE_LIMIT = 64 * 1024;

    private final ByteSource source;
    private final Clipboard clipboard;
    private final HashMap<Long, Byte> changes = new HashMap<>();
    private final ArrayDeque<EditCommand> undo = new ArrayDeque<>();
    private final ArrayDeque<EditCommand> redo = new ArrayDeque<>();
    private final HistorySpill spill;
    private final long memoryBudget;
    private final int inlineLimit;
    private long inlineBytes;

    public EditSession(ByteSource source, Clipboard clipboard) {
        this(source, clipboard, MEMORY_BUDGET, INLINE_LIMIT, null);
    }

    /** @param spillDirectory temp history location; null creates one on the first spill. */
    EditSession(ByteSource source, Clipboard clipboard, long memoryBudget, int inlineLimit, Path spillDirectory) {
        this.source = Objects.requireNonNull(source);
        this.clipboard = Objects.requireNonNull(clipboard);
        if (memoryBudget < 0 || inlineLimit < 1) throw new IllegalArgumentException();
        this.memoryBudget = memoryBudget;
        this.inlineLimit = inlineLimit;
        this.spill = new HistorySpill(spillDirectory);
    }

    public long size() { return source.size(); }
    public boolean dirty() { return !changes.isEmpty(); }
    public boolean changed(long index) { return changes.containsKey(index); }

    public byte get(long index) {
        Byte value = changes.get(index);
        return value == null ? source.get(index) : value;
    }

    public void overwrite(long index, byte value) {
        edit(new long[] {index}, new byte[] {value});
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
            byte baseline = source.get(at);
            Byte current = changes.get(at);
            byte prior = current == null ? baseline : current;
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
        incoming.apply(changes, true, spill);
        push(stored);
    }

    public long undo() {
        EditCommand command = undo.peekFirst();
        if (command == null) return -1;
        command.apply(changes, false, spill);
        undo.removeFirst();
        redo.addFirst(command);
        return command.anchor();
    }

    public long redo() {
        EditCommand command = redo.peekFirst();
        if (command == null) return -1;
        command.apply(changes, true, spill);
        redo.removeFirst();
        undo.addFirst(command);
        return command.anchor();
    }

    public void copyByte(long index) {
        clipboard.setContents(new StringSelection(HexFormat.of().withUpperCase().toHexDigits(get(index))), null);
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

    public void close() throws IOException {
        try {
            spill.close();
        } finally {
            source.close();
        }
    }
}
