package jp.recordhex.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.datatransfer.Clipboard;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import jp.recordhex.core.LayoutStore;
import jp.recordhex.ui.ReviewDialogs.CloseChoice;
import org.junit.jupiter.api.Test;

/** Grid font selection: specified family+size, fallback, persistence, theme interplay. */
class GridFontTest {
    private static GridDisplay font(String family, float size) {
        return new GridDisplay(GridDisplay.HeightMode.AUTO, 0, family, size);
    }

    @Test
    void specifiedFontAppliesAndAutoHeightRecalculates() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[64]),
                        new Clipboard("d"))) {
                    HexGrid grid = new HexGrid(session, 8, () -> {
                    });
                    FakeFonts fake = new FakeFonts();
                    grid.setFonts(fake);
                    int autoBefore = grid.bandHeight();
                    Font defaultFont = UIManager.getFont("Table.font");

                    grid.applyDisplay(font("Fake Serif", 20f));
                    assertEquals("Serif", grid.getFont().getFamily());
                    assertEquals(20f, grid.getFont().getSize2D(), 0.01);
                    assertTrue(grid.bandHeight() > autoBefore,
                            "auto band height grows with the larger font");
                    assertEquals(2 * grid.bandHeight() + grid.getRowMargin(), grid.getRowHeight());

                    // Manual height keeps the specified value but still clamps to the new minimum.
                    grid.applyDisplay(new GridDisplay(GridDisplay.HeightMode.MANUAL, 10, "Fake Serif", 20f));
                    assertEquals(grid.minBandHeight(), grid.bandHeight());
                    grid.applyDisplay(new GridDisplay(GridDisplay.HeightMode.MANUAL, 100, "Fake Serif", 20f));
                    assertEquals(100, grid.bandHeight());

                    // Back to system default restores the theme table font.
                    grid.applyDisplay(GridDisplay.SYSTEM);
                    assertEquals(defaultFont, grid.getFont());
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void missingOrInvalidFontFallsBackButKeepsTheRequest() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[16]),
                        new Clipboard("d"))) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    grid.setFonts(new FakeFonts());
                    Font defaultFont = UIManager.getFont("Table.font");

                    grid.applyDisplay(font("Removed Family", 18f));
                    assertEquals(defaultFont, grid.getFont(), "uninstalled family uses system default");
                    assertTrue(grid.display().customFont());
                    assertEquals("Removed Family", grid.display().fontFamily,
                            "the requested value stays visible to the settings dialog");
                    assertEquals(18f, grid.display().fontSize, 0.01);

                    // A non-positive size is not a custom font at all.
                    GridDisplay bad = new GridDisplay(GridDisplay.HeightMode.AUTO, 0, "Fake Serif", 0f);
                    assertFalse(bad.customFont());
                    assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("font=Fake Serif@0"));
                    assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("font=Fake Serif@-3"));
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void persistedFontSurvivesStoreRoundTripAndReapply() throws Exception {
        MemoryStore store = new MemoryStore();
        GridDisplay custom = font("Fake Mono", 24f);
        store.write(custom.serialize());
        GridDisplay loaded = GridDisplayStore.load(store);
        assertEquals(custom, loaded);
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[16]),
                        new Clipboard("d"))) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    grid.setFonts(new FakeFonts());
                    grid.applyDisplay(loaded);
                    assertEquals("Monospaced", grid.getFont().getFamily());
                    assertEquals(24f, grid.getFont().getSize2D(), 0.01);
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void themeSwitchKeepsSpecifiedFontAndDefaultFollowsTheme() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var laf = UIManager.getLookAndFeel();
            var metal = javax.swing.plaf.metal.MetalLookAndFeel.getCurrentTheme();
            FontDialogs dialogs = new FontDialogs();
            MemoryThemeStore themeStore = new MemoryThemeStore();
            ReviewApp app = new ReviewApp(new JPanel(), dialogs, new Clipboard("font"),
                    LayoutStore.inMemory());
            app.configureFonts(new FakeFonts());
            app.configureTheme(themeStore, AppTheme::install);
            try {
                app.openSource(ByteSource.of(new byte[256]), null, "one");
                HexGrid grid = app.gridAt(0);
                app.applyDisplay(font("Fake Serif", 28f));
                Font specified = grid.getFont();
                assertEquals("Serif", specified.getFamily());

                app.switchTheme(AppTheme.DARK);
                assertEquals(specified, grid.getFont(), "specified font survives the LAF reset");
                app.switchTheme(AppTheme.LIGHT);
                assertEquals(specified, grid.getFont());

                app.applyDisplay(GridDisplay.SYSTEM);
                assertEquals(UIManager.getFont("Table.font"), grid.getFont(),
                        "system default tracks the current theme");
                app.switchTheme(AppTheme.DARK);
                assertEquals(UIManager.getFont("Table.font"), grid.getFont());
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            } finally {
                app.closeAll();
                try {
                    javax.swing.plaf.metal.MetalLookAndFeel.setCurrentTheme(metal);
                    UIManager.setLookAndFeel(laf);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    @Test
    void fontChangeKeepsCaretRectangleSelectionAndHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = new byte[400];
            for (int i = 0; i < data.length; i++)
                data[i] = (byte) i;
            try {
                try (EditSession session = new EditSession(ByteSource.of(data), new Clipboard("d"))) {
                    HexGrid grid = new HexGrid(session, 16, () -> {
                    });
                    grid.setFonts(new FakeFonts());
                    JScrollPane scroll = new JScrollPane(grid);
                    scroll.setSize(400, 200);
                    scroll.doLayout();
                    session.edit(new long[] { 3 }, new byte[] { 0x55 });
                    grid.reveal(100);
                    grid.changeSelection(5, 2, false, false);
                    grid.changeSelection(6, 9, false, true);
                    long caret = grid.selectedIndex();
                    long firstRow = grid.firstLogicalRow();
                    scroll.getViewport().setViewPosition(new Point(120, 80));

                    grid.applyDisplay(font("Fake Mono", 30f));

                    assertEquals(caret, grid.selectedIndex());
                    assertEquals(firstRow, grid.firstLogicalRow());
                    assertEquals(16, grid.getColumnCount());
                    assertEquals(0x55, session.get(3));
                    assertTrue(session.dirty());
                    assertEquals(2, grid.getSelectedRows().length);
                    session.undo();
                    assertEquals((byte) 3, session.get(3));
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void settingsPanelKeepsMissingFamilyAndResetReturnsDefault() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FakeFonts fake = new FakeFonts();
            GridSettingsPanel plain = new GridSettingsPanel(GridDisplay.SYSTEM, fake);
            assertFalse(plain.value().customFont());

            GridDisplay stored = new GridDisplay(GridDisplay.HeightMode.MANUAL, 40, "Gone", 15f);
            GridSettingsPanel panel = new GridSettingsPanel(stored, fake);
            GridDisplay kept = panel.value();
            assertEquals("Gone", kept.fontFamily, "missing family is preserved, not silently dropped");
            assertEquals(15f, kept.fontSize, 0.01);
            assertEquals(GridDisplay.HeightMode.MANUAL, kept.heightMode);
            assertEquals(40, kept.heightPx);

            panel.fontDefault.doClick();
            GridDisplay reset = panel.value();
            assertFalse(reset.customFont(), "choosing system default clears the font request");
            assertEquals(GridDisplay.HeightMode.MANUAL, reset.heightMode);

            GridSettingsPanel ok = new GridSettingsPanel(font("Fake Serif", 22f), fake);
            GridDisplay chosen = ok.value();
            assertEquals("Fake Serif", chosen.fontFamily);
            assertEquals(22f, chosen.fontSize, 0.01);
        });
    }

    @Test
    void missingGlyphsFallBackPerCodePoint() {
        Font picky = new Font(Font.SANS_SERIF, Font.PLAIN, 12) {
            @Override
            public boolean canDisplay(int codePoint) {
                return codePoint < 128;
            }
        };
        Font fallback = new Font(Font.SANS_SERIF, Font.PLAIN, 24);
        BufferedImage image = new BufferedImage(300, 60, BufferedImage.TYPE_INT_ARGB);
        Graphics g = image.createGraphics();
        try {
            FontMetrics pm = g.getFontMetrics(picky);
            FontMetrics fm = g.getFontMetrics(fallback);
            String text = "Aあ4";
            int expected = pm.charWidth('A') + fm.charWidth('あ') + pm.charWidth('4');
            assertEquals(expected, GlyphText.width(g, text, picky, fallback),
                    "missing code points are measured with the fallback font");
            assertEquals(expected, GlyphText.draw(g, text, 0, 30, picky, fallback));
        } finally {
            g.dispose();
        }
    }

    private static final class FakeFonts implements GridFonts {
        private final Map<String, Font> fonts = new HashMap<>();

        FakeFonts() {
            fonts.put("Fake Serif", new Font(Font.SERIF, Font.PLAIN, 12));
            fonts.put("Fake Mono", new Font(Font.MONOSPACED, Font.PLAIN, 12));
        }

        public List<String> families() { return List.of("Fake Mono", "Fake Serif"); }

        public boolean available(String family) { return fonts.containsKey(family); }

        public Font font(String family, float points) {
            return fonts.get(family).deriveFont(points);
        }
    }

    private static final class MemoryStore implements GridDisplayStore {
        String value;

        public String read() { return value; }

        public void write(String next) { value = next; }
    }

    private static final class MemoryThemeStore implements ThemeStore {
        public String read() { return "light"; }

        public void write(String value) {
        }
    }

    private static final class FontDialogs implements ReviewDialogs {
        public Path chooseOpen() { return null; }

        public Path chooseSave(Path path) { return null; }

        public boolean confirmOverwrite(Path path) { return false; }

        public CloseChoice confirmClose(String name) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) {}

        public void notice(String title, String message, boolean warning) {}
    }
}
