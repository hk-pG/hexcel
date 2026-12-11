package jp.hexcel.core.edit;

import java.nio.ByteBuffer;

/** Encodes the binary payload for one confirmed edit. */
final class EditPayload {
    /** Distinguishes an insertion payload from a value payload, whose count is never negative. */
    static final int INSERT_MARK = -1;
    /** Distinguishes a range-deletion payload; payload carries only splice point and length. */
    static final int DELETE_MARK = -2;

    private EditPayload() {}

    /** Big-endian payload: int count, then count times (long index, byte original, byte before, byte after). */
    static int encodedSize(int changes) {
        long size = Integer.BYTES + (long) changes * (Long.BYTES + 3L);
        if (size < Integer.BYTES || size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("一度の編集が大きすぎます");
        }
        return (int) size;
    }

    static byte[] values(int count, long[] indexes, byte[] original, byte[] before, byte[] after) {
        ByteBuffer buf = ByteBuffer.allocate(encodedSize(count));
        buf.putInt(count);
        for (int i = 0; i < count; i++) {
            buf.putLong(indexes[i]);
            buf.put(original[i]);
            buf.put(before[i]);
            buf.put(after[i]);
        }
        return buf.array();
    }

    /** Big-endian payload: int marker, long splice position, int length. */
    static byte[] insertion(long at, int count) {
        if (at < 0 || count < 1) throw new IllegalArgumentException();
        ByteBuffer buf = ByteBuffer.allocate(Integer.BYTES + Long.BYTES + Integer.BYTES);
        buf.putInt(INSERT_MARK);
        buf.putLong(at);
        buf.putInt(count);
        return buf.array();
    }

    /** Big-endian payload: int marker, long splice position, long length. */
    static byte[] deletion(long at, long count) {
        if (at < 0 || count < 1) throw new IllegalArgumentException();
        ByteBuffer buf = ByteBuffer.allocate(Integer.BYTES + Long.BYTES + Long.BYTES);
        buf.putInt(DELETE_MARK);
        buf.putLong(at);
        buf.putLong(count);
        return buf.array();
    }
}
