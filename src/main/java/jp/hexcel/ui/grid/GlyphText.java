package jp.hexcel.ui.grid;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;

/** Shared glyph selection and advances for measurement, painting and the IME caret. */
record GlyphText(Font primaryFont, Font fallbackFont, FontMetrics primary, FontMetrics fallback) {
    int ascent() { return Math.max(primary.getMaxAscent(), fallback.getMaxAscent()); }

    int descent() { return Math.max(primary.getMaxDescent(), fallback.getMaxDescent()); }

    int height() { return ascent() + descent() + Math.max(primary.getLeading(), fallback.getLeading()); }

    private FontMetrics forGlyph(int codePoint) {
        return primaryFont.canDisplay(codePoint) ? primary : fallback;
    }

    int width(String text) {
        long width = 0;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            width += forGlyph(cp).charWidth(cp);
            i += Character.charCount(cp);
        }
        return (int) Math.min(width, Integer.MAX_VALUE);
    }

    void draw(Graphics graphics, String text, int x, int baseline) {
        var clip = graphics.getClipBounds();
        long right = clip == null ? Long.MAX_VALUE : (long) clip.x + clip.width;
        for (int i = 0; i < text.length() && x < right;) {
            int cp = text.codePointAt(i);
            int next = i + Character.charCount(cp);
            FontMetrics metrics = forGlyph(cp);
            graphics.setFont(metrics == primary ? primaryFont : fallbackFont);
            graphics.drawString(text.substring(i, next), x, baseline);
            x += metrics.charWidth(cp);
            i = next;
        }
    }
}
