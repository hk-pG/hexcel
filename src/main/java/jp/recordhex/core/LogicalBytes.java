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
 */
final class LogicalBytes {
    static final byte INSERTED = 0x20;

    private final ByteSource source;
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

    boolean dirty() { return inserted > 0 || !overrides.isEmpty(); }

    boolean changed(long index) {
        if (index < 0 || index >= size) return false;
        return spanAt(index).inserted() || overrides.containsKey(index);
    }

    byte get(long index) {
        Byte override = overrides.get(index);
        return override != null ? override : baseline(index);
    }

    /** The value this logical byte has when it is not an override. */
    byte baseline(long index) {
        Span span = spanAt(index);
        if (span.inserted()) return INSERTED;
        return source.get(span.sourceStart + (index - span.logicalStart));
    }

    void setValue(long index, byte baseline, byte value) {
        if (value == baseline) overrides.remove(index);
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
