package jp.recordhex.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;

/**
 * One confirmed edit: either overwritten bytes, or one row insertion.
 * The payload stays on the heap until {@link EditSession} spills it into a temp file.
 * <p>
 * A value payload starts with a non-negative count. An insertion starts with {@link #INSERT_MARK}
 * and records only the splice point, the length, and whether the splice divided a span. The bytes
 * that slide forward are not copied into the command; {@link LogicalBytes} keeps their source
 * offsets, which is what stops a move from counting as a change.
 */
final class EditCommand {
    /** Distinguishes an insertion payload from a value payload, whose count is never negative. */
    private static final int INSERT_MARK = -1;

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

    /** {@code anchor} is the first byte of the new row and may fall past the end once undone. */
    static EditCommand insertion(long anchor, long at, int count, boolean split) {
        if (at < 0 || count < 1) throw new IllegalArgumentException();
        ByteBuffer buf = ByteBuffer.allocate(Integer.BYTES + Long.BYTES + Integer.BYTES + 1);
        buf.putInt(INSERT_MARK);
        buf.putLong(at);
        buf.putInt(count);
        buf.put((byte) (split ? 1 : 0));
        return new EditCommand(anchor, buf.array(), -1);
    }

    EditCommand spilled(long token) {
        return new EditCommand(anchor, null, token);
    }

    long anchor() { return anchor; }

    int inlineBytes() { return payload == null ? 0 : payload.length; }

    byte[] payload() { return payload; }

    void apply(LogicalBytes bytes, boolean forward, HistorySpill spill) {
        ByteBuffer buf = ByteBuffer.wrap(this.bytes(spill));
        int head = buf.getInt();
        if (head < 0) {
            if (head != INSERT_MARK) throw new IllegalStateException("未知の履歴です");
            long at = buf.getLong();
            int count = buf.getInt();
            boolean split = buf.get() != 0;
            if (forward) bytes.insertGap(at, count, split);
            else bytes.removeGap(at, count, split);
            return;
        }
        var indexes = new long[head];
        var original = new byte[head];
        var before = new byte[head];
        var after = new byte[head];
        for (int i = 0; i < head; i++) {
            indexes[i] = buf.getLong();
            original[i] = buf.get();
            before[i] = buf.get();
            after[i] = buf.get();
        }
        if (forward) {
            for (int i = 0; i < head; i++) bytes.setValue(indexes[i], original[i], after[i]);
        } else {
            for (int i = head - 1; i >= 0; i--) bytes.setValue(indexes[i], original[i], before[i]);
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

}
