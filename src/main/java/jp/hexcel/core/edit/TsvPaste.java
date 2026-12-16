package jp.hexcel.core.edit;

import java.util.ArrayList;
import java.util.List;
import jp.hexcel.core.WrapLayout;

/**
 * Interprets a rectangular hex TSV and chooses the bytes a paste would write.
 * <p>
 * Cells are checked one at a time. The first value that is not blank and not two hex digits stops
 * the scan, and rows after that cell are not kept. Cells past the record's right edge or the end
 * of the file are still checked when every earlier cell was valid. This type does not read or
 * change an {@link EditSession}. The session commits an accepted plan through one {@code edit}.
 */
final class TsvPaste {
    private TsvPaste() {}

    /**
     * Side-effect free. {@code fileSize} is the logical length {@link WrapLayout} uses.
     * A record width below 1 throws before any cell is judged. An invalid cell returns before
     * later rows are read.
     */
    static Plan plan(CharSequence text, long originRow, int originColumn, int recordWidth, long fileSize) {
        return plan(text, originRow, originColumn, recordWidth, fileSize, 1, 1);
    }

    static Plan plan(CharSequence text, long originRow, int originColumn, int recordWidth, long fileSize,
            int rows, int columns) {
        WrapLayout layout = new WrapLayout(recordWidth);
        int end = endAfterOneTrailingBreak(text);
        if (rows == 1 && columns == 1) {
            PasteResult invalid = firstInvalid(text, end);
            return invalid == null ? place(text, end, layout, originRow, originColumn, fileSize)
                    : Plan.rejected(invalid);
        }
        return TsvSelectionPaste.plan(text, end,
                new TsvTiling.Destination(layout, fileSize, originRow, originColumn),
                new TsvTiling.Shape(rows, columns));
    }

    /**
     * Accepted plans carry the bytes that fit. A rejection carries no writes.
     * {@code indexes} and {@code values} are the same length.
     */
    record Plan(PasteResult result, long[] indexes, byte[] values) {
        Plan {
            if (indexes.length != values.length) throw new IllegalArgumentException();
        }

        static Plan rejected(PasteResult result) {
            return new Plan(result, new long[0], new byte[0]);
        }

        static Plan empty() {
            return new Plan(PasteResult.applied(false, false), new long[0], new byte[0]);
        }

        private static Plan accepted(boolean trimRight, boolean trimEnd, List<Long> indexes, List<Byte> values) {
            long[] at = new long[indexes.size()];
            byte[] bytes = new byte[values.size()];
            for (int i = 0; i < at.length; i++) {
                at[i] = indexes.get(i);
                bytes[i] = values.get(i);
            }
            return new Plan(PasteResult.applied(trimRight, trimEnd), at, bytes);
        }
    }

    /** One trailing CR, LF, or CRLF is not a row. Looks at the last two characters only. */
    private static int endAfterOneTrailingBreak(CharSequence text) {
        int end = text.length();
        if (end == 0) return 0;
        char last = text.charAt(end - 1);
        if (last != '\n' && last != '\r') return end;
        if (last == '\n' && end >= 2 && text.charAt(end - 2) == '\r') return end - 2;
        return end - 1;
    }

    /** The first non-blank cell that is not two hex digits, including a cell that cannot be written. */
    private static PasteResult firstInvalid(CharSequence text, int end) {
        var cells = new Cells(text, end);
        while (cells.next()) {
            if (cells.isBlank() || cells.isHexByte()) continue;
            return PasteResult.invalid(cells.row() + 1, cells.column() + 1, cells.text());
        }
        return null;
    }

    private static Plan place(CharSequence text, int end, WrapLayout layout, long originRow,
            int originColumn, long fileSize) {
        var cells = new Cells(text, end);
        var indexes = new ArrayList<Long>();
        var values = new ArrayList<Byte>();
        boolean trimRight = false;
        boolean trimEnd = false;
        while (cells.next()) {
            Target target = locate(layout, originRow, originColumn, fileSize, cells.row(), cells.column());
            if (target.pastRight()) {
                trimRight = true;
            } else if (target.pastEnd()) {
                trimEnd = true;
            } else if (!cells.isBlank()) {
                indexes.add(target.index());
                values.add(cells.hexByte());
            }
        }
        return Plan.accepted(trimRight, trimEnd, indexes, values);
    }

