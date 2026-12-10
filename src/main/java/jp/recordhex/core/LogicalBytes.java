package jp.recordhex.core;

import java.util.List;

/**
 * The bytes the user currently sees.
 * <p>
 * A row insert is a splice, not a rewrite of the tail. Source spans keep the file offset of each
 * existing byte, so a later insert can move that byte without putting it in {@link #overrides}.
 * {@code changed} is therefore false for a byte that only moved. Inserted spans are 0x20 and are
 * new content: they stay changed until the insert is undone, even while the value remains 0x20.
 * A value edit is an override at a logical index and is dropped when the value returns to that
 * byte's own baseline (the source byte, or 0x20 for an inserted byte).
 * <p>
 * After a successful save the source is the saved file and every span covers it. Undoing a saved
 * insert removes that source range, so the tail keeps its source offsets and is not an override.
 * The document is dirty while any source byte is uncovered, even if no displayed byte is an override.
 */
final class LogicalBytes {
    static final byte INSERTED = 0x20;

    /** Source ranges and overrides removed with a saved insert, so redo can put the same bytes back. */
    static final class SourceGap {
        private final List<ByteSpans.Piece> pieces;
        private final ByteOverrides.Held overrides;
        private final int count;

        SourceGap(List<ByteSpans.Piece> pieces, ByteOverrides.Held overrides, int count) {
            this.pieces = pieces;
            this.overrides = overrides;
            this.count = count;
        }
    }

    private ByteSource source;
    private final ByteSpans spans;
    private final ByteOverrides overrides = new ByteOverrides();

    LogicalBytes(ByteSource source) {
        this.source = source;
        spans = new ByteSpans(source.size());
    }

    long size() { return spans.getSize(); }

    boolean dirty() {
        return !overrides.isEmpty() || !spans.coversSource(source.size());
    }

    /** Swaps the channel after a failed replace. The bytes on disk are still this baseline. */
    void rebind(ByteSource source) {
        if (source.size() != this.source.size()) throw new IllegalStateException("読み直したファイル長が一致しません");
        this.source = source;
    }

    boolean changed(long index) {
        if (index < 0 || index >= size()) return false;
        return spans.getSourceOffset(index) < 0 || overrides.contains(index);
    }

    byte get(long index) {
        Byte override = overrides.get(index);
        return override != null ? override : baseline(index);
    }

    /**
     * A source hole at {@code at} whose saved bytes are exactly {@code count} bytes of 0x20.
     * Filling it puts the saved insert back, so the document matches the baseline again.
     * Returns null when the hole is a different size or the saved bytes are not all 0x20.
     */
    SourceGap matchingBaselineHole(long at, int count) {
        if (count < 1 || at < 0 || at > size()) return null;
        long start = spans.holeStart(at, count, source.size());
        if (start < 0 || !baselineIsInserted(start, count)) return null;
        return new SourceGap(List.of(new ByteSpans.Piece(start, count)), ByteOverrides.Held.EMPTY, count);
    }

    /** Range removed by {@link #removeRange}, enough to restore it exactly once. */
    static final class RemovedRange {
        private final List<ByteSpans.Piece> pieces;
        private final ByteOverrides.Held overrides;
        /** Current values in {@code [at, at + count)} at removal time. */
        final byte[] removedBytes;
        /** Source object at removal time; source restore needs it, and post-save restore checks identity. */
        final ByteSource source;
        final long at;
        final long count;

        RemovedRange(List<ByteSpans.Piece> pieces, ByteOverrides.Held overrides, byte[] removedBytes,
                ByteSource source, long at, long count) {
            this.pieces = pieces;
            this.overrides = overrides;
            this.removedBytes = removedBytes;
            this.source = source;
            this.at = at;
            this.count = count;
        }
    }

    /** The read source; identity distinguishes pre-save from post-save restoration. */
    ByteSource source() {
        return source;
    }

