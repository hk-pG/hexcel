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

    private static final class TableParser {
        private final String text;
        private final List<List<String>> rows = new ArrayList<>();
        private int index;
        private int count;

        TableParser(String text) { this.text = text; }

        TextPasteInput read() throws TextPasteException {
            do {
                var row = new ArrayList<String>();
                boolean next;
                do {
                    if (++count > MAX_CELLS) throw tooLarge();
                    int rowNumber = rows.size() + 1;
                    int column = row.size() + 1;
                    String cell = readCell(rowNumber, column);
                    checkControls(cell, rowNumber, column);
                    row.add(cell);
                    next = !atEnd() && text.charAt(index) == '\t';
                    if (next) index++;
                } while (next);
                if (!rows.isEmpty() && row.size() != rows.getFirst().size())
                    throw new TextPasteException(rows.size() + 1, row.size(),
                            "表の列数がそろっていません。長方形の範囲をコピーしてください。");
                rows.add(List.copyOf(row));
                if (!atEnd()) consumeBreak();
                // A single final row delimiter terminates the last record. A tab does not.
            } while (!atEnd());
            return new TextPasteInput(rows);
        }

        private String readCell(int row, int column) throws TextPasteException {
            if (!atEnd() && text.charAt(index) == '"') {
                index++;
                var value = new StringBuilder();
                while (!atEnd()) {
                    char ch = text.charAt(index++);
                    if (ch != '"') {
                        value.append(ch);
                    } else if (!atEnd() && text.charAt(index) == '"') {
                        index++;
                        value.append('"');
                    } else {
                        if (atEnd() || delimiter(text.charAt(index))) return value.toString();
                        break;
                    }
                }
                throw new TextPasteException(row, column, "表の引用符が正しく閉じていません。");
            }
            int start = index;
            while (!atEnd() && !delimiter(text.charAt(index)))
                index++;
            return text.substring(start, index);
        }

        private void consumeBreak() {
            char first = text.charAt(index++);
            if (first == '\r' && !atEnd() && text.charAt(index) == '\n') index++;
        }

        private boolean atEnd() { return index == text.length(); }

        private static boolean delimiter(char ch) { return ch == '\t' || ch == '\r' || ch == '\n'; }
    }
}
