package jp.hexcel.core.edit;

/** A text paste was rejected before changing bytes. Source coordinates are 1-based when present. */
public final class TextPasteException extends Exception {
    private final int row;
    private final int column;

    TextPasteException(String reason) {
        this(0, 0, reason);
    }

    TextPasteException(int row, int column, String reason) {
        super(row == 0 ? reason : "コピー元 " + row + "行" + column + "列: " + reason);
        this.row = row;
        this.column = column;
    }

    static TextPasteException at(int row, int column, String reason) {
        return new TextPasteException(row + 1, column + 1, reason);
    }

    public int row() { return row; }

    public int column() { return column; }
}