    /**
     * Removes {@code count} bytes at {@code at}, splicing the tail left. No trailing byte is copied.
     * The returned token restores source spans, inserted spans, and overrides exactly; restoring
     * after a successful save falls back to re-inserting the retained removed bytes.
     */
    RemovedRange removeRange(long at, long count) {
        if (count < 1 || at < 0 || count > size() - at) throw new IndexOutOfBoundsException();
        long end = at + count;
        int removedLength = Math.toIntExact(count);
        byte[] removedBytes = new byte[removedLength];
        for (int i = 0; i < removedLength; i++)
            removedBytes[i] = get(at + i);
        ByteSource removedSource = source;
        var cut = spans.cut(at, end, false);
        ByteOverrides.Held held = overrides.removeRange(at, end);
        cut.apply();
        return new RemovedRange(cut.pieces(), held, removedBytes, removedSource, at, count);
    }

    /** Puts back a range removed by {@link #removeRange} at {@code at}. */
    void restoreRemoved(long at, RemovedRange removed) {
        if (at < 0 || at > size()) throw new IndexOutOfBoundsException();
        if (removed.source == source)
            restoreOriginalSpans(at, removed);
        else
            restoreRetainedBytes(at, removed);
    }

    /** Pre-save restore: re-add trimmed spans and held overrides; source offsets are still valid. */
    private void restoreOriginalSpans(long at, RemovedRange removed) {
        long count = removed.count;
        overrides.shiftFrom(at, count);
        spans.restore(at, removed.pieces, count);
        overrides.restore(at, removed.overrides);
    }

    /** Post-save restore: re-insert retained bytes; saved baseline no longer holds the removed range. */
    private void restoreRetainedBytes(long at, RemovedRange removed) {
        int count = Math.toIntExact(removed.count);
        insertGap(at, count);
        for (int i = 0; i < count; i++)
            setValue(at + i, removed.removedBytes[i]);
    }

    private boolean baselineIsInserted(long start, int count) {
        for (long i = 0; i < count; i++) {
            if (source.get(start + i) != INSERTED) return false;
        }
        return true;
    }

    /** The value this logical byte has when it is not an override. */
    byte baseline(long index) {
        long offset = spans.getSourceOffset(index);
        return offset < 0 ? INSERTED : source.get(offset);
    }

    /**
     * Stores {@code value} unless it already equals this byte's live baseline.
     * The baseline is read now, not the one captured when the command was created, so a save can
     * retarget the source and the same command still clears the override when the saved byte returns.
     */
    void setValue(long index, byte value) {
        if (value == baseline(index))
            overrides.remove(index);
        else
            overrides.put(index, value);
    }

    /** Inserts 0x20 bytes, extending a neighboring inserted span when possible. */
    void insertGap(long at, int count) {
        if (count < 1 || at < 0 || at > size()) throw new IndexOutOfBoundsException();
        overrides.shiftFrom(at, count);
        spans.insertGap(at, count);
    }

    /**
     * Removes a saved insert's logical range and remembers the source pieces that filled it.
     * Overrides inside the range are parked with the gap; they belong to edits undone before this
     * insert and must reappear on redo, ahead of those edits being redone.
     */
    SourceGap dropSourceGap(long at, int count) {
        if (count < 1 || at < 0 || count > size() - at) throw new IndexOutOfBoundsException();
        long end = at + count;
        var cut = spans.cut(at, end, true);
        ByteOverrides.Held held = overrides.removeRange(at, end);
        cut.apply();
        return new SourceGap(cut.pieces(), held, count);
    }

    /** Puts back the source bytes removed by {@link #dropSourceGap}. */
    void restoreSourceGap(long at, SourceGap gap) {
        if (at < 0 || at > size()) throw new IndexOutOfBoundsException();
        overrides.shiftFrom(at, gap.count);
        spans.restore(at, gap.pieces, gap.count);
        overrides.restore(at, gap.overrides);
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
