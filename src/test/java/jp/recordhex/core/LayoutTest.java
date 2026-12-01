package jp.recordhex.core;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LayoutTest {
    @ParameterizedTest
    @ValueSource(ints = {1, 16, 80, 3000, 10000, 16384})
    void validBytesRoundTripAcrossLongBoundaries(int width) {
        WrapLayout layout = new WrapLayout(width);
        long[] offsets = {0, width - 1L, width, Integer.MAX_VALUE - 1L, Integer.MAX_VALUE,
                Integer.MAX_VALUE + 1L, Long.MAX_VALUE - 1};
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
    @ValueSource(ints = {1, 28, 32, 56})
    void pixelLimitAndBacktracking(int rowHeight) {
        long cap = Integer.MAX_VALUE / rowHeight;
        for (long total : new long[]{cap - 1, cap, cap + 1, Long.MAX_VALUE}) {
            RowWindow window = new RowWindow(total, rowHeight);
            assertTrue((long) window.size() * rowHeight <= Integer.MAX_VALUE);
            for (long row : new long[]{0, cap - 2, Math.min(cap, total - 1), total - 1, 1, 0}) {
                int visible = window.reveal(row);
                assertEquals(row, window.logical(visible));
            }
        }
    }

    @Test void emptyWindowHasNoSelectableRow() {
        RowWindow window = new RowWindow(0, 28);
        assertEquals(0, window.size());
        assertThrows(IndexOutOfBoundsException.class, () -> window.reveal(0));
    }
}