    /**
     * Where one cell would land. A column past the record width is only a right trim, even when
     * that row is also past the file. The file end is the other trim.
     */
    private static Target locate(WrapLayout layout, long originRow, int originColumn, long fileSize,
            int rowOffset, int columnOffset) {
        long column = (long) originColumn + columnOffset;
        if (column >= layout.width()) return Target.rightEdge();
        long logicalRow;
        try {
            logicalRow = Math.addExact(originRow, rowOffset);
        } catch (ArithmeticException ex) {
            return Target.fileEnd();
        }
        // column is below the int record width, so the narrowing is exact.
        long index = layout.index(logicalRow, (int) column, fileSize);
        if (index < 0) return Target.fileEnd();
        return Target.write(index);
    }

    /** A cell inside the record and the file, or one of the two trims. */
    private record Target(Kind kind, long index) {
        enum Kind {
            WRITE, RIGHT, END
        }

        private static Target write(long index) { return new Target(Kind.WRITE, index); }

        private static Target rightEdge() { return new Target(Kind.RIGHT, -1); }

        private static Target fileEnd() { return new Target(Kind.END, -1); }

        private boolean pastRight() { return kind == Kind.RIGHT; }

        private boolean pastEnd() { return kind == Kind.END; }
    }

    /**
     * Walks TSV cells inside {@code [0, end)} without keeping them. A tab, CR, LF, or CRLF ends a
     * cell. The character after CR is not read until the next cell is requested, so a rejected
     * cell does not pull in the following row. One empty cell remains after a delimiter that is
     * still inside the range, matching a trailing tab or a blank row.
     */
    static final class Cells {
        private final CharSequence text;
        private final int end;
        private int index;
        private int from;
        private int row;
        private int column;
        private int cellFrom;
        private int cellTo;
        private int cellRow;
        private int cellColumn;
        private boolean skipLineFeed;
        private boolean finished;

        Cells(CharSequence text, int end) {
            this.text = text;
            this.end = end;
            this.finished = end == 0;
        }

        boolean next() {
            if (finished) return false;
            consumePendingLineFeed();
            int delimiter = findDelimiter();
            if (delimiter < 0) {
                publish(from, end);
                finished = true;
                return true;
            }
            publish(from, delimiter);
            advancePast(text.charAt(delimiter));
            return true;
        }

        /** A CR may be the first half of CRLF. The LF is read only if another cell is requested. */
        private void consumePendingLineFeed() {
            if (!skipLineFeed) return;
            skipLineFeed = false;
            if (index < end && text.charAt(index) == '\n') index++;
            from = index;
        }

        private int findDelimiter() {
            for (int i = index; i < end; i++) {
                char c = text.charAt(i);
                if (c == '\t' || c == '\n' || c == '\r') return i;
            }
            return -1;
        }

        private void publish(int start, int stop) {
            cellRow = row;
            cellColumn = column;
            cellFrom = start;
            cellTo = stop;
        }

        private void advancePast(char delimiter) {
            index = cellTo + 1;
            from = index;
            if (delimiter == '\t') {
                column++;
                return;
            }
            if (delimiter == '\r') skipLineFeed = true;
            row++;
            column = 0;
        }

        int row() { return cellRow; }

        int column() { return cellColumn; }

        boolean isBlank() { return cellFrom == cellTo; }

        boolean isHexByte() {
            return cellTo - cellFrom == 2
                    && hexDigit(text.charAt(cellFrom)) >= 0
                    && hexDigit(text.charAt(cellTo - 1)) >= 0;
        }

        byte hexByte() {
            return (byte) ((hexDigit(text.charAt(cellFrom)) << 4) | hexDigit(text.charAt(cellFrom + 1)));
        }

        String text() {
            return text.subSequence(cellFrom, cellTo).toString();
        }
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }
}
