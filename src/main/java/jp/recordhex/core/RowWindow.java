package jp.recordhex.core;

/** Translates JTable rows to logical rows. Byte offsets belong to WrapLayout. */
public final class RowWindow {
    private final long total;
    private final int capacity;
    private long first;

    public RowWindow(long total, int rowHeight) {
        if (total < 0 || rowHeight <= 0) throw new IllegalArgumentException();
        this.total = total;
        capacity = (int) Math.min(total, Integer.MAX_VALUE / rowHeight);
    }

    public int size() { return capacity; }
    public long first() { return first; }

    public long logical(int viewRow) {
        if (viewRow < 0 || viewRow >= capacity) throw new IndexOutOfBoundsException();
        return first + viewRow;
    }

    /** Keep the current view if possible, otherwise center the requested logical row. */
    public int reveal(long logical) {
        if (logical < 0 || logical >= total) throw new IndexOutOfBoundsException();
        if (logical < first || logical - first >= capacity) {
            first = Math.clamp(logical - capacity / 2L, 0L, total - capacity);
        }
        return (int) (logical - first);
    }
}
