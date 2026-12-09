package jp.recordhex.core;

/**
 * Translates JTable rows to logical rows. Byte offsets belong to WrapLayout.
 * <p>
 * The view never holds more rows than fit in an int pixel height, so a file longer than that
 * is reached by sliding this window. A slide of N rows changes the origin by N until the file
 * ends: consecutive origins share every row except the ones that entered or left.
 */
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

    /** Returns the JTable row, or -1 if the logical row is outside the current window. */
    public int view(long logicalRow) {
        return logicalRow >= first && logicalRow - first < capacity ? (int) (logicalRow - first) : -1;
    }

    /**
     * Slides the origin by the smallest distance that includes {@code logical}.
     * A row already in view keeps the current origin, so a one-row step never jumps.
     */
    public int reveal(long logical) {
        if (logical < 0 || logical >= total) throw new IndexOutOfBoundsException();
        if (logical < first)
            first = logical;
        else if (logical - first >= capacity) first = logical - capacity + 1;
        long max = total - capacity;
        if (first > max) first = max;
        if (first < 0) first = 0;
        return (int) (logical - first);
    }

    /**
     * Moves the origin by exactly {@code rows} when the file has room.
     * Returns the applied distance, which is shorter only at the start or end.
     */
    public long scrollBy(long rows) {
        if (capacity == 0 || rows == 0) return 0;
        long max = total - capacity;
        long next = rows > 0
                ? (rows > max - first ? max : first + rows)
                : (rows < -first ? 0 : first + rows);
        long applied = next - first;
        first = next;
        return applied;
    }
}
