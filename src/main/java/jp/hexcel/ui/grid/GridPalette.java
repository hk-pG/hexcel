package jp.hexcel.ui.grid;

import java.awt.Color;

/**
 * Immutable semantic colors. Light keeps its historical state colors; normal cells,
 * headers and surrounding viewports continue to use their original system LAF colors.
 */
public record GridPalette(
        Color BACKGROUND,
        Color INPUT_BG,
        Color SELECT_BG,
        Color EMPTY_BG,
        Color CURRENT_HIT_BG,
        Color HIT_BG,
        Color CHANGED_BG,
        Color FF_BG,
        Color INK,
        Color ZERO_INK,
        Color INPUT_FRAME,
        Color GRID,
        Color HEADER_BG,
        Color HEADER_INK) {
    public static final GridPalette LIGHT = new GridPalette(
            new Color(0xFFFFFF),
            new Color(0xFFE397),
            new Color(0xB5D7F7),
            new Color(0xE6E8EB),
            new Color(0xFF9430),
            new Color(0xD6C4F7),
            new Color(0xC6EDD4),
            new Color(0xF6DAE7),
            new Color(0x1B2228),
            new Color(0x70767D),
            new Color(0x3C444E),
            new Color(0x8B9096),
            new Color(0xF0F2F4),
            new Color(0x1B2228));
    public static final GridPalette DARK = new GridPalette(
            new Color(0x181C22),
            new Color(0x59401D),
            new Color(0x244970),
            new Color(0x282E36),
            new Color(0x773A20),
            new Color(0x45335F),
            new Color(0x234B38),
            new Color(0x563246),
            new Color(0xF0F3F6),
            new Color(0xBEC8D4),
            new Color(0xF8FAFC),
            new Color(0x667483),
            new Color(0x282F39),
            new Color(0xE4EAF0));

    Color background(Color plain, boolean input, boolean selected, boolean empty,
            boolean current, boolean hit, boolean changed, boolean ff) {
        if (input) return INPUT_BG;
        if (selected) return SELECT_BG;
        if (empty) return EMPTY_BG;
        if (current) return CURRENT_HIT_BG;
        if (hit) return HIT_BG;
        if (changed) return CHANGED_BG;
        if (ff) return FF_BG;
        return plain;
    }

    Color hexInk(String hex, Color foreground) {
        return "00".equals(hex) ? ZERO_INK : foreground;
    }
}
