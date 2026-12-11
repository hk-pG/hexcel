package jp.hexcel.core.edit;

import java.util.HexFormat;
import java.util.function.LongFunction;
import jp.hexcel.core.WrapLayout;

/**
 * Chooses the cells of a rectangular copy and renders them as uppercase hex TSV.
 * <p>
 * {@link #region} decides the logical byte of each cell, or that the cell is empty. It does not
 * read file bytes. {@link #field} reads one present byte and formats it. {@link #tsv} joins those
 * fields with tabs and LF and does not add a trailing line break. This type does not read or
 * change an {@link EditSession}. The session places the text on the clipboard.
 */
final class TsvCopy {
    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private TsvCopy() {}

    /**
     * Side-effect free. {@code fileSize} is the logical length {@link WrapLayout} uses.
     * A non-positive row or column count fails before the record width is checked.
     * A record width below 1 then throws from {@link WrapLayout}.
     */
    static Region region(long originRow, int originColumn, int rowCount, int columnCount,
            int recordWidth, long fileSize) {
        if (originRow < 0 || originColumn < 0 || rowCount < 1 || columnCount < 1) {
            throw new IllegalArgumentException();
        }
        return new Region(originRow, originColumn, rowCount, columnCount, new WrapLayout(recordWidth), fileSize);
    }

    /**
     * Uppercase hex TSV for {@code region}. {@code bytes} is read only for a cell whose
     * {@link Region#index} is not negative. Empty fields stay empty.
     */
    static String tsv(Region region, LongFunction<Byte> bytes) {
        var text = new StringBuilder();
        for (int row = 0; row < region.rows(); row++) {
            appendRow(text, region, row, bytes);
        }
        return text.toString();
    }

    /** Two uppercase hex digits, or an empty field when {@code index} is negative. */
    static String field(long index, LongFunction<Byte> bytes) {
        if (index < 0) return "";
        return HEX.toHexDigits(bytes.apply(index));
    }

    private static void appendRow(StringBuilder text, Region region, int row, LongFunction<Byte> bytes) {
        if (row > 0) text.append('\n');
        for (int column = 0; column < region.columns(); column++) {
            if (column > 0) text.append('\t');
            text.append(field(region.index(row, column), bytes));
        }
    }

    /** One rectangle. Offsets passed to {@link #index} are inside this rectangle, not file coordinates. */
    static final class Region {
        private final long originRow;
        private final int originColumn;
        private final int rows;
        private final int columns;
        private final WrapLayout layout;
        private final long fileSize;

        private Region(long originRow, int originColumn, int rows, int columns, WrapLayout layout, long fileSize) {
            this.originRow = originRow;
            this.originColumn = originColumn;
            this.rows = rows;
            this.columns = columns;
            this.layout = layout;
            this.fileSize = fileSize;
        }

        private int rows() { return rows; }

        private int columns() { return columns; }

        /**
         * Logical byte index, or -1 when the cell is past the record width or the file.
         * The row offset uses long addition, so a sum past {@link Long#MAX_VALUE} wraps and is empty.
         */
        long index(int row, int column) {
            if (row < 0 || column < 0 || row >= rows || column >= columns) {
                throw new IndexOutOfBoundsException();
            }
            long fileColumn = (long) originColumn + column;
            if (fileColumn >= layout.width()) return -1;
            return layout.index(originRow + row, (int) fileColumn, fileSize);
        }
    }
}
