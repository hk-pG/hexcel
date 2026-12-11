package jp.hexcel.ui.grid;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Font families the grid display settings can offer, resolved through the JDK. Injected in
 * tests so headless runs do not depend on OS-installed fonts. Family names come from
 * {@link GraphicsEnvironment#getAvailableFontFamilyNames()}, the stable identifier stored in
 * preferences; localized display names are never persisted.
 */
public interface GridFonts {
    /** Sorted family names usable for the data cells. */
    List<String> families();

    default String label(String family) { return displayName(family); }

    /** Whether {@code family} names a usable font on this system. */
    boolean available(String family);

    /** Font for a confirmed family and point size; call only when {@link #available} holds. */
    Font font(String family, float points);

    /** Logical-font stand-in for code points the chosen family cannot display. */
    default Font fallback(Font primary) {
        return new Font(Font.DIALOG, Font.PLAIN, 1).deriveFont(primary.getSize2D());
    }

    static boolean internal(String family) { return family.startsWith("."); }

    static String displayName(String family) {
        return internal(family) ? "システム内部フォント" : family;
    }

    static GridFonts system() { return SystemCatalog.INSTANCE; }

    final class SystemCatalog {
        private SystemCatalog() {
        }

        private static final GridFonts INSTANCE = new GridFonts() {
            private final GraphicsEnvironment environment = GraphicsEnvironment.getLocalGraphicsEnvironment();
            private final List<String> families = Arrays.stream(environment.getAvailableFontFamilyNames(Locale.ROOT))
                    .distinct().sorted().toList();
            private final List<String> localized = Arrays.asList(environment.getAvailableFontFamilyNames());

            public List<String> families() { return families; }

            public boolean available(String family) {
                if (family == null) return false;
                if (families.contains(family) || localized.contains(family)) return true;
                return family.equalsIgnoreCase(new Font(family, Font.PLAIN, 12).getFamily(Locale.ROOT));
            }

            public String label(String family) {
                if (internal(family) || !available(family)) return displayName(family);
                return displayName(new Font(family, Font.PLAIN, 12).getFamily());
            }

            public Font font(String family, float points) {
                return new Font(family, Font.PLAIN, 1).deriveFont(points);
            }
        };
    }
}
