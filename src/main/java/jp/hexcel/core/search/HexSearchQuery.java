package jp.hexcel.core.search;

/** Converts Hex query text to a byte sequence for searching. */
final class HexSearchQuery {
    private HexSearchQuery() {}

    static byte[] parse(String text) {
        if (text == null) return null;
        int digits = countHexDigits(text);
        if (digits <= 0 || (digits & 1) == 1) return null;
        return packBytes(text, digits / 2);
    }

    /** Counts digits in the query, or returns -1 at the first invalid character. */
    private static int countHexDigits(String text) {
        int digits = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (whitespace(c)) continue;
            if (hex(c) < 0) return -1;
            digits++;
        }
        return digits;
    }

    /** Packs a validated query with exactly two digits per byte. */
    private static byte[] packBytes(String text, int byteCount) {
        byte[] out = new byte[byteCount];
        int high = -1;
        int at = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (whitespace(c)) continue;
            int digit = hex(c);
            if (high < 0)
                high = digit;
            else {
                out[at++] = (byte) ((high << 4) | digit);
                high = -1;
            }
        }
        return out;
    }

    private static boolean whitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }
}
