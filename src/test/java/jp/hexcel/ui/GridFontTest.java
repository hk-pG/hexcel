package jp.hexcel.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Dimension;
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
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JSpinner;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.ui.AppDialogs.CloseChoice;
import jp.hexcel.testing.MemoryClipboard;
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
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 8, () -> {
                    });
                    FakeFonts fake = new FakeFonts();
                    grid.geometry().setFonts(fake);
                    int autoBefore = grid.geometry().getMetrics().bandHeight();
                    Font defaultFont = UIManager.getFont("Table.font");

                    grid.geometry().applyDisplay(font("Fake Serif", 20f));
                    assertEquals("Serif", grid.getFont().getFamily());
                    assertEquals(20f, grid.getFont().getSize2D(), 0.01);
                    assertTrue(grid.geometry().getMetrics().bandHeight() > autoBefore,
                            "auto band height grows with the larger font");
                    assertEquals(2 * grid.geometry().getMetrics().bandHeight() + grid.getRowMargin(),
                            grid.getRowHeight());

                    // Manual height keeps the specified value but still clamps to the new minimum.
                    grid.geometry().applyDisplay(new GridDisplay(GridDisplay.HeightMode.MANUAL, 10, "Fake Serif", 20f));
                    assertEquals(grid.geometry().getMetrics().minBandHeight(),
                            grid.geometry().getMetrics().bandHeight());
                    grid.geometry()
                            .applyDisplay(new GridDisplay(GridDisplay.HeightMode.MANUAL, 100, "Fake Serif", 20f));
                    assertEquals(100, grid.geometry().getMetrics().bandHeight());

                    // Back to system default restores the theme table font.
                    grid.geometry().applyDisplay(GridDisplay.SYSTEM);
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
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    grid.geometry().setFonts(new FakeFonts());
                    Font defaultFont = UIManager.getFont("Table.font");

                    grid.geometry().applyDisplay(font("Removed Family", 18f));
                    assertEquals(defaultFont, grid.getFont(), "uninstalled family uses system default");
                    assertTrue(grid.geometry().getDisplay().customFont());
                    assertEquals("Removed Family", grid.geometry().getDisplay().fontFamily,
                            "the requested value stays visible to the settings dialog");
                    assertEquals(18f, grid.geometry().getDisplay().fontSize, 0.01);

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
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    grid.geometry().setFonts(new FakeFonts());
                    grid.geometry().applyDisplay(loaded);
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
            MainWindowFixture app = new MainWindowFixture(new JPanel(), dialogs, new Clipboard("font"),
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
                try (EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 16, () -> {
                    });
                    grid.geometry().setFonts(new FakeFonts());
                    JScrollPane scroll = new JScrollPane(grid);
                    scroll.setSize(400, 200);
                    scroll.doLayout();
                    session.edit(new long[] { 3 }, new byte[] { 0x55 });
                    grid.navigation().reveal(100);
                    grid.changeSelection(5, 2, false, false);
                    grid.changeSelection(6, 9, false, true);
                    long caret = grid.navigation().getSelectedIndex();
                    long firstRow = grid.geometry().getWindow().first();
                    scroll.getViewport().setViewPosition(new Point(120, 80));

                    grid.geometry().applyDisplay(font("Fake Mono", 30f));

                    assertEquals(caret, grid.navigation().getSelectedIndex());
                    assertEquals(firstRow, grid.geometry().getWindow().first());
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
    void sampleGrowsWithCurrentMetricsAndRestoresEditableFontChoice() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var fonts = new FakeFonts();
            GridSettingsPanel defaults = new GridSettingsPanel(GridDisplay.SYSTEM, fonts);
            JComboBox<?> choices = child(defaults, JComboBox.class);
            assertFalse(choices.isEnabled());
            for (int i = 0; i < choices.getItemCount(); i++)
                assertFalse(choices.getItemAt(i).toString().startsWith("."));

            var stored = new GridDisplay(GridDisplay.HeightMode.MANUAL, 48, ".System", 10.5f);
            GridSettingsPanel panel = new GridSettingsPanel(stored, fonts);
            assertEquals(stored, panel.value());
            JComboBox<?> family = child(panel, JComboBox.class);
            assertTrue(family.isEnabled());
            @SuppressWarnings("unchecked")
            var renderer = ((JComboBox<String>) family).getRenderer();
            var label = (JLabel) renderer.getListCellRendererComponent(new javax.swing.JList<String>(),
                    ".System", -1, false, false);
            assertFalse(label.getText().contains(".System"));
            var spinners = java.util.Arrays.stream(panel.getComponents())
                    .filter(JPanel.class::isInstance).map(JPanel.class::cast)
                    .flatMap(row -> java.util.Arrays.stream(row.getComponents()))
                    .filter(JSpinner.class::isInstance).map(JSpinner.class::cast).toList();
            JSpinner height = spinners.getFirst();
            JSpinner points = spinners.getLast();
            assertTrue(points.isEnabled());
            assertEquals(10.5, ((Number) points.getValue()).doubleValue());
            JPanel sample = (JPanel) panel.getComponents()[panel.getComponentCount() - 2];
            assertEquals(97, sample.getPreferredSize().height);
            points.setValue(96d);
            assertTrue(sample.getPreferredSize().height > 97);
            height.setValue(512);
            assertEquals(1025, sample.getPreferredSize().height);
            JScrollPane scroll = panel.scrollPane(new Dimension(640, 500));
            scroll.setSize(scroll.getPreferredSize());
            scroll.doLayout();
            scroll.getViewport().doLayout();
            panel.doLayout();
            assertTrue(scroll.getVerticalScrollBar().isVisible());
            assertTrue(scroll.getHorizontalScrollBar().isVisible());
            assertEquals(500, scroll.getHeight());
            scroll.getVerticalScrollBar().setValue(scroll.getVerticalScrollBar().getMaximum());
            assertTrue(scroll.getViewport().getViewRect().contains(1, sample.getY() + sample.getHeight() - 1));

            sample.setSize(sample.getPreferredSize());
            var image = new BufferedImage(sample.getWidth(), sample.getHeight(), BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            sample.paint(graphics);
            graphics.dispose();
            for (int band : new int[] { 0, 512 }) {
                boolean ink = false;
                int background = sample.getBackground().getRGB();
                for (int y = band + 5; y < band + 507 && !ink; y++) {
                    for (int x = 5; x < 507 && !ink; x++)
                        ink = image.getRGB(x, y) != background;
                }
                assertTrue(ink, "both sample bands paint their text");
            }
        });
    }

    private static <T extends java.awt.Component> T child(java.awt.Container parent, Class<T> type) {
        for (var component : parent.getComponents()) {
            if (type.isInstance(component)) return type.cast(component);
            if (component instanceof java.awt.Container container) {
                T match = child(container, type);
                if (match != null) return match;
            }
        }
        return null;
    }

    @Test
    void tallerWiderFallbackSetsTheBandAndSharesTheImePaintOrigin() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Font primary = new Font(Font.MONOSPACED, Font.PLAIN, 10) {
                @Override
                public boolean canDisplay(int codePoint) { return codePoint < 128; }
            };
            Font fallback = new Font(Font.DIALOG, Font.PLAIN, 42);
            GridFonts fonts = new GridFonts() {
                public List<String> families() { return List.of("Test"); }

                public boolean available(String family) { return true; }

                public Font font(String family, float points) { return primary; }

                public Font fallback(Font font) { return fallback; }
            };
            try (EditSession session = new EditSession(ByteSource.of(new byte[] { 65, 0 }), new MemoryClipboard())) {
                HexGrid grid = new HexGrid(session, 2, () -> {
                });
                grid.geometry().setFonts(fonts);
                grid.geometry().applyDisplay(font("Test", 10));
                grid.setSize(grid.getPreferredSize());
                grid.doLayout();
                grid.navigation().reveal(0);
                var metrics = grid.geometry().getMetrics();
                var fallbackMetrics = grid.getFontMetrics(fallback);
                assertTrue(metrics.bandHeight() >= fallbackMetrics.getMaxAscent() + fallbackMetrics.getMaxDescent()
                        + 2 * GridMetrics.PREVIEW_PADDING);
                assertTrue(metrics.columnWidth() >= fallbackMetrics.charWidth('あ') + 2 * GridMetrics.PREVIEW_PADDING);

                String text = "あ";
                var event = new java.awt.event.InputMethodEvent(grid,
                        java.awt.event.InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                        new java.text.AttributedString(text).getIterator(), 0, null, null);
                grid.processInputMethodEvent(event);
                var cell = grid.getCellRect(0, 0, false);
                int advance = fallbackMetrics.charWidth('あ');
                int origin = cell.x + Math.max(GridMetrics.PREVIEW_PADDING, (cell.width - advance) / 2);
                var before = grid.getInputMethodRequests().getTextLocation(java.awt.font.TextHitInfo.leading(0));
                var after = ((GridInput.CharacterInput) grid.getInputMethodRequests()).characterCaret();
                assertEquals(origin, before.x);
                assertEquals(origin + advance, after.x);
                assertEquals(cell.y, after.y);
                assertEquals(cell.height / 2, after.height);

                var image = new BufferedImage(grid.getWidth(), grid.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                grid.paint(graphics);
                graphics.dispose();
                assertTrue(hasInk(image, cell, 0, after.height));
                assertTrue(hasInk(image, cell, after.height, cell.height));
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
    }

    private static boolean hasInk(BufferedImage image, java.awt.Rectangle cell, int top, int bottom) {
        int background = image.getRGB(cell.x, cell.y + top);
        for (int y = top; y < bottom; y++) {
            for (int x = 0; x < cell.width; x++) {
                if (image.getRGB(cell.x + x, cell.y + y) != background) return true;
            }
        }
        return false;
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
            assertEquals(expected, new GlyphText(picky, fallback, pm, fm).width(text),
                    "missing code points are measured with the fallback font");
        } finally {
            g.dispose();
        }
    }

    private static final class FakeFonts implements GridFonts {
        private final Map<String, Font> fonts = new HashMap<>();

        FakeFonts() {
            fonts.put("Fake Serif", new Font(Font.SERIF, Font.PLAIN, 12));
            fonts.put("Fake Mono", new Font(Font.MONOSPACED, Font.PLAIN, 12));
            fonts.put(".System", new Font(Font.DIALOG, Font.PLAIN, 12));
        }

        public List<String> families() { return List.of(".System", "Fake Mono", "Fake Serif"); }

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

    private static final class FontDialogs implements AppDialogs {
        public Path chooseOpen() { return null; }

        public Path chooseSave(Path path) { return null; }

        public boolean confirmOverwrite(Path path) { return false; }

        public CloseChoice confirmClose(String name) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) {}

        public void notice(String title, String message, boolean warning) {}
    }
}
