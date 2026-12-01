package jp.recordhex.core;

/**
 * Outcome of one TSV paste. {@code row} and {@code column} are 1-based coordinates in the pasted text.
 */
public record PasteResult(Kind kind, int row, int column, String value,
                          boolean trimmedRight, boolean trimmedEnd) {
    public enum Kind { APPLIED, INVALID_CELL, NO_TEXT }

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
        return switch (kind) {
            case NO_TEXT -> "クリップボードに貼り付けられる文字列がありません。";
            case INVALID_CELL -> row + "行" + column + "列の値が不正です: " + preview(value);
            case APPLIED -> trimMessage();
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
