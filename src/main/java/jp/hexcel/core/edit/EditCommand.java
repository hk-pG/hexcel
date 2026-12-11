package jp.hexcel.core.edit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;

/**
 * Applies or reverses one confirmed edit and retains caret anchors and apply-time state.
 * {@link EditHistory} can spill the encoded payload while keeping this state in memory.
 */
final class EditCommand {
    private final long anchor;
    private final byte[] payload;
    private final long token;
    private final boolean insertion;
    /** True when this insert's bytes are in the saved baseline and undo removes that source range. */
    private boolean baked;
    private ByteSplices.SourceGap sourceGap;
    /** Range removed by a delete, captured on apply; used to restore on undo. */
    private ByteSplices.RemovedRange removed;
    /** Where redo places the caret; defaults to {@link #anchor}. Null means unset. */
    private final Long redoAnchor;

    EditCommand(long anchor, byte[] payload, boolean insertion) {
        this(anchor, payload, -1, insertion, null);
    }

    EditCommand(long anchor, byte[] payload, long redoAnchor) {
        this(anchor, payload, -1, false, redoAnchor);
    }

    private EditCommand(long anchor, byte[] payload, long token, boolean insertion, Long redoAnchor) {
        this.anchor = anchor;
        this.payload = payload;
        this.token = token;
        this.insertion = insertion;
        this.redoAnchor = redoAnchor;
    }

    EditCommand spilled(long token) {
        var copy = new EditCommand(anchor, null, token, insertion, redoAnchor);
        copy.takeRuntimeFrom(this);
        return copy;
    }

    /** Applied inserts are in the saved baseline. Undone inserts redo as new splices. */
    void updateSavedInsert(boolean applied) {
        if (!insertion) return;
        baked = applied;
        sourceGap = null;
    }

    /** Copies apply-time state onto the instance that was spilled before {@link #apply}. */
    void takeRuntimeFrom(EditCommand applied) {
        baked = applied.baked;
        sourceGap = applied.sourceGap;
        removed = applied.removed;
    }

    long anchor() { return anchor; }

    /** Caret target for redo; defaults to {@link #anchor}. */
    long redoAnchor() {
        return redoAnchor != null ? redoAnchor : anchor;
    }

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
        private final ByteSplices splices;
        private final boolean forward;

        private Step(LogicalBytes bytes, boolean forward) {
            this.bytes = bytes;
            this.splices = bytes.splices();
            this.forward = forward;
        }

        private void run(ByteBuffer buf) {
            int head = buf.getInt();
            if (head == EditPayload.DELETE_MARK)
                applyDelete(buf);
            else if (head < 0)
                applyInsert(buf, head);
            else
                applyValues(buf, head);
        }

        /** Delete removes a logical range on apply; undo restores the captured range. */
        private void applyDelete(ByteBuffer buf) {
            long at = buf.getLong();
            long count = buf.getLong();
            if (forward) {
                removed = splices.removeRange(at, count, bytes);
            } else {
                if (removed == null) throw new IllegalStateException("削除の取り消し情報がありません");
                splices.restoreRemoved(at, removed, bytes);
            }
        }

        private void applyInsert(ByteBuffer buf, int head) {
            if (head != EditPayload.INSERT_MARK) throw new IllegalStateException("未知の履歴です");
            long at = buf.getLong();
            int count = buf.getInt();
            if (baked)
                moveSavedInsert(at, count);
            else if (forward)
                redoUnsavedInsert(at, count);
            else
                splices.removeGap(at, count);
        }

        /** A saved insert removes or restores a baseline range. Moved bytes keep their source offsets. */
        private void moveSavedInsert(long at, int count) {
            if (forward) {
                if (sourceGap == null) throw new IllegalStateException("保存済みの挿入を復元する情報がありません");
                splices.restoreSourceGap(at, sourceGap);
            } else {
                sourceGap = splices.dropSourceGap(at, count);
            }
        }

        /** Redo of an insert that was not in the saved file. A hole of the same 0x20 bytes is the baseline. */
        private void redoUnsavedInsert(long at, int count) {
            ByteSplices.SourceGap hole = splices.matchingBaselineHole(at, count, bytes.source());
            if (hole != null) {
                splices.restoreSourceGap(at, hole);
                baked = true;
                sourceGap = hole;
                return;
            }
            splices.insertGap(at, count);
        }

        private void applyValues(ByteBuffer buf, int count) {
            var indexes = new long[count];
            var before = new byte[count];
            var after = new byte[count];
            readValues(buf, indexes, before, after);
            if (forward)
                writeForward(indexes, after);
            else
                writeBackward(indexes, before);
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
            for (int i = 0; i < indexes.length; i++)
                bytes.setValue(indexes[i], values[i]);
        }

        private void writeBackward(long[] indexes, byte[] values) {
            for (int i = indexes.length - 1; i >= 0; i--)
                bytes.setValue(indexes[i], values[i]);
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
