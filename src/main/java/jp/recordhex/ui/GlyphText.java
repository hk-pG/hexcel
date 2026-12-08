package jp.recordhex.ui;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;

/**
 * Draws text code point by code point so glyphs missing from the chosen font are rendered
 * with a fallback font. The decoded text and byte values are never changed; only the paint
 * path substitutes the missing glyph.
 */
final class GlyphText {
    private GlyphText() {
    }

    /** Advance width of {@code text}: {@code primary} where it has the glyph, else {@code fallback}. */
    static int width(Graphics g, String text, Font primary, Font fallback) {
        FontMetrics pm = g.getFontMetrics(primary);
        FontMetrics fm = g.getFontMetrics(fallback);
        int width = 0;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            width += (primary.canDisplay(cp) ? pm : fm).charWidth(cp);
            i += Character.charCount(cp);
        }
        return width;
    }

    /**
     * Draws {@code text} starting at {@code x}/{@code baseline} and returns its advance width.
     * The caller sets the color; fonts are switched per code point as needed.
     */
    static int draw(Graphics g, String text, int x, int baseline, Font primary, Font fallback) {
        FontMetrics pm = g.getFontMetrics(primary);
        FontMetrics fm = g.getFontMetrics(fallback);
        int start = x;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            String s = new String(Character.toChars(cp));
            boolean usePrimary = primary.canDisplay(cp);
            g.setFont(usePrimary ? primary : fallback);
            g.drawString(s, x, baseline);
            x += (usePrimary ? pm : fm).charWidth(cp);
            i += Character.charCount(cp);
        }
        return x - start;
    }
}
