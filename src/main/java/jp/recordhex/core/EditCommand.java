package jp.recordhex.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.Map;

/**
 * One confirmed edit of one or more bytes.
 * The payload stays on the heap until {@link EditSession} spills it into a temp file.
 */
final class EditCommand {
    private final long anchor;
    private final byte[] payload;
    private final long token;

    private EditCommand(long anchor, byte[] payload, long token) {
        this.anchor = anchor;
        this.payload = payload;
        this.token = token;
    }

    /** Big-endian payload: int count, then count times (long index, byte original, byte before, byte after). */
    static int encodedSize(int changes) {
        long size = Integer.BYTES + (long) changes * (Long.BYTES + 3L);
        if (size < Integer.BYTES || size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("一度の編集が大きすぎます");
        }
        return (int) size;
    }

    static EditCommand inline(long anchor, int count, long[] indexes, byte[] original, byte[] before, byte[] after) {
        ByteBuffer buf = ByteBuffer.allocate(encodedSize(count));
        buf.putInt(count);
        for (int i = 0; i < count; i++) {
            buf.putLong(indexes[i]);
            buf.put(original[i]);
            buf.put(before[i]);
            buf.put(after[i]);
        }
        return new EditCommand(anchor, buf.array(), -1);
    }

    EditCommand spilled(long token) {
        return new EditCommand(anchor, null, token);
    }

    long anchor() { return anchor; }

    int inlineBytes() { return payload == null ? 0 : payload.length; }

    byte[] payload() { return payload; }

    void apply(Map<Long, Byte> changes, boolean forward, HistorySpill spill) {
        ByteBuffer buf = ByteBuffer.wrap(bytes(spill));
        int count = buf.getInt();
        var indexes = new long[count];
        var original = new byte[count];
        var before = new byte[count];
        var after = new byte[count];
        for (int i = 0; i < count; i++) {
            indexes[i] = buf.getLong();
            original[i] = buf.get();
            before[i] = buf.get();
            after[i] = buf.get();
        }
        if (forward) {
            for (int i = 0; i < count; i++) put(changes, indexes[i], original[i], after[i]);
        } else {
            for (int i = count - 1; i >= 0; i--) put(changes, indexes[i], original[i], before[i]);
        }
    }

    /** Drops a spilled payload. A failed delete is left for {@link HistorySpill#close()}. */
    void release(HistorySpill spill) {
        if (payload != null) return;
        try {
            spill.delete(token);
        } catch (IOException ignored) {
            // The session deletes the spill directory on close.
        }
    }

    private byte[] bytes(HistorySpill spill) {
        if (payload != null) return payload;
        try {
            return spill.load(token);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void put(Map<Long, Byte> changes, long index, byte original, byte value) {
        if (value == original) changes.remove(index);
        else changes.put(index, value);
    }
}
