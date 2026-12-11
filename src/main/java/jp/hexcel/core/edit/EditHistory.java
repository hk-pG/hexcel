package jp.hexcel.core.edit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.OptionalLong;

/** Owns retained edits and their temporary payloads for one session. */
final class EditHistory implements AutoCloseable {
    static final int MEMORY_BUDGET = 1024 * 1024;
    static final int INLINE_LIMIT = 64 * 1024;

    private final ArrayDeque<EditCommand> undo = new ArrayDeque<>();
    private final ArrayDeque<EditCommand> redo = new ArrayDeque<>();
    private final HistorySpill spill;
    private final long memoryBudget;
    private final int inlineLimit;
    private long undoInlineBytes;

    EditHistory(long memoryBudget, int inlineLimit, Path spillDirectory) {
        if (memoryBudget < 0 || inlineLimit < 1) throw new IllegalArgumentException();
        this.memoryBudget = memoryBudget;
        this.inlineLimit = inlineLimit;
        this.spill = new HistorySpill(spillDirectory);
    }

    /** Reserve spill space before applying the command. Publish only after it succeeds. */
    void apply(LogicalBytes bytes, EditCommand incoming) {
        var replacements = new IdentityHashMap<EditCommand, EditCommand>();
        EditCommand stored = incoming;
        boolean applied = false;
        try {
            stored = prepare(incoming, replacements);
            incoming.apply(bytes, true, spill);
            applied = true;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (!applied) {
                for (EditCommand replacement : replacements.values())
                    replacement.release(spill);
                if (stored != incoming) stored.release(spill);
            }
        }
        if (stored != incoming) stored.takeRuntimeFrom(incoming);
        publishReplacements(replacements);
        undo.addFirst(stored);
        undoInlineBytes += stored.inlineBytes();
        for (EditCommand discarded : redo)
            discarded.release(spill);
        redo.clear();
    }

    /**
     * Spills large commands directly. For smaller commands, first spill the oldest inline
     * undo entries and spill the incoming command only if the budget still cannot fit it.
     */
    private EditCommand prepare(EditCommand incoming, IdentityHashMap<EditCommand, EditCommand> replacements)
            throws IOException {
        if (incoming.inlineBytes() > inlineLimit) return incoming.spilled(spill.store(incoming.payload()));
        long excess = undoInlineBytes + incoming.inlineBytes() - memoryBudget;
        for (var oldest = undo.descendingIterator(); excess > 0 && oldest.hasNext();) {
            EditCommand command = oldest.next();
            if (command.inlineBytes() == 0) continue;
            replacements.put(command, command.spilled(spill.store(command.payload())));
            excess -= command.inlineBytes();
        }
        return excess > 0 ? incoming.spilled(spill.store(incoming.payload())) : incoming;
    }

    private void publishReplacements(IdentityHashMap<EditCommand, EditCommand> replacements) {
        if (replacements.isEmpty()) return;
        var rebuilt = new ArrayDeque<EditCommand>(undo.size());
        for (EditCommand command : undo)
            rebuilt.addLast(replacements.getOrDefault(command, command));
        undo.clear();
        undo.addAll(rebuilt);
        for (EditCommand moved : replacements.keySet())
            undoInlineBytes -= moved.inlineBytes();
    }

    OptionalLong replay(LogicalBytes bytes, boolean forward) {
        var from = forward ? redo : undo;
        var to = forward ? undo : redo;
        EditCommand command = from.peekFirst();
        if (command == null) return OptionalLong.empty();
        command.apply(bytes, forward, spill);
        from.removeFirst();
        to.addFirst(command);
        undoInlineBytes += forward ? command.inlineBytes() : -command.inlineBytes();
        return OptionalLong.of(forward ? command.redoAnchor() : command.anchor());
    }

    /** Applied insertions belong to the saved baseline. Undone insertions remain splices. */
    void acceptSavedBaseline() {
        for (EditCommand command : undo)
            command.updateSavedInsert(true);
        for (EditCommand command : redo)
            command.updateSavedInsert(false);
    }

    @Override
    public void close() throws IOException {
        spill.close();
    }
}
