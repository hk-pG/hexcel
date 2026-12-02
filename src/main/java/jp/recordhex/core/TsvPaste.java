package jp.recordhex.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Interprets a rectangular hex TSV and chooses the bytes a paste would write.
 * <p>
 * Parsing, the check of every cell, and the {@link WrapLayout} placement finish before the caller
 * writes anything. Cells past the record's right edge or the end of the file are still checked.
 * This type does not read or change an {@link EditSession}. The session commits an accepted plan
 * through one {@code edit}.
 */
final class TsvPaste {
    private TsvPaste() {}

    /**
     * Side-effect free. {@code fileSize} is the logical length {@link WrapLayout} uses.
     * A record width below 1 throws before any cell is judged.
     */
    static Plan plan(String text, long originRow, int originColumn, int recordWidth, long fileSize) {
        WrapLayout layout = new WrapLayout(recordWidth);
        List<List<String>> table = rows(text);
        PasteResult invalid = firstInvalid(table);
        if (invalid != null) return Plan.rejected(invalid);
        return place(table, layout, originRow, originColumn, fileSize);
    }

    /**
     * Accepted plans carry the bytes that fit. A rejection carries no writes.
     * {@code indexes} and {@code values} are the same length.
     */
    record Plan(PasteResult result, long[] indexes, byte[] values) {
        Plan {
            if (indexes.length != values.length) throw new IllegalArgumentException();
        }

        private static Plan rejected(PasteResult result) {
            return new Plan(result, new long[0], new byte[0]);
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

    /** One trailing CR, LF, or CRLF is not a row. A trailing tab remains an empty field. */
    private static List<List<String>> rows(String text) {
        String body = stripOneTrailingBreak(text);
        if (body.isEmpty()) return List.of();
        String[] lines = body.split("\r\n|\n|\r", -1);
        var table = new ArrayList<List<String>>(lines.length);
        for (String line : lines) table.add(Arrays.asList(line.split("\t", -1)));
        return table;
    }

    /** Drops one trailing CR, LF, or CRLF so a spreadsheet's final line break is not an extra row. */
    private static String stripOneTrailingBreak(String text) {
        if (text.endsWith("\r\n")) return text.substring(0, text.length() - 2);
        if (text.endsWith("\n") || text.endsWith("\r")) return text.substring(0, text.length() - 1);
        return text;
    }

    /** The first non-blank cell that is not two hex digits, including a cell that cannot be written. */
    private static PasteResult firstInvalid(List<List<String>> table) {
        for (int r = 0; r < table.size(); r++) {
            List<String> cells = table.get(r);
            for (int c = 0; c < cells.size(); c++) {
                String cell = cells.get(c);
                if (!cell.isEmpty() && !isHexByte(cell)) return PasteResult.invalid(r + 1, c + 1, cell);
            }
        }
        return null;
    }

    private static Plan place(List<List<String>> table, WrapLayout layout, long originRow,
                              int originColumn, long fileSize) {
        var indexes = new ArrayList<Long>();
        var values = new ArrayList<Byte>();
        boolean trimRight = false;
        boolean trimEnd = false;
        for (int r = 0; r < table.size(); r++) {
            List<String> cells = table.get(r);
            for (int c = 0; c < cells.size(); c++) {
                String cell = cells.get(c);
                Target target = locate(layout, originRow, originColumn, fileSize, r, c);
                if (target.pastRight()) {
                    trimRight = true;
                } else if (target.pastEnd()) {
                    trimEnd = true;
                } else if (!cell.isEmpty()) {
                    indexes.add(target.index());
                    values.add(parseHex(cell));
                }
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
        enum Kind { WRITE, RIGHT, END }

        private static Target write(long index) { return new Target(Kind.WRITE, index); }
        private static Target rightEdge() { return new Target(Kind.RIGHT, -1); }
        private static Target fileEnd() { return new Target(Kind.END, -1); }

        private boolean pastRight() { return kind == Kind.RIGHT; }
        private boolean pastEnd() { return kind == Kind.END; }
    }

    private static boolean isHexByte(String cell) {
        return cell.length() == 2 && hexDigit(cell.charAt(0)) >= 0 && hexDigit(cell.charAt(1)) >= 0;
    }

    private static byte parseHex(String cell) {
        return (byte) ((hexDigit(cell.charAt(0)) << 4) | hexDigit(cell.charAt(1)));
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }
}
