package jp.recordhex.core;

import java.util.Map;

/** One confirmed user operation, with enough information to reverse it. */
record EditCommand(long index, byte original, byte before, byte after) {
    void apply(Map<Long, Byte> changes) { set(changes, after); }
    void undo(Map<Long, Byte> changes) { set(changes, before); }

    private void set(Map<Long, Byte> changes, byte value) {
        if (value == original) changes.remove(index);
        else changes.put(index, value);
    }
}
