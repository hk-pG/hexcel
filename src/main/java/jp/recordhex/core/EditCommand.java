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
    /** Distinguishes a range-deletion payload; payload carries only splice point and length. */
    private static final int DELETE_MARK = -2;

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
    /** Range removed by a delete, captured on apply; used to restore on undo. */
    private LogicalBytes.RemovedRange removed;
    /** Where redo places the caret; defaults to {@link #anchor}. Null means unset. */
    private Long redoAnchor;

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

    /** Deletes {@code count} bytes at {@code at}, as one undo step. {@code anchor} is the restored first byte. */
    static EditCommand deletion(long anchor, long at, long count) {
        if (at < 0 || count < 1) throw new IllegalArgumentException();
        ByteBuffer buf = ByteBuffer.allocate(Integer.BYTES + Long.BYTES + Long.BYTES);
        buf.putInt(DELETE_MARK);
        buf.putLong(at);
        buf.putLong(count);
        return new EditCommand(anchor, buf.array(), -1, false);
    }

    EditCommand spilled(long token) {
        var copy = new EditCommand(anchor, null, token, insertion);
        copy.baked = baked;
        copy.appliedSplit = appliedSplit;
        copy.appliedSplitKnown = appliedSplitKnown;
        copy.sourceGap = sourceGap;
        copy.removed = removed;
        copy.redoAnchor = redoAnchor;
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
        removed = applied.removed;
        redoAnchor = applied.redoAnchor;
    }

    /** This insert was undone at save time, so redo is a new 0x20 splice against the saved file. */
    void releaseSavedInsert() {
        if (!insertion) return;
        baked = false;
        sourceGap = null;
    }

    long anchor() { return anchor; }

    /** Caret target for redo; defaults to {@link #anchor}. */
    long redoAnchor() { return redoAnchor != null ? redoAnchor : anchor; }

    /** Sets redo caret target after a delete is applied. */
    void redoAnchor(long index) { redoAnchor = index; }

    int inlineBytes() { return payload == null ? 0 : payload.length; }

    byte[] payload() { return payload; }

    /** Applies this command, or reverses it when {@code forward} is false. */
    void apply(LogicalBytes bytes, boolean forward, HistorySpill spill) {
        new Step(bytes, forward).run(ByteBuffer.wrap(this.bytes(spill)));
    }

    /**
     * One direction of this command. Inserts and value edits are separate steps so each can be
     * followed without the other. A saved insert moves a baseline range; an unsaved insert splices
     * 0x20 and does not mark the bytes that only slide forward.
     */
    private final class Step {
        private final LogicalBytes bytes;
        private final boolean forward;

        private Step(LogicalBytes bytes, boolean forward) {
            this.bytes = bytes;
            this.forward = forward;
        }

        private void run(ByteBuffer buf) {
            int head = buf.getInt();
            if (head == DELETE_MARK) applyDelete(buf);
            else if (head < 0) applyInsert(buf, head);
            else applyValues(buf, head);
        }

        /** Delete removes a logical range on apply; undo restores the captured range. */
        private void applyDelete(ByteBuffer buf) {
            long at = buf.getLong();
            long count = buf.getLong();
            if (forward) {
                removed = bytes.removeRange(at, count);
            } else {
                if (removed == null) throw new IllegalStateException("削除の取り消し情報がありません");
                bytes.restoreRemoved(at, removed);
            }
        }

        private void applyInsert(ByteBuffer buf, int head) {
            if (head != INSERT_MARK) throw new IllegalStateException("未知の履歴です");
            long at = buf.getLong();
            int count = buf.getInt();
            buf.get(); // split at edit time; a later save reapplies against the live spans
            if (baked) moveSavedInsert(at, count);
            else if (forward) redoUnsavedInsert(at, count);
            else undoUnsavedInsert(at, count);
        }

        /** A saved insert removes or restores a baseline range. Moved bytes keep their source offsets. */
        private void moveSavedInsert(long at, int count) {
            if (forward) {
                if (sourceGap == null) throw new IllegalStateException("保存済みの挿入を復元する情報がありません");
                bytes.restoreSourceGap(at, sourceGap);
            } else {
                sourceGap = bytes.dropSourceGap(at, count);
            }
        }

        /** Redo of an insert that was not in the saved file. A hole of the same 0x20 bytes is the baseline. */
        private void redoUnsavedInsert(long at, int count) {
            LogicalBytes.SourceGap hole = bytes.matchingBaselineHole(at, count);
            if (hole != null) {
                bytes.restoreSourceGap(at, hole);
                baked = true;
                sourceGap = hole;
                return;
            }
            appliedSplit = bytes.splitsSpan(at);
            appliedSplitKnown = true;
            bytes.insertGap(at, count, appliedSplit);
        }

        private void undoUnsavedInsert(long at, int count) {
            if (!appliedSplitKnown) throw new IllegalStateException("挿入の分割位置が未適用です");
            bytes.removeGap(at, count, appliedSplit);
        }

        private void applyValues(ByteBuffer buf, int count) {
            var indexes = new long[count];
            var before = new byte[count];
            var after = new byte[count];
            readValues(buf, indexes, before, after);
            if (forward) writeForward(indexes, after);
            else writeBackward(indexes, before);
        }

        /** Skips the baseline byte captured with the edit. The live baseline decides the override. */
        private void readValues(ByteBuffer buf, long[] indexes, byte[] before, byte[] after) {
            for (int i = 0; i < indexes.length; i++) {
                indexes[i] = buf.getLong();
                buf.get();
                before[i] = buf.get();
                after[i] = buf.get();
            }
        }

        private void writeForward(long[] indexes, byte[] values) {
            for (int i = 0; i < indexes.length; i++) bytes.setValue(indexes[i], values[i]);
        }

        private void writeBackward(long[] indexes, byte[] values) {
            for (int i = indexes.length - 1; i >= 0; i--) bytes.setValue(indexes[i], values[i]);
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
