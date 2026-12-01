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
}
