package jp.recordhex.ui;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.List;

/**
 * Font families the grid display settings can offer, resolved through the JDK. Injected in
 * tests so headless runs do not depend on OS-installed fonts. Family names come from
 * {@link GraphicsEnvironment#getAvailableFontFamilyNames()}, the stable identifier stored in
 * preferences; localized display names are never persisted.
 */
interface GridFonts {
    /** Sorted family names usable for the data cells. */
    List<String> families();

    /** Whether {@code family} names a usable font on this system. */
    boolean available(String family);

    /** Font for a confirmed family and point size; call only when {@link #available} holds. */
    Font font(String family, float points);

    /** Logical-font stand-in for code points the chosen family cannot display. */
    static Font glyphFallback(Font primary) {
        return new Font(Font.DIALOG, Font.PLAIN, Math.max(1, Math.round(primary.getSize2D())));
    }

    static GridFonts system() {
        return new GridFonts() {
            public List<String> families() {
                String[] names = GraphicsEnvironment.getLocalGraphicsEnvironment()
                        .getAvailableFontFamilyNames();
                return Arrays.stream(names).distinct().sorted().toList();
            }

            public boolean available(String family) {
                return family != null && families().contains(family);
            }

            public Font font(String family, float points) {
                return new Font(family, Font.PLAIN, Math.max(1, Math.round(points)));
            }
        };
    }
}
