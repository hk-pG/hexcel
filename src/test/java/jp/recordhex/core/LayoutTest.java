package jp.recordhex.core;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LayoutTest {
    @ParameterizedTest
    @ValueSource(ints = { 1, 16, 80, 3000, 10000, 16384 })
    void validBytesRoundTripAcrossLongBoundaries(int width) {
        WrapLayout layout = new WrapLayout(width);
        long[] offsets = { 0, width - 1L, width, Integer.MAX_VALUE - 1L, Integer.MAX_VALUE,
                Integer.MAX_VALUE + 1L, Long.MAX_VALUE - 1 };
        for (long offset : offsets) {
            long size = offset + 1;
            assertEquals(offset, layout.index(layout.row(offset), layout.column(offset), size));
            assertEquals(-1, layout.index(layout.row(offset), layout.column(offset) + 1, size));
            assertEquals(-1, layout.index(layout.rows(size), 0, size));
        }
        assertEquals(0, layout.rows(0));
        assertEquals(-1, layout.index(0, 0, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 28, 32, 56 })
    void pixelLimitAndBacktracking(int rowHeight) {
        long cap = Integer.MAX_VALUE / rowHeight;
        for (long total : new long[] { cap - 1, cap, cap + 1, Long.MAX_VALUE }) {
            RowWindow window = new RowWindow(total, rowHeight);
            assertTrue((long) window.size() * rowHeight <= Integer.MAX_VALUE);
            for (long row : new long[] { 0, cap - 2, Math.min(cap, total - 1), total - 1, 1, 0 }) {
                int visible = window.reveal(row);
                assertEquals(row, window.logical(visible));
            }
        }
    }

    @Test
    void emptyWindowHasNoSelectableRow() {
        RowWindow window = new RowWindow(0, 28);
        assertEquals(0, window.size());
        assertEquals(0, window.scrollBy(1));
        assertEquals(0, window.scrollBy(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> window.reveal(0));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 28, 32, 56 })
    void scrollStepsAcrossThePixelBoundaryWithoutGaps(int rowHeight) {
        long cap = Integer.MAX_VALUE / rowHeight;
        for (long total : new long[] { 1, cap - 1, cap, cap + 1, cap + 4, Long.MAX_VALUE }) {
            RowWindow window = new RowWindow(total, rowHeight);
            assertTrue((long) window.size() * rowHeight <= Integer.MAX_VALUE);
            assertTrue(window.size() <= Integer.MAX_VALUE);
            long max = total - window.size();
            assertEquals(max, window.scrollBy(Long.MAX_VALUE));
            assertEquals(0, window.scrollBy(1));
            assertEquals(max, window.first());
            if (max > 0) {
                assertEquals(-1, window.scrollBy(-1));
                assertEquals(max - 1, window.first());
                assertEquals(1, window.scrollBy(1));
                assertContiguous(window);
            }
            assertEquals(-max, window.scrollBy(-max));
            assertEquals(0, window.first());
            assertEquals(0, window.scrollBy(-1));
            if (total > window.size()) {
                assertEquals(window.size() - 1, window.reveal((long) window.size() - 1));
                assertEquals(0, window.first());
                int landed = window.reveal(window.size());
                assertEquals(1, window.first());
                assertEquals((long) window.size(), window.logical(landed));
                assertEquals(0, window.reveal(0));
                assertEquals(0, window.first());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 3000, 10001, 16384 })
    void slidingTheWindowKeepsTheSameLogicalByte(int width) {
        for (int rowHeight : new int[] { 1, 28, 56 }) {
            long cap = Integer.MAX_VALUE / rowHeight;
            long fileRows = cap + 3;
            int tail = width == 1 ? width : Math.min(17, width - 1);
            long length = (fileRows - 1) * width + tail;
            WrapLayout layout = new WrapLayout(width);
            assertEquals(fileRows, layout.rows(length));
            RowWindow window = new RowWindow(layout.rows(length), rowHeight);
            assertTrue(layout.rows(length) > window.size());
            long last = length - 1;
            int view = window.reveal(layout.row(last));
            assertEquals(last, layout.index(window.logical(view), layout.column(last), length));
            if (tail < width) assertEquals(-1, layout.index(window.logical(view), tail, length));
            long origin = window.first();
            assertEquals(-1, window.scrollBy(-1));
            int restored = window.reveal(layout.row(last));
            assertEquals(origin, window.first());
            assertEquals(last, layout.index(window.logical(restored), layout.column(last), length));
            assertContiguous(window);
        }
    }

    private static void assertContiguous(RowWindow window) {
        assertEquals(window.first(), window.logical(0));
        if (window.size() > 1) assertEquals(window.first() + 1, window.logical(1));
        assertEquals(window.first() + window.size() - 1, window.logical(window.size() - 1));
    }
}
