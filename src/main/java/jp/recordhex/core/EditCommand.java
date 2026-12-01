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
 * <p>
 * The baseline byte stored in a value payload is the baseline at the time of the edit. Apply does
 * not read it: {@link LogicalBytes#setValue} compares against the live baseline, so a later save
 * can retarget the source without rewriting spilled payloads. An insert that was part of a save
 * is marked {@link #baked} on the command object, not in the payload, for the same reason.
 */
final class EditCommand {
    /** Distinguishes an insertion payload from a value payload, whose count is never negative. */
    private static final int INSERT_MARK = -1;

    private final long anchor;
    private final byte[] payload;
    private final long token;
    private final boolean insertion;
    /** True when this insert's bytes are in the saved baseline and undo removes that source range. */
    private boolean baked;
    /** Split actually used the last time this unsaved insert was applied. The payload copy can be stale. */
    private boolean appliedSplit;
    private boolean appliedSplitKnown;
    private LogicalBytes.SourceGap sourceGap;

    private EditCommand(long anchor, byte[] payload, long token, boolean insertion) {
        this.anchor = anchor;
        this.payload = payload;
        this.token = token;
        this.insertion = insertion;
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
        return new EditCommand(anchor, buf.array(), -1, false);
    }

    /** {@code anchor} is the first byte of the new row and may fall past the end once undone. */
    static EditCommand insertion(long anchor, long at, int count, boolean split) {
        if (at < 0 || count < 1) throw new IllegalArgumentException();
        ByteBuffer buf = ByteBuffer.allocate(Integer.BYTES + Long.BYTES + Integer.BYTES + 1);
        buf.putInt(INSERT_MARK);
        buf.putLong(at);
        buf.putInt(count);
        buf.put((byte) (split ? 1 : 0));
        return new EditCommand(anchor, buf.array(), -1, true);
    }

    EditCommand spilled(long token) {
        var copy = new EditCommand(anchor, null, token, insertion);
        copy.baked = baked;
        copy.appliedSplit = appliedSplit;
        copy.appliedSplitKnown = appliedSplitKnown;
        copy.sourceGap = sourceGap;
        return copy;
    }

    /** This applied insert is now part of the saved file. */
    void acceptSavedInsert() {
        if (!insertion) return;
        baked = true;
        sourceGap = null;
    }

    /** Copies apply-time state onto the instance that was spilled before {@link #apply}. */
    void takeRuntimeFrom(EditCommand applied) {
        baked = applied.baked;
        appliedSplit = applied.appliedSplit;
        appliedSplitKnown = applied.appliedSplitKnown;
        sourceGap = applied.sourceGap;
    }

    /** This insert was undone at save time, so redo is a new 0x20 splice against the saved file. */
    void releaseSavedInsert() {
        if (!insertion) return;
        baked = false;
        sourceGap = null;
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
            buf.get(); // split at edit time; a later save reapplies against the live spans
            if (baked) {
                if (forward) {
                    if (sourceGap == null) throw new IllegalStateException("保存済みの挿入を復元する情報がありません");
                    bytes.restoreSourceGap(at, sourceGap);
                } else {
                    sourceGap = bytes.dropSourceGap(at, count);
                }
            } else if (forward) {
                LogicalBytes.SourceGap hole = bytes.matchingBaselineHole(at, count);
                if (hole != null) {
                    bytes.restoreSourceGap(at, hole);
                    baked = true;
                    sourceGap = hole;
                } else {
                    appliedSplit = bytes.splitsSpan(at);
                    appliedSplitKnown = true;
                    bytes.insertGap(at, count, appliedSplit);
                }
            } else {
                if (!appliedSplitKnown) throw new IllegalStateException("挿入の分割位置が未適用です");
                bytes.removeGap(at, count, appliedSplit);
            }
            return;
        }
        var indexes = new long[head];
        var before = new byte[head];
        var after = new byte[head];
        for (int i = 0; i < head; i++) {
            indexes[i] = buf.getLong();
            buf.get(); // baseline captured with the edit; the live baseline decides the override
            before[i] = buf.get();
            after[i] = buf.get();
        }
        if (forward) {
            for (int i = 0; i < head; i++) bytes.setValue(indexes[i], after[i]);
        } else {
            for (int i = head - 1; i >= 0; i--) bytes.setValue(indexes[i], before[i]);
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
