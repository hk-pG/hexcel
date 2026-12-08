package jp.recordhex.core;

/** Maps file bytes to logical records. A viewport move must never change this mapping. */
public record WrapLayout(int width) {
    public WrapLayout {
        if (width < 1) throw new IllegalArgumentException("レコード長は1以上です");
    }

    public long rows(long length) {
        if (length < 0) throw new IllegalArgumentException("Negative length");
        return length == 0 ? 0 : row(length - 1) + 1;
    }

    public long row(long index) {
        if (index < 0) throw new IndexOutOfBoundsException();
        return index / width;
    }

    public int column(long index) {
        if (index < 0) throw new IndexOutOfBoundsException();
        return (int) (index % width);
    }

    /** Returns -1 for padding, including coordinates beyond the last representable byte. */
    public long index(long row, int column, long length) {
        if (row < 0 || column < 0 || column >= width || row >= rows(length)) return -1;
        long start = row * width;
        return column < length - start ? start + column : -1;
    }

    /** Byte range {@code [start, end)} of rows {@code firstRow..lastRow} inclusive. */
    public record Range(long start, long end) {
    }

    /**
     * Full byte range covered by logical rows {@code firstRow} to {@code lastRow} inclusive,
     * regardless of column. A short final row contributes only its existing bytes.
     * The range is clipped to {@code length}; start and end are {@code long}.
     */
    public Range recordRange(long firstRow, long lastRow, long length) {
        if (length < 0) throw new IllegalArgumentException("Negative length");
        if (firstRow < 0 || lastRow < firstRow || lastRow >= rows(length)) throw new IndexOutOfBoundsException();
        long start = Math.multiplyExact(firstRow, width);
        long lastRowStart = Math.multiplyExact(lastRow, width);
        long end = lastRowStart + Math.min(width, length - lastRowStart);
        return new Range(start, end);
    }
}
