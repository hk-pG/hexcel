package jp.hexcel.ui.grid;

import java.util.Locale;
import java.util.Objects;

/**
 * Per-user grid display settings, independent of per-file saved layouts.
 * Height is one band's height in logical pixels; the preview stacks two bands and the
 * hex-only mode keeps a square cell. Invalid values fall back independently to automatic height or the system font.
 */
public final class GridDisplay {
    enum HeightMode {
        AUTO, MANUAL
    }

    static final int MIN_HEIGHT = 8;
    static final int MAX_HEIGHT = 512;
    static final int MIN_FONT_SIZE = 6;
    static final int MAX_FONT_SIZE = 96;

    public static final GridDisplay SYSTEM = new GridDisplay(HeightMode.AUTO, 0, null, 0f);

    final HeightMode heightMode;
    final int heightPx;
    final String fontFamily;
    final float fontSize;

    GridDisplay(HeightMode heightMode, int heightPx, String fontFamily, float fontSize) {
        Objects.requireNonNull(heightMode);
        this.heightMode = heightMode == HeightMode.MANUAL && heightPx >= MIN_HEIGHT && heightPx <= MAX_HEIGHT
                ? HeightMode.MANUAL
                : HeightMode.AUTO;
        this.heightPx = customHeight() ? heightPx : 0;
        this.fontFamily = validFont(fontFamily, fontSize) ? fontFamily : null;
        this.fontSize = customFont() ? fontSize : 0f;
    }

    private static boolean validFont(String family, float size) {
        return family != null && !family.isBlank() && Float.isFinite(size)
                && size >= MIN_FONT_SIZE && size <= MAX_FONT_SIZE;
    }

    boolean customHeight() { return heightMode == HeightMode.MANUAL; }

    boolean customFont() { return fontFamily != null; }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof GridDisplay that)) return false;
        return heightMode == that.heightMode && heightPx == that.heightPx
                && fontSize == that.fontSize
                && Objects.equals(fontFamily, that.fontFamily);
    }

    @Override
    public int hashCode() {
        return Objects.hash(heightMode, heightPx, fontFamily, fontSize);
    }

    /** Serialized form stored in user preferences, e.g. {@code height=manual:32;font=MS Gothic@12}. */
    public String serialize() {
        StringBuilder out = new StringBuilder();
        out.append("height=").append(customHeight()
                ? "manual:" + heightPx
                : "auto");
        if (customFont()) {
            out.append(";font=").append(fontFamily.replace("\\", "\\\\").replace(";", "\\;").replace("@", "\\@"))
                    .append('@').append(Float.toString(fontSize));
        }
        return out.toString();
    }

    /** Parses a serialized setting; any malformed part falls back to its automatic value. */
    public static GridDisplay parse(String value) {
        Parts parts = new Parts();
        if (value != null) {
            for (String part : splitEscaped(value)) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String key = part.substring(0, eq);
                String val = part.substring(eq + 1);
                if ("height".equals(key)) {
                    parts.height(val);
                } else if ("font".equals(key)) {
                    parts.font(val);
                }
            }
        }
        return new GridDisplay(parts.mode, parts.px, parts.family, parts.size);
    }

    private static final class Parts {
        HeightMode mode = HeightMode.AUTO;
        int px;
        String family;
        float size;

        void height(String val) {
            mode = HeightMode.AUTO;
            px = 0;
            if (!val.startsWith("manual:")) return;
            try {
                px = Integer.parseInt(val.substring("manual:".length()).strip());
                mode = HeightMode.MANUAL;
            } catch (NumberFormatException ignored) {
            }
        }

        void font(String val) {
            family = null;
            size = 0f;
            if ("default".equals(val)) return;
            int at = lastUnescaped(val, '@');
            if (at <= 0) return;
            try {
                size = Float.parseFloat(unescape(val.substring(at + 1)));
                family = unescape(val.substring(0, at));
            } catch (NumberFormatException ignored) {
            }
        }

        private static int lastUnescaped(String text, char c) {
            int last = -1;
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == '\\' && i + 1 < text.length())
                    i++;
                else if (text.charAt(i) == c)
                    last = i;
            }
            return last;
        }
    }

    /** Splits on ';' while honoring backslash escapes written by {@link #serialize()}. */
    private static java.util.List<String> splitEscaped(String text) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                current.append(c).append(text.charAt(++i));
            } else if (c == ';') {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts;
    }

    private static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                out.append(text.charAt(++i));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    @Override
    public String toString() {
        return "GridDisplay[" + serialize().toUpperCase(Locale.ROOT) + "]";
    }
}
