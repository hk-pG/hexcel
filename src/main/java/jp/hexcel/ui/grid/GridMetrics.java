package jp.hexcel.ui.grid;

import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Rectangle;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableCellRenderer;

/** Resolved fonts and Swing logical-pixel geometry for one grid (including the settings sample). */
record GridMetrics(GlyphText glyphs, FontMetrics headings, int minBandHeight, int bandHeight,
        int columnWidth, int rowHeight, int headerHeight, int rowHeaderWidth,
        int hexPadX, int hexPadY) {
    static final int GRID_LINE = 1;
    static final int PREVIEW_PADDING = 3;
    static final int FRAME_INSET = 1;
    static final int HEADER_PADDING = 3;
    static final int ROW_HEADER_PADDING = 6;
    private static final Font DEFAULT_FONT = new Font(Font.DIALOG, Font.PLAIN, 12);

    static GridMetrics resolve(Component component, GridDisplay display, GridFonts fonts, Font dataOverride,
            Font headingOverride, int columns, long records, boolean preview, boolean namedColumns) {
        Font primary = dataOverride != null ? dataOverride : dataFont(display, fonts);
        Font heading = headingOverride != null ? headingOverride : themeFont("TableHeader.font");
        Font fallback = fonts.fallback(primary);
        GlyphText glyphs = new GlyphText(primary, fallback, component.getFontMetrics(primary),
                component.getFontMetrics(fallback));
        FontMetrics headings = component.getFontMetrics(heading);
        int minBand = Math.max(glyphs.height() + 2 * PREVIEW_PADDING, (headings.getHeight() + 1) / 2);
        int band = Math.max(minBand, display.heightPx);
        int hexWidth = 2 * "0123456789ABCDEF_!".chars()
                .mapToObj(Character::toString).mapToInt(glyphs::width).max().orElseThrow();
        int representativeWidth = "Aあ漢Ａ０\uFFFD\uD842\uDFB7".codePoints()
                .mapToObj(Character::toString).mapToInt(glyphs::width).max().orElseThrow();
        Insets border = focusInsets();
        int hexPadX = Math.max(PREVIEW_PADDING, Math.max(border.left, border.right));
        int hexPadY = Math.max(PREVIEW_PADDING, Math.max(border.top, border.bottom));
        int headerDigit = widestDigit(headings);
        int headerWidth = Integer.toString(columns).length() * headerDigit + 2 * HEADER_PADDING;
        int rowHeaderWidth = rowHeaderWidth(records, headerDigit);
        int side = Math.max(band, Math.max(headerWidth, Math.max(
                Math.max(hexWidth + 2 * hexPadX, representativeWidth + 2 * PREVIEW_PADDING),
                Math.max(glyphs.height() + 2 * hexPadY, headings.getHeight())) + GRID_LINE));
        int headerHeight = (namedColumns ? 2 : 1) * headings.getHeight() + 2 * HEADER_PADDING;
        return new GridMetrics(glyphs, headings, minBand, band, side, preview ? 2 * band + GRID_LINE : side,
                headerHeight, rowHeaderWidth, hexPadX, hexPadY);
    }

    private static int widestDigit(FontMetrics headings) {
        return "0123456789".chars().map(headings::charWidth).max().orElseThrow();
    }

    private static int rowHeaderWidth(long records, int digitWidth) {
        return Long.toString(Math.max(1, records)).length() * digitWidth + 2 * ROW_HEADER_PADDING;
    }

    GridMetrics withRecordCount(long records) {
        return new GridMetrics(glyphs, headings, minBandHeight, bandHeight, columnWidth, rowHeight, headerHeight,
                rowHeaderWidth(records, widestDigit(headings)), hexPadX, hexPadY);
    }

    private static Font themeFont(String key) {
        Font font = UIManager.getFont(key);
        return font == null ? DEFAULT_FONT : font;
    }

    static Font dataFont(GridDisplay display, GridFonts fonts) {
        if (display.customFont() && fonts.available(display.fontFamily))
            return fonts.font(display.fontFamily, display.fontSize);
        return themeFont("Table.font");
    }

    private static Insets focusInsets() {
        Insets maximum = new Insets(0, 0, 0, 0);
        var renderer = new DefaultTableCellRenderer();
        for (String key : new String[] { "Table.focusCellHighlightBorder", "Table.focusSelectedCellHighlightBorder",
                "Table.cellNoFocusBorder" }) {
            var border = UIManager.getBorder(key);
            if (border == null) continue;
            Insets insets = border.getBorderInsets(renderer);
            maximum.top = Math.max(maximum.top, insets.top);
            maximum.left = Math.max(maximum.left, insets.left);
            maximum.bottom = Math.max(maximum.bottom, insets.bottom);
            maximum.right = Math.max(maximum.right, insets.right);
        }
        return maximum;
    }

    GridMetrics withRowHeight(int height) {
        return new GridMetrics(glyphs, headings, minBandHeight, bandHeight, columnWidth, height, headerHeight,
                rowHeaderWidth, hexPadX, hexPadY);
    }

    Font dataFont() { return glyphs.primaryFont(); }

    Font headingFont() { return headings.getFont(); }

    int headerBaseline(int line) {
        return HEADER_PADDING + headings.getAscent() + line * headings.getHeight();
    }

    int rowNumberBaseline(int height) {
        return (height - headings.getHeight()) / 2 + headings.getAscent();
    }

    static int bandBoundary(int innerHeight) { return innerHeight / 2; }

    Rectangle previewBand(Rectangle cell, boolean top) {
        int mid = bandBoundary(cell.height);
        return top ? new Rectangle(cell.x, cell.y, cell.width, mid)
                : new Rectangle(cell.x, cell.y + mid, cell.width, cell.height - mid);
    }

    void paintData(Graphics graphics, String text, Rectangle band, Color color, boolean preview) {
        if (text.isEmpty()) return;
        int padX = preview ? PREVIEW_PADDING : hexPadX;
        int padY = preview ? PREVIEW_PADDING : hexPadY;
        Graphics clipped = graphics.create();
        try {
            clipped.clipRect(band.x + padX, band.y + padY, band.width - 2 * padX, band.height - 2 * padY);
            clipped.setColor(color);
            int baseline = band.y + (band.height - glyphs.height()) / 2 + glyphs.ascent();
            int advance = glyphs.width(text);
            glyphs.draw(clipped, text, textOrigin(band, advance, padX), baseline);
        } finally {
            clipped.dispose();
        }
    }

    int compositionCaret(Rectangle band, String composition, int insertion) {
        if (composition.isEmpty()) return band.x + PREVIEW_PADDING;
        int start = textOrigin(band, glyphs.width(composition), PREVIEW_PADDING);
        int advance = glyphs.width(composition.substring(0, insertion));
        return (int) Math.min(band.x + band.width - PREVIEW_PADDING, (long) start + advance);
    }

    private static int textOrigin(Rectangle band, int advance, int padding) {
        return band.x + Math.max(padding, (band.width - advance) / 2);
    }

    /** Keeps the longest fitting code-point prefix followed by an ellipsis. */
    String visibleColumnName(String name, int width) {
        int available = width - 2 * HEADER_PADDING;
        if (headings.stringWidth(name) <= available) return name;
        String ellipsis = "…";
        if (headings.stringWidth(ellipsis) > available) return "";
        int low = 0;
        int high = name.length() - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (headings.stringWidth(name.substring(0, mid) + ellipsis) <= available)
                low = mid;
            else
                high = mid - 1;
        }
        if (low > 0 && Character.isHighSurrogate(name.charAt(low - 1))) low--;
        return name.substring(0, low) + ellipsis;
    }
}
