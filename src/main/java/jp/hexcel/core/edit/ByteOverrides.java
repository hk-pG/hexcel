package jp.hexcel.core.edit;

import java.util.ArrayList;
import java.util.TreeMap;

/** Sparse value overrides keyed by logical byte position. */
final class ByteOverrides {
    /** Overrides retained by a splice, with positions relative to the removed range. */
    static final class Held {
        static final Held EMPTY = new Held(new long[0], new byte[0]);

        private final long[] offsets;
        private final byte[] values;

        private Held(long[] offsets, byte[] values) {
            this.offsets = offsets;
            this.values = values;
        }
    }

    private final TreeMap<Long, Byte> overrides = new TreeMap<>();

    boolean isEmpty() { return overrides.isEmpty(); }

    boolean contains(long index) { return overrides.containsKey(index); }

    Byte get(long index) { return overrides.get(index); }

    void put(long index, byte value) { overrides.put(index, value); }

    void remove(long index) { overrides.remove(index); }

    /** Overrides inside the range are parked. Later keys shift back by the removed length. */
    Held removeRange(long at, long end) {
        var offsets = new ArrayList<Long>();
        var values = new ArrayList<Byte>();
        var removed = overrides.subMap(at, true, end, false);
        for (var entry : removed.entrySet()) {
            offsets.add(entry.getKey() - at);
            values.add(entry.getValue());
        }
        removed.clear();
        shiftFrom(end, at - end);
        return new Held(longs(offsets), bytesOf(values));
    }

    /** Restores held values after the logical range has been reopened. */
    void restore(long at, Held held) {
        for (int i = 0; i < held.offsets.length; i++)
            overrides.put(at + held.offsets[i], held.values[i]);
    }

    void requireEmptyRange(long at, long end) {
        Long firstOverride = overrides.ceilingKey(at);
        if (firstOverride != null && firstOverride < end) {
            throw new IllegalStateException("挿入範囲に未取消の上書きがあります");
        }
    }

    /** Moves the keys at or after the splice boundary, leaving earlier keys untouched. */
    void shiftFrom(long from, long delta) {
        if (overrides.isEmpty() || overrides.lastKey() < from) return;
        var tail = overrides.tailMap(from, true);
        // Shift away from the occupied keys first. Snapshot before mutating the map.
        var keys = new ArrayList<>(delta > 0 ? tail.descendingKeySet() : tail.navigableKeySet());
        for (long key : keys)
            overrides.put(key + delta, overrides.remove(key));
    }

    private static long[] longs(ArrayList<Long> values) {
        var out = new long[values.size()];
        for (int i = 0; i < values.size(); i++)
            out[i] = values.get(i);
        return out;
    }

    private static byte[] bytesOf(ArrayList<Byte> values) {
        var out = new byte[values.size()];
        for (int i = 0; i < values.size(); i++)
            out[i] = values.get(i);
        return out;
    }
}
