package jp.hexcel.core.edit;

import java.util.ArrayList;
import java.util.List;

/** Ordered source and inserted spans indexed by logical byte position. */
final class ByteSpans {
    /** A retained segment in logical order. A negative source start denotes inserted bytes. */
    record Piece(long sourceStart, long length) {
    }

    /** A validated cut, prepared before the caller removes the associated overrides. */
    final class Cut {
        private final ArrayList<Span> remaining;
        private final List<Piece> pieces;
        private final long length;

        private Cut(ArrayList<Span> remaining, List<Piece> pieces, long length) {
            this.remaining = remaining;
            this.pieces = List.copyOf(pieces);
            this.length = length;
        }

        List<Piece> pieces() { return pieces; }

        void apply() {
            spans = remaining;
            size -= length;
            mergeAdjacentFrom(0, spans.size());
        }
    }

    private ArrayList<Span> spans = new ArrayList<>();
    private long size;

    ByteSpans(long sourceSize) {
        size = sourceSize;
        if (size > 0) spans.add(new Span(0, 0, size));
    }

    long getSize() { return size; }

    boolean coversSource(long sourceSize) {
        if (size != sourceSize) return false;
        for (Span span : spans)
            if (span.inserted()) return false;
        return true;
    }

    /** The original file offset or a negative value for an inserted byte. */
    long getSourceOffset(long index) {
        return spans.get(find(index)).sourceOffset(index);
    }

    /** Returns the start of an exact-sized source hole, or -1 when there is none. */
    long holeStart(long at, int count, long sourceSize) {
        int index = at == size ? spans.size() : find(at);
        long end = sourceSize;
        if (index < spans.size()) {
            Span next = spans.get(index);
            if (next.logicalStart != at || next.inserted()) return -1;
            end = next.sourceStart;
        }
        long start = 0;
        if (index > 0) {
            Span previous = spans.get(index - 1);
            if (previous.inserted()) return -1;
            start = previous.sourceStart + previous.length;
        }
        return end - start == count ? start : -1;
    }

    /** Retains both sides of the cut and records the removed pieces in order. */
    Cut cut(long at, long end, boolean sourceOnly) {
        var remaining = new ArrayList<Span>();
        var pieces = new ArrayList<Piece>();
        long covered = 0;
        for (Span span : spans) {
            long overlapStart = Math.max(at, span.logicalStart);
            long overlapEnd = Math.min(end, span.end());
            if (overlapStart >= overlapEnd) {
                remaining.add(span);
                continue;
            }
            if (sourceOnly && span.inserted()) {
                throw new IllegalStateException("保存済みの挿入範囲に未保存の挿入が残っています");
            }
            span.keepOutside(overlapStart, overlapEnd, remaining);
            long length = overlapEnd - overlapStart;
            pieces.add(new Piece(span.sourceOffset(overlapStart), length));
            covered += length;
        }
        if (covered != end - at) throw new IllegalStateException("削除範囲が論理区間と一致しません");
        return new Cut(remaining, pieces, covered);
    }

    /** Reopens the range using its original source offsets and inserted runs. */
    void restore(long at, List<Piece> pieces, long count) {
        int index = splitAt(at, at == size ? spans.size() : find(at));
        for (Piece piece : pieces)
            spans.add(index++, new Span(at, piece.sourceStart(), piece.length()));
        size += count;
        mergeAdjacentFrom(0, spans.size());
    }

    /** Extends an inserted span at the splice boundary, or creates a new one. */
    void insertGap(long at, int count) {
        int index = at == size ? spans.size() : find(at);
        int neighbor = neighboringInsertion(at, index);
        size += count;
        if (neighbor >= 0) {
            spans.get(neighbor).length += count;
            mergeAdjacentFrom(neighbor, neighbor);
        } else {
            spans.add(splitAt(at, index), new Span(at, -1, count));
            mergeAdjacentFrom(index, index + 1);
        }
    }

    private int neighboringInsertion(long at, int index) {
        if (index < spans.size()) {
            Span current = spans.get(index);
            if (current.inserted()) return index;
            if (current.logicalStart != at) return -1;
        }
        return index > 0 && spans.get(index - 1).inserted() ? index - 1 : -1;
    }

    /** Validates the splice before overrides move, then removes it when the caller commits. */
    Runnable removableInsertion(long at, int count) {
        if (count < 1 || at < 0 || at > size - count) throw new IndexOutOfBoundsException();
        int index = find(at);
        Span span = spans.get(index);
        if (!span.inserted() || at + count > span.end()) {
            throw new IllegalStateException("挿入の取り消しが履歴と一致しません");
        }
        return () -> {
            span.length -= count;
            size -= count;
            if (span.length == 0) spans.remove(index);
            mergeAdjacentFrom(Math.max(0, index - 1), index);
        };
    }

    /** Returns the splice index, splitting the containing span if needed. */
    private int splitAt(long at, int index) {
        if (index == spans.size()) return index;
        Span span = spans.get(index);
        if (at == span.logicalStart) return index;
        spans.add(index + 1, span.slice(at, span.end()));
        span.length = at - span.logicalStart;
        return index + 1;
    }

    /** Merges around the splice, then repositions the affected tail. */
    private void mergeAdjacentFrom(int from, int through) {
        for (int i = from; i <= through && i + 1 < spans.size();) {
            Span first = spans.get(i);
            Span second = spans.get(i + 1);
            if (first.joins(second)) {
                first.length += second.length;
                spans.remove(i + 1);
                through--;
            } else {
                i++;
            }
        }
        long cursor = from == 0 ? 0 : spans.get(from - 1).end();
        for (int i = from; i < spans.size(); i++) {
            Span span = spans.get(i);
            span.logicalStart = cursor;
            cursor += span.length;
        }
        if (cursor != size) throw new IllegalStateException("論理長が区間と一致しません");
    }

    private int find(long index) {
        int lo = 0;
        int hi = spans.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Span span = spans.get(mid);
            if (index < span.logicalStart)
                hi = mid - 1;
            else if (index >= span.end())
                lo = mid + 1;
            else
                return mid;
        }
        throw new IndexOutOfBoundsException();
    }

    private static final class Span {
        private long logicalStart;
        private final long sourceStart;
        private long length;

        Span(long logicalStart, long sourceStart, long length) {
            this.logicalStart = logicalStart;
            this.sourceStart = sourceStart;
            this.length = length;
        }

        boolean inserted() { return sourceStart < 0; }

        long end() { return logicalStart + length; }

        long sourceOffset(long index) {
            return inserted() ? -1 : sourceStart + (index - logicalStart);
        }

        boolean joins(Span next) {
            return inserted() ? next.inserted() : sourceStart + length == next.sourceStart;
        }

        Span slice(long start, long end) {
            return new Span(start, sourceOffset(start), end - start);
        }

        void keepOutside(long start, long end, ArrayList<Span> remaining) {
            if (logicalStart < start) remaining.add(slice(logicalStart, start));
            if (end < end()) remaining.add(slice(end, end()));
        }
    }
}
