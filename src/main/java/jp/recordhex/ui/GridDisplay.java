package jp.recordhex.ui;

import java.util.Locale;
import java.util.Objects;

/**
 * Per-user grid display settings, independent of per-file saved layouts.
 * Height is one band's height in logical pixels; the preview stacks two bands and the
 * hex-only mode keeps a square cell. A non-positive {@code heightPx} or a null
 * {@code fontFamily} selects the automatic/system value.
 */
final class GridDisplay {
    enum HeightMode {
        AUTO, MANUAL
    }

    static final GridDisplay SYSTEM = new GridDisplay(HeightMode.AUTO, 0, null, 0f);

    final HeightMode heightMode;
    final int heightPx;
    final String fontFamily;
    final float fontSize;

    GridDisplay(HeightMode heightMode, int heightPx, String fontFamily, float fontSize) {
        this.heightMode = Objects.requireNonNull(heightMode);
        this.heightPx = heightPx;
        this.fontFamily = fontFamily == null || fontFamily.isBlank() ? null : fontFamily;
        this.fontSize = fontSize;
    }

    boolean customHeight() { return heightMode == HeightMode.MANUAL && heightPx > 0; }

    boolean customFont() { return fontFamily != null && fontSize > 0f; }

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
    String serialize() {
        StringBuilder out = new StringBuilder();
        out.append("height=").append(heightMode == HeightMode.MANUAL && heightPx > 0
                ? "manual:" + heightPx
                : "auto");
        if (customFont()) {
            out.append(";font=").append(fontFamily.replace("\\", "\\\\").replace(";", "\\;").replace("@", "\\@"))
                    .append('@').append(Float.toString(fontSize));
        }
        return out.toString();
    }

    /** Parses a serialized setting; any malformed part falls back to its automatic value. */
    static GridDisplay parse(String value) {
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
            if (!val.startsWith("manual:")) return;
            try {
                int parsed = Integer.parseInt(val.substring("manual:".length()).strip());
                if (parsed > 0) {
                    mode = HeightMode.MANUAL;
                    px = parsed;
                }
            } catch (NumberFormatException ignored) {
            }
        }

        void font(String val) {
            if ("default".equals(val)) return;
            int at = lastUnescaped(val, '@');
            if (at <= 0) return;
            try {
                float parsed = Float.parseFloat(unescape(val.substring(at + 1)));
                String name = unescape(val.substring(0, at));
                if (!name.isBlank() && parsed > 0f) {
                    family = name;
                    size = parsed;
                }
            } catch (NumberFormatException ignored) {
            }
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

    private static int lastUnescaped(String text, char c) {
        for (int i = text.length() - 1; i >= 0; i--) {
            if (text.charAt(i) == c && (i == 0 || text.charAt(i - 1) != '\\')) return i;
        }
        return -1;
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
