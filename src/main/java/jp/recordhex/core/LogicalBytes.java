package jp.recordhex.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;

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
        final long[] pieces;
        final long[] offsets;
        final byte[] values;

        SourceGap(long[] pieces, long[] offsets, byte[] values) {
            this.pieces = pieces;
            this.offsets = offsets;
            this.values = values;
        }

        int byteCount() {
            int count = 0;
            for (int i = 0; i < pieces.length; i += 2) count = Math.addExact(count, Math.toIntExact(pieces[i + 1]));
            return count;
        }
    }

    private ByteSource source;
    private final ArrayList<Span> spans = new ArrayList<>();
    private final HashMap<Long, Byte> overrides = new HashMap<>();
    private long size;
    private long inserted;

    LogicalBytes(ByteSource source) {
        this.source = source;
        size = source.size();
        if (size > 0) spans.add(new Span(0, 0, size));
    }

    long size() { return size; }

    boolean dirty() {
        return inserted > 0 || !overrides.isEmpty() || sourceCoverage() != source.size();
    }

    /** Swaps the channel after a failed replace. The bytes on disk are still this baseline. */
    void rebind(ByteSource source) {
        if (source.size() != this.source.size()) throw new IllegalStateException("読み直したファイル長が一致しません");
        this.source = source;
    }

    boolean changed(long index) {
        if (index < 0 || index >= size) return false;
        return spanAt(index).inserted() || overrides.containsKey(index);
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
        if (!canHoldHole(at, count)) return null;
        long[] hole = holeAt(at);
        if (hole == null || hole[0] < 0 || hole[1] - hole[0] != count) return null;
        if (!baselineIsInserted(hole[0], count)) return null;
        return new SourceGap(new long[] {hole[0], count}, new long[0], new byte[0]);
    }

    private boolean canHoldHole(long at, int count) {
        return count >= 1 && at >= 0 && at <= size;
    }

    /** Range removed by {@link #removeRange}, enough to restore it exactly once. */
    static final class RemovedRange {
        /** (kind, sourceOffset, length) triples in logical order; kind 0 = source byte, kind 1 = inserted byte. */
        final long[] pieces;
        /** Overrides inside the range, offsets relative to {@code at}. */
        final long[] heldOffsets;
        final byte[] heldValues;
        /** Current values in {@code [at, at + count)} at removal time. */
        final byte[] removedBytes;
        /** Source object at removal time; source restore needs it, and post-save restore checks identity. */
        final ByteSource source;
        final long at;
        final long count;

        RemovedRange(long[] pieces, long[] heldOffsets, byte[] heldValues, byte[] removedBytes,
                     ByteSource source, long at, long count) {
            this.pieces = pieces;
            this.heldOffsets = heldOffsets;
            this.heldValues = heldValues;
            this.removedBytes = removedBytes;
            this.source = source;
            this.at = at;
            this.count = count;
        }
    }

    /** The read source; identity distinguishes pre-save from post-save restoration. */
    ByteSource source() { return source; }

    /**
     * Removes {@code count} bytes at {@code at}, splicing the tail left. No trailing byte is copied.
     * The returned token restores source spans, inserted spans, and overrides exactly; restoring
     * after {@link #rebase} falls back to re-inserting the retained removed bytes.
     */
    RemovedRange removeRange(long at, long count) {
        if (count < 1 || at < 0 || count > size - at) throw new IndexOutOfBoundsException();
        long end = at + count;
        int removedLength = Math.toIntExact(count);
        byte[] removedBytes = new byte[removedLength];
        for (int i = 0; i < removedLength; i++) removedBytes[i] = get(at + i);
        ByteSource removedSource = source;
        var rebuilt = new ArrayList<Span>();
        var pieces = new ArrayList<Long>();
        long insertedRemoved = 0;
        for (Span span : spans) insertedRemoved += cutSpan(span, at, end, rebuilt, pieces);
        HeldOverrides held = holdOverrides(at, end, removedLength);
        spans.clear();
        spans.addAll(rebuilt);
        overrides.clear();
        overrides.putAll(held.kept);
        size -= count;
        inserted -= insertedRemoved;
        retarget(0);
        return new RemovedRange(
                longs(pieces), held.offsets, held.values, removedBytes, removedSource, at, count);
    }

    /** Trims {@code span} to outside {@code [at, end)}; returns inserted overlap; records removed source pieces. */
    private static long cutSpan(Span span, long at, long end, ArrayList<Span> rebuilt, ArrayList<Long> pieces) {
        long spanEnd = span.logicalStart + span.length;
        if (spanEnd <= at || span.logicalStart >= end) {
            rebuilt.add(span);
            return 0;
        }
        if (span.logicalStart < at) {
            rebuilt.add(span.inserted()
                    ? new Span(span.logicalStart, -1, at - span.logicalStart)
                    : new Span(span.logicalStart, span.sourceStart, at - span.logicalStart));
        }
        long overlapStart = Math.max(span.logicalStart, at);
        long overlapEnd = Math.min(spanEnd, end);
        long overlap = overlapEnd - overlapStart;
        if (span.inserted()) {
            pieces.add(1L);
            pieces.add(-1L);
            pieces.add(overlap);
        } else {
            pieces.add(0L);
            pieces.add(span.sourceStart + (overlapStart - span.logicalStart));
            pieces.add(overlap);
        }
        if (spanEnd > end) {
            long suffix = end - span.logicalStart;
            rebuilt.add(new Span(end, span.inserted() ? -1 : span.sourceStart + suffix, spanEnd - end));
        }
        return span.inserted() ? overlap : 0;
    }

    /** Puts back a range removed by {@link #removeRange} at {@code at}. */
    void restoreRemoved(long at, RemovedRange removed) {
        if (at < 0 || at > size) throw new IndexOutOfBoundsException();
        if (removed.source == source) restoreOriginalSpans(at, removed);
        else restoreRetainedBytes(at, removed);
    }

    /** Pre-save restore: re-add trimmed spans and held overrides; source offsets are still valid. */
    private void restoreOriginalSpans(long at, RemovedRange removed) {
        long count = removed.count;
        shiftOverrides(at, count);
        int index;
        if (at == size) {
            index = spans.size();
        } else {
            index = find(at);
            Span span = spans.get(index);
            long offset = at - span.logicalStart;
            if (offset > 0) {
                spans.add(index + 1, span.suffix(offset));
                index++;
            }
        }
        long[] pieces = removed.pieces;
        long insertedRestored = 0;
        for (int p = 0; p + 2 < pieces.length; p += 3) {
            boolean insertedSpan = pieces[p] == 1;
            spans.add(index + p / 3, new Span(at, insertedSpan ? -1 : pieces[p + 1], pieces[p + 2]));
            if (insertedSpan) insertedRestored += pieces[p + 2];
        }
        size += count;
        inserted += insertedRestored;
        for (int i = 0; i < removed.heldOffsets.length; i++) overrides.put(at + removed.heldOffsets[i], removed.heldValues[i]);
        retarget(0);
        mergeAdjacent();
    }

    /** Post-save restore: re-insert retained bytes; saved baseline no longer holds the removed range. */
    private void restoreRetainedBytes(long at, RemovedRange removed) {
        long count = removed.count;
        int countInt = Math.toIntExact(count);
        shiftOverrides(at, count);
        int index;
        if (at == size) {
            index = spans.size();
        } else {
            index = find(at);
            Span span = spans.get(index);
            long offset = at - span.logicalStart;
            if (offset > 0) {
                if (span.inserted()) throw new IllegalStateException("基準の復元が未保存の挿入と重なります");
                spans.add(index + 1, span.suffix(offset));
                index++;
            }
        }
        spans.add(index, new Span(at, -1, count));
        size += count;
        inserted += count;
        retarget(0);
        for (int i = 0; i < countInt; i++) setValue(at + i, removed.removedBytes[i]);
        mergeAdjacent();
    }

    /** Merges contiguous source spans, then re-lays-out. Inserted span boundaries are kept. */
    private void mergeAdjacent() {
        for (int i = 0; i + 1 < spans.size(); ) {
            Span first = spans.get(i);
            Span second = spans.get(i + 1);
            // contiguous source spans rejoin; inserted span boundaries are kept so insert-undo matches
            boolean contiguousSource = !first.inserted() && !second.inserted()
                    && first.sourceStart + first.length == second.sourceStart;
            if (!contiguousSource) {
                i++;
                continue;
            }
            first.length += second.length;
            spans.remove(i + 1);
        }
        retarget(0);
    }

    /** {@code [start, end)} in the baseline, or null when {@code at} is not the edge of a source span. */
    private long[] holeAt(long at) {
        if (spans.isEmpty()) return at == 0 ? new long[] {0, source.size()} : null;
        if (at == size) return holeAfterLast();
        return holeBefore(at);
    }

    private long[] holeAfterLast() {
        Span last = spans.get(spans.size() - 1);
        if (last.inserted()) return null;
        return new long[] {last.sourceStart + last.length, source.size()};
    }

    private long[] holeBefore(long at) {
        int index = find(at);
        Span span = spans.get(index);
        if (span.logicalStart != at || span.inserted()) return null;
        if (index == 0) return new long[] {0, span.sourceStart};
        Span previous = spans.get(index - 1);
        if (previous.inserted()) return null;
        return new long[] {previous.sourceStart + previous.length, span.sourceStart};
    }

    private boolean baselineIsInserted(long start, int count) {
        for (long i = 0; i < count; i++) {
            if (source.get(start + i) != INSERTED) return false;
        }
        return true;
    }

    /** The value this logical byte has when it is not an override. */
    byte baseline(long index) {
        Span span = spanAt(index);
        if (span.inserted()) return INSERTED;
        return source.get(span.sourceStart + (index - span.logicalStart));
    }

    /**
     * Stores {@code value} unless it already equals this byte's live baseline.
     * The baseline is read now, not the one captured when the command was created, so a save can
     * retarget the source and the same command still clears the override when the saved byte returns.
     */
    void setValue(long index, byte value) {
        if (value == baseline(index)) overrides.remove(index);
        else overrides.put(index, value);
    }

    /** True when {@code at} falls strictly inside a span, so an insert there divides it. */
    boolean splitsSpan(long at) {
        if (at <= 0 || at >= size) return false;
        return at != spanAt(at).logicalStart;
    }

    /**
     * Inserts {@code count} bytes of 0x20 at {@code at}. {@code split} must match
     * {@link #splitsSpan(long)} so undo can join the same span again.
     */
    void insertGap(long at, int count, boolean split) {
        if (count < 1 || at < 0 || at > size) throw new IndexOutOfBoundsException();
        if (split != splitsSpan(at)) throw new IllegalStateException("挿入の分割位置が履歴と一致しません");
        shiftOverrides(at, count);
        int from;
        if (at == size) {
            spans.add(new Span(at, -1, count));
            from = spans.size() - 1;
        } else {
            int index = find(at);
            Span span = spans.get(index);
            long offset = at - span.logicalStart;
            if (offset == 0) {
                spans.add(index, new Span(at, -1, count));
            } else {
                Span right = span.suffix(offset);
                spans.add(index + 1, new Span(at, -1, count));
                spans.add(index + 2, right);
            }
            from = index;
        }
        size += count;
        inserted += count;
        retarget(from);
    }

    /**
     * Removes a saved insert's logical range and remembers the source pieces that filled it.
     * Overrides inside the range are parked with the gap; they belong to edits undone before this
     * insert and must reappear on redo, ahead of those edits being redone.
     */
    SourceGap dropSourceGap(long at, int count) {
        long end = endOfDroppedRange(at, count);
        var rebuilt = new ArrayList<Span>();
        long[] pieces = sourcePieces(at, end, rebuilt);
        HeldOverrides held = holdOverrides(at, end, count);
        spans.clear();
        spans.addAll(rebuilt);
        overrides.clear();
        overrides.putAll(held.kept);
        size -= count;
        retarget(0);
        return new SourceGap(pieces, held.offsets, held.values);
    }

    private long endOfDroppedRange(long at, int count) {
        if (count < 1 || at < 0 || (long) count > size - at) throw new IndexOutOfBoundsException();
        return at + count;
    }

    /** Spans outside {@code [at, end)} stay. The overlap is returned as source offset, length pairs. */
    private long[] sourcePieces(long at, long end, ArrayList<Span> rebuilt) {
        var pieceList = new ArrayList<Long>();
        for (Span span : spans) keepOrCut(span, at, end, rebuilt, pieceList);
        return packedPieces(pieceList, end - at);
    }

    private static void keepOrCut(Span span, long at, long end, ArrayList<Span> rebuilt, ArrayList<Long> pieces) {
        long spanEnd = span.logicalStart + span.length;
        if (spanEnd <= at || span.logicalStart >= end) {
            rebuilt.add(span);
            return;
        }
        if (span.inserted()) throw new IllegalStateException("保存済みの挿入範囲に未保存の挿入が残っています");
        if (span.logicalStart < at) {
            rebuilt.add(new Span(span.logicalStart, span.sourceStart, at - span.logicalStart));
        }
        long overlapStart = Math.max(span.logicalStart, at);
        long overlapEnd = Math.min(spanEnd, end);
        pieces.add(span.sourceStart + (overlapStart - span.logicalStart));
        pieces.add(overlapEnd - overlapStart);
        if (spanEnd > end) {
            long suffix = end - span.logicalStart;
            rebuilt.add(new Span(end, span.sourceStart + suffix, spanEnd - end));
        }
    }

    private static long[] packedPieces(ArrayList<Long> pieceList, long count) {
        long covered = 0;
        var pieces = new long[pieceList.size()];
        for (int i = 0; i < pieceList.size(); i++) {
            pieces[i] = pieceList.get(i);
            if ((i & 1) == 1) covered += pieceList.get(i);
        }
        if (covered != count) throw new IllegalStateException("保存済みの挿入範囲が基準と一致しません");
        return pieces;
    }

    /** Overrides inside the range are parked. Later keys shift back by the removed length. */
    private HeldOverrides holdOverrides(long at, long end, int count) {
        var kept = new HashMap<Long, Byte>();
        var offsets = new ArrayList<Long>();
        var values = new ArrayList<Byte>();
        for (var entry : overrides.entrySet()) {
            classifyOverride(entry.getKey(), entry.getValue(), at, end, count, kept, offsets, values);
        }
        return new HeldOverrides(kept, longs(offsets), bytesOf(values));
    }

    private static void classifyOverride(long key, byte value, long at, long end, int count,
            HashMap<Long, Byte> kept, ArrayList<Long> offsets, ArrayList<Byte> values) {
        if (key >= at && key < end) {
            offsets.add(key - at);
            values.add(value);
        } else if (key >= end) {
            kept.put(key - count, value);
        } else {
            kept.put(key, value);
        }
    }

    private static long[] longs(ArrayList<Long> values) {
        var out = new long[values.size()];
        for (int i = 0; i < values.size(); i++) out[i] = values.get(i);
        return out;
    }

    private static byte[] bytesOf(ArrayList<Byte> values) {
        var out = new byte[values.size()];
        for (int i = 0; i < values.size(); i++) out[i] = values.get(i);
        return out;
    }

    private static final class HeldOverrides {
        private final HashMap<Long, Byte> kept;
        private final long[] offsets;
        private final byte[] values;

        private HeldOverrides(HashMap<Long, Byte> kept, long[] offsets, byte[] values) {
            this.kept = kept;
            this.offsets = offsets;
            this.values = values;
        }
    }

    /** Puts back the source bytes removed by {@link #dropSourceGap}. */
    void restoreSourceGap(long at, SourceGap gap) {
        int count = gap.byteCount();
        if (count < 1 || at < 0 || at > size) throw new IndexOutOfBoundsException();
        shiftOverrides(at, count);
        int index;
        if (at == size) {
            index = spans.size();
        } else {
            index = find(at);
            Span span = spans.get(index);
            long offset = at - span.logicalStart;
            if (offset > 0) {
                if (span.inserted()) throw new IllegalStateException("基準の復元が未保存の挿入と重なります");
                spans.add(index + 1, span.suffix(offset));
                index++;
            }
        }
        for (int p = 0; p < gap.pieces.length; p += 2) {
            spans.add(index + p / 2, new Span(at, gap.pieces[p], gap.pieces[p + 1]));
        }
        size += count;
        for (int i = 0; i < gap.offsets.length; i++) overrides.put(at + gap.offsets[i], gap.values[i]);
        retarget(0);
    }

    /** Removes an insertion previously made at {@code at}. Joins a span that this insert divided. */
    void removeGap(long at, int count, boolean split) {
        if (count < 1 || at < 0 || at > size - count) throw new IndexOutOfBoundsException();
        int index = find(at);
        Span span = spans.get(index);
        if (!span.inserted() || span.logicalStart != at || span.length != count) {
            throw new IllegalStateException("挿入の取り消しが履歴と一致しません");
        }
        long end = at + count;
        for (long key : overrides.keySet()) {
            if (key >= at && key < end) throw new IllegalStateException("挿入範囲に未取消の上書きがあります");
        }
        spans.remove(index);
        size -= count;
        inserted -= count;
        if (split) joinSplit(index - 1);
        shiftOverrides(end, -count);
        retarget(Math.max(index - 1, 0));
    }

    private void joinSplit(int left) {
        if (left < 0 || left + 1 >= spans.size()) {
            throw new IllegalStateException("分割の復元に隣の区間がありません");
        }
        Span first = spans.get(left);
        Span second = spans.get(left + 1);
        boolean bothInserted = first.inserted() && second.inserted();
        boolean contiguousSource = !first.inserted() && !second.inserted()
                && first.sourceStart + first.length == second.sourceStart;
        if (!bothInserted && !contiguousSource) {
            throw new IllegalStateException("分割の復元が区間の並びに一致しません");
        }
        first.length += second.length;
        spans.remove(left + 1);
    }

    private long sourceCoverage() {
        long covered = 0;
        for (Span span : spans) if (!span.inserted()) covered += span.length;
        return covered;
    }

    private void shiftOverrides(long from, long delta) {
        if (delta == 0 || overrides.isEmpty()) return;
        var keys = new ArrayList<Long>();
        for (long key : overrides.keySet()) if (key >= from) keys.add(key);
        keys.sort(delta > 0 ? Comparator.reverseOrder() : Comparator.naturalOrder());
        for (long key : keys) overrides.put(key + delta, overrides.remove(key));
    }

    private void retarget(int from) {
        long cursor = from <= 0 || spans.isEmpty()
                ? 0
                : spans.get(from - 1).logicalStart + spans.get(from - 1).length;
        for (int i = Math.max(from, 0); i < spans.size(); i++) {
            Span span = spans.get(i);
            span.logicalStart = cursor;
            cursor += span.length;
        }
        if (cursor != size) throw new IllegalStateException("論理長が区間と一致しません");
    }

    private Span spanAt(long index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        return spans.get(find(index));
    }

    private int find(long index) {
        int lo = 0;
        int hi = spans.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Span span = spans.get(mid);
            if (index < span.logicalStart) hi = mid - 1;
            else if (index >= span.logicalStart + span.length) lo = mid + 1;
            else return mid;
        }
        throw new IndexOutOfBoundsException();
    }

    /** {@code sourceStart} is negative for an inserted span. */
    private static final class Span {
        long logicalStart;
        final long sourceStart;
        long length;

        Span(long logicalStart, long sourceStart, long length) {
            this.logicalStart = logicalStart;
            this.sourceStart = sourceStart;
            this.length = length;
        }

        boolean inserted() { return sourceStart < 0; }

        /** Keeps the prefix and returns the suffix. {@code offset} is relative to this span. */
        Span suffix(long offset) {
            long rightSource = sourceStart < 0 ? -1 : sourceStart + offset;
            Span right = new Span(logicalStart + offset, rightSource, length - offset);
            length = offset;
            return right;
        }
    }
}
