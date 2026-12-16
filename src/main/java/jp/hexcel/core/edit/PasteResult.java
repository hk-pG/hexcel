package jp.hexcel.core.edit;

/**
 * Outcome of one TSV paste. {@code row} and {@code column} are 1-based coordinates in the pasted text.
 */
public record PasteResult(Kind kind, int row, int column, String value,
        boolean trimmedRight, boolean trimmedEnd, String detail) {
    public enum Kind {
        APPLIED, INVALID_CELL, NO_TEXT, INCOMPATIBLE_SELECTION, OUT_OF_BOUNDS, TOO_LARGE
    }

    public PasteResult(Kind kind, int row, int column, String value, boolean trimmedRight, boolean trimmedEnd) {
        this(kind, row, column, value, trimmedRight, trimmedEnd, null);
    }

    static PasteResult selection(Kind kind, String message) {
        return new PasteResult(kind, 0, 0, null, false, false, message);
    }

    static PasteResult applied(boolean trimmedRight, boolean trimmedEnd) {
        return new PasteResult(Kind.APPLIED, 0, 0, null, trimmedRight, trimmedEnd);
    }

    static PasteResult invalid(int row, int column, String value) {
        return new PasteResult(Kind.INVALID_CELL, row, column, value, false, false);
    }

    static PasteResult noText() {
        return new PasteResult(Kind.NO_TEXT, 0, 0, null, false, false);
    }

    /** Null when the paste needs no dialog. */
    public String message() {
        if (detail != null) return detail;
        return switch (kind) {
        case NO_TEXT -> "クリップボードに貼り付けられる文字列がありません。";
        case INVALID_CELL -> row + "行" + column + "列の値が不正です: " + preview(value);
        case APPLIED -> trimMessage();
        case INCOMPATIBLE_SELECTION, OUT_OF_BOUNDS, TOO_LARGE -> "選択範囲に貼り付けられません。";
        };
    }

    private String trimMessage() {
        if (trimmedRight && trimmedEnd) return "レコードの右端とファイルの末尾を超えた部分を切り捨てました。";
        if (trimmedRight) return "レコードの右端を超えた部分を切り捨てました。";
        if (trimmedEnd) return "ファイルの末尾を超えた部分を切り捨てました。";
        return null;
    }

    private static String preview(String value) {
        var shown = new StringBuilder();
        int limit = Math.min(value.length(), 8);
        for (int i = 0; i < limit; i++) {
            char c = value.charAt(i);
            shown.append(Character.isISOControl(c) ? '?' : c);
        }
        if (value.length() > 8) shown.append('…');
        return shown.toString();
    }
}
