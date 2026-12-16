package jp.hexcel.core.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** A bounded, rectangular snapshot of the clipboard. It contains values, not byte columns. */
public final class TextPasteInput {
    private static final int MAX_CHARS = 1_000_000;
    private static final int MAX_CELLS = 100_000;
    private final List<List<String>> rows;
    private final int columns;

    private TextPasteInput(List<List<String>> rows) {
        this.rows = List.copyOf(rows);
        this.columns = rows.getFirst().size();
    }

    public int rowCount() { return rows.size(); }

    public int columnCount() { return columns; }

    String cell(int row, int column) { return rows.get(row).get(column); }

    /** The clipboard may be a literal string or a tab-separated table. Neither evaluates values. */
    public enum Format {
        LITERAL, TABLE
    }

    public static Format suggestFormat(String text) {
        return text.indexOf('\t') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0
                ? Format.TABLE
                : Format.LITERAL;
    }

    public static TextPasteInput parse(String text, Format format) throws TextPasteException {
        Objects.requireNonNull(text);
        Objects.requireNonNull(format);
        if (text.length() > MAX_CHARS)
            throw tooLarge();
        if (format == Format.LITERAL) {
            checkControls(text, 1, 1);
            return new TextPasteInput(List.of(List.of(text)));
        }
        return new TableParser(text).read();
    }

    private static TextPasteException tooLarge() {
        return new TextPasteException("コピーした範囲が大きすぎます。分けて貼り付けてください。");
    }

    private static void checkControls(String cell, int row, int column) throws TextPasteException {
        // An embedded quoted newline or tab is a value in the table, but is not a text edit.
        if (cell.codePoints().anyMatch(Character::isISOControl))
            throw new TextPasteException(row, column, "セル内の改行・タブなどの制御文字は貼り付けられません。");
    }

    /** Assembles rectangular rows; lexical quoting and delimiters are handled by Cells. */
    private static final class TableParser {
        private final Cells cells;
        private final List<List<String>> rows = new ArrayList<>();
        private int count;

        TableParser(String text) { this.cells = new Cells(text); }

        TextPasteInput read() throws TextPasteException {
            do {
                List<String> row = readRow(rows.size() + 1);
                if (!rows.isEmpty() && row.size() != rows.getFirst().size())
                    throw new TextPasteException(rows.size() + 1, row.size(),
                            "表の列数がそろっていません。長方形の範囲をコピーしてください。");
                rows.add(List.copyOf(row));
            } while (cells.nextRow());
            return new TextPasteInput(rows);
        }

        private List<String> readRow(int rowNumber) throws TextPasteException {
            var row = new ArrayList<String>();
            do {
                if (++count > MAX_CELLS) throw tooLarge();
                int column = row.size() + 1;
                String cell = cells.read(rowNumber, column);
                checkControls(cell, rowNumber, column);
                row.add(cell);
            } while (cells.take('\t'));
            return row;
        }
    }

    /** Reads one cell at a time, leaving the delimiter for its owner (row or table). */
    private static final class Cells {
        private final String text;
        private int index;

        Cells(String text) { this.text = text; }

        String read(int row, int column) throws TextPasteException {
            return take('"') ? quoted(row, column) : plain();
        }

        private String plain() {
            int start = index;
            while (!atEnd() && !delimiter(current()))
                index++;
            return text.substring(start, index);
        }

        private String quoted(int row, int column) throws TextPasteException {
            var value = new StringBuilder();
            while (!atEnd()) {
                char ch = text.charAt(index++);
                if (ch != '"') {
                    value.append(ch);
                    continue;
                }
                if (take('"')) {
                    value.append('"');
                    continue;
                }
                if (atEnd() || delimiter(current())) return value.toString();
                break;
            }
            throw new TextPasteException(row, column, "表の引用符が正しく閉じていません。");
        }

        /** A single final row delimiter terminates the last record. A tab does not. */
        boolean nextRow() {
            if (atEnd()) return false;
            if (text.charAt(index++) == '\r') take('\n');
            return !atEnd();
        }

        boolean take(char expected) {
            if (atEnd() || current() != expected) return false;
            index++;
            return true;
        }

        private boolean atEnd() { return index == text.length(); }

        private char current() { return text.charAt(index); }

        private static boolean delimiter(char ch) { return ch == '\t' || ch == '\r' || ch == '\n'; }
    }
}
