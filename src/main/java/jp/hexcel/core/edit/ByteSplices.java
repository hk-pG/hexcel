package jp.hexcel.core.edit;

import java.util.List;

/** Keeps source spans and logical overrides aligned when inserting, deleting, or restoring bytes. */
final class ByteSplices {
    private final ByteSpans spans;
    private final ByteOverrides overrides;

    ByteSplices(ByteSpans spans, ByteOverrides overrides) {
        this.spans = spans;
        this.overrides = overrides;
    }

    /** Span pieces and relative overrides retained by a splice. */
    private record HeldRange(List<ByteSpans.Piece> pieces, ByteOverrides.Held overrides, long count) {
        static HeldRange cut(ByteSpans spans, ByteOverrides overrides, long at, long count, boolean sourceOnly) {
            long end = at + count;
            var cut = spans.cut(at, end, sourceOnly);
            ByteOverrides.Held held = overrides.removeRange(at, end);
            cut.apply();
            return new HeldRange(cut.pieces(), held, count);
        }

        void restore(ByteSpans spans, ByteOverrides overrides, long at) {
            overrides.shiftFrom(at, count);
            spans.restore(at, pieces, count);
            overrides.restore(at, this.overrides);
        }
    }

    /** Source ranges and overrides removed with a saved insert, so redo can put the same bytes back. */
    static final class SourceGap {
        private final HeldRange range;

        private SourceGap(HeldRange range) {
            this.range = range;
        }
    }

    /** Range removed by {@link #removeRange}, enough to restore it exactly once. */
    static final class RemovedRange {
        private final HeldRange range;
        /** Current values at removal time, retained for restoration after a save. */
        private final byte[] removedBytes;
        /** Source object at removal time; source restore needs it, and post-save restore checks identity. */
        private final ByteSource source;

        private RemovedRange(HeldRange range, byte[] removedBytes, ByteSource source) {
            this.range = range;
            this.removedBytes = removedBytes;
            this.source = source;
        }
    }

    /**
     * A source hole at {@code at} whose saved bytes are exactly {@code count} bytes of 0x20.
     * Filling it puts the saved insert back, so the document matches the baseline again.
     * Returns null when the hole is a different size or the saved bytes are not all 0x20.
     */
    SourceGap matchingBaselineHole(long at, int count, ByteSource source) {
        if (count < 1 || at < 0 || at > spans.getSize()) return null;
        long start = spans.holeStart(at, count, source.size());
        if (start < 0) return null;
        for (long i = 0; i < count; i++) {
            if (source.get(start + i) != LogicalBytes.INSERTED) return null;
        }
        return new SourceGap(new HeldRange(List.of(new ByteSpans.Piece(start, count)), ByteOverrides.Held.EMPTY,
                count));
    }

    /**
     * Removes {@code count} bytes at {@code at}, splicing the tail left. No trailing byte is copied.
     * The returned token restores source spans, inserted spans, and overrides exactly; restoring
     * after a successful save falls back to re-inserting the retained removed bytes.
     */
    RemovedRange removeRange(long at, long count, LogicalBytes bytes) {
        if (count < 1 || at < 0 || count > spans.getSize() - at) throw new IndexOutOfBoundsException();
        int removedLength = Math.toIntExact(count);
        byte[] removedBytes = new byte[removedLength];
        for (int i = 0; i < removedLength; i++)
            removedBytes[i] = bytes.get(at + i);
        ByteSource removedSource = bytes.source();
        var range = HeldRange.cut(spans, overrides, at, count, false);
        return new RemovedRange(range, removedBytes, removedSource);
    }

    /** Puts back a range removed by {@link #removeRange} at {@code at}. */
    void restoreRemoved(long at, RemovedRange removed, LogicalBytes bytes) {
        if (at < 0 || at > spans.getSize()) throw new IndexOutOfBoundsException();
        if (removed.source == bytes.source()) {
            removed.range.restore(spans, overrides, at);
            return;
        }

        // The current source no longer holds the removed range. Re-insert the retained values.
        int count = Math.toIntExact(removed.range.count());
        insertGap(at, count);
        for (int i = 0; i < count; i++)
            bytes.setValue(at + i, removed.removedBytes[i]);
    }

    /** Inserts 0x20 bytes, extending a neighboring inserted span when possible. */
    void insertGap(long at, int count) {
        if (count < 1 || at < 0 || at > spans.getSize()) throw new IndexOutOfBoundsException();
        overrides.shiftFrom(at, count);
        spans.insertGap(at, count);
    }

    /**
     * Removes a saved insert's logical range and remembers the source pieces that filled it.
     * Overrides inside the range are parked with the gap; they belong to edits undone before this
     * insert and must reappear on redo, ahead of those edits being redone.
     */
    SourceGap dropSourceGap(long at, int count) {
        if (count < 1 || at < 0 || count > spans.getSize() - at) throw new IndexOutOfBoundsException();
        return new SourceGap(HeldRange.cut(spans, overrides, at, count, true));
    }

    /** Puts back the source bytes removed by {@link #dropSourceGap}. */
    void restoreSourceGap(long at, SourceGap gap) {
        if (at < 0 || at > spans.getSize()) throw new IndexOutOfBoundsException();
        gap.range.restore(spans, overrides, at);
    }

    /** Removes an insertion from its current span. Adjacent insert commands can share the span. */
    void removeGap(long at, int count) {
        var insertion = spans.removableInsertion(at, count);
        long end = at + count;
        overrides.requireEmptyRange(at, end);
        overrides.shiftFrom(end, -count);
        insertion.run();
    }
}
