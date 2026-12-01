package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Objects;

/** The UI issues editing intents here and never receives writable storage. */
public final class EditSession implements AutoCloseable {
    private final ByteSource source;
    private final Clipboard clipboard;
    private final HashMap<Long, Byte> changes = new HashMap<>();
    private final ArrayDeque<EditCommand> undo = new ArrayDeque<>();
    private final ArrayDeque<EditCommand> redo = new ArrayDeque<>();

    public EditSession(ByteSource source, Clipboard clipboard) {
        this.source = Objects.requireNonNull(source);
        this.clipboard = Objects.requireNonNull(clipboard);
    }

    public long size() { return source.size(); }
    public boolean dirty() { return !changes.isEmpty(); }
    public boolean changed(long index) { return changes.containsKey(index); }

    public byte get(long index) {
        Byte value = changes.get(index);
        return value == null ? source.get(index) : value;
    }

    public void overwrite(long index, byte value) {
        byte before = get(index);
        if (before == value) return;
        EditCommand command = new EditCommand(index, source.get(index), before, value);
        command.apply(changes);
        undo.push(command);
        redo.clear();
    }

    public long undo() {
        if (undo.isEmpty()) return -1;
        EditCommand command = undo.pop();
        command.undo(changes);
        redo.push(command);
        return command.index();
    }

    public long redo() {
        if (redo.isEmpty()) return -1;
        EditCommand command = redo.pop();
        command.apply(changes);
        undo.push(command);
        return command.index();
    }

    public void copyByte(long index) {
        clipboard.setContents(new StringSelection(HexFormat.of().withUpperCase().toHexDigits(get(index))), null);
    }

    public void close() throws IOException { source.close(); }
}
