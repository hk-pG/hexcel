package jp.hexcel.ui;

import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.plaf.metal.MetalLookAndFeel;
import java.awt.Color;
import java.awt.Point;
import java.awt.datatransfer.Clipboard;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ThemeTest {
    @Test
    void contrastAndEveryBackgroundPriorityInBothPalettes() {
        for (GridPalette p : List.of(GridPalette.LIGHT, GridPalette.DARK)) {
            Color[] backgrounds = { p.INPUT_BG(), p.SELECT_BG(), p.EMPTY_BG(), p.CURRENT_HIT_BG(),
                    p.HIT_BG(), p.CHANGED_BG(), p.FF_BG(), p.BACKGROUND() };
            for (Color bg : backgrounds) {
                if (p == GridPalette.DARK) {
                    assertTrue(contrast(p.INK(), bg) >= 4.5, "text on " + bg);
                    assertTrue(contrast(p.ZERO_INK(), bg) >= 4.5, "00 on " + bg);
                }
                assertTrue(contrast(p.INPUT_FRAME(), bg) >= 3, "frame on " + bg);
            }
            assertTrue(contrast(p.HEADER_INK(), p.HEADER_BG()) >= 4.5);
            for (int mask = 0; mask < 128; mask++) {
                boolean[] flags = new boolean[7];
                Color expected = p.BACKGROUND();
                for (int i = 6; i >= 0; i--) {
                    flags[i] = (mask & (1 << i)) != 0;
                    if (flags[i]) expected = backgrounds[i];
                }
                assertEquals(expected, p.background(p.BACKGROUND(), flags[0], flags[1], flags[2],
                        flags[3], flags[4], flags[5], flags[6]));
            }
        }
    }

    @Test
    void actualGridPaintingAndHeaderUseBothPalettes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (GridPalette p : List.of(GridPalette.LIGHT, GridPalette.DARK)) {
                try (EditSession session = new EditSession(ByteSource.of(new byte[] { 0, -1, 1 }),
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    grid.applyPalette(p);
                    grid.setSize(grid.getPreferredSize());
                    grid.clearSelection();
                    assertEquals(p.BACKGROUND(), cellColor(grid, 0));
                    assertEquals(p.FF_BG(), cellColor(grid, 1));
                    assertEquals(p.EMPTY_BG(), cellColor(grid, 3));
                    session.overwrite(1, (byte) 2);
                    assertEquals(p.CHANGED_BG(), cellColor(grid, 1));
                    grid.setSearch("02", true);
                    grid.findNext();
                    drainEvents();
                    grid.clearSelection();
                    assertEquals(p.CURRENT_HIT_BG(), cellColor(grid, 1));
                    grid.changeSelection(0, 1, false, false);
                    assertEquals(p.SELECT_BG(), cellColor(grid, 1));
                    var key = KeyStroke.getKeyStroke('4');
                    grid.getActionMap().get(grid.getInputMap().get(key)).actionPerformed(
                            new java.awt.event.ActionEvent(grid, 0, "hex"));
                    assertEquals(p.INPUT_BG(), cellColor(grid, 1));
                    grid.input().cancelInput();
                    grid.clearSelection();
                    grid.setSearch("", true);
                    session.undo();
                    assertEquals(p.FF_BG(), cellColor(grid, 1));
                    var image = new java.awt.image.BufferedImage(grid.getWidth(), grid.getHeight(),
                            java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    grid.paint(graphics);
                    graphics.dispose();
                    var rect = grid.getCellRect(0, 0, true);
                    assertEquals(p.GRID().getRGB(), image.getRGB(rect.width - 1, rect.height - 1));
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    @Test
    void inputFrameStaysInTheReceivingHalfInBothThemes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (GridPalette palette : List.of(GridPalette.LIGHT, GridPalette.DARK)) {
                try (EditSession session = new EditSession(ByteSource.of(new byte[] { 65, 66 }),
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 2, () -> {
                    });
                    grid.applyPalette(palette);
                    grid.setSize(grid.getPreferredSize());
                    grid.doLayout();
                    grid.navigation().reveal(0);
                    grid.simulateFocus(true);
                    var image = new java.awt.image.BufferedImage(grid.getWidth(), grid.getHeight(),
                            java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var g = image.createGraphics();
                    grid.paint(g);
                    g.dispose();
                    var cell = grid.getCellRect(0, 0, false);
                    int top = 0, bottom = 0;
                    for (int y = 0; y < cell.height; y++) {
                        for (int x = 0; x < cell.width; x++) {
                            if (image.getRGB(cell.x + x, cell.y + y) == palette.INPUT_FRAME().getRGB()) {
                                if (y < cell.height / 2)
                                    top++;
                                else
                                    bottom++;
                            }
                        }
                    }
                    assertEquals(0, top);
                    assertTrue(bottom > 0);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    private static void drainEvents() {
        var loop = java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
        SwingUtilities.invokeLater(loop::exit);
        assertTrue(loop.enter());
    }

    private static Color cellColor(HexGrid grid, int column) {
        var renderer = grid.prepareRenderer(grid.getCellRenderer(0, column), 0, column);
        if (grid.palette() == GridPalette.DARK) assertEquals(grid.palette().INK(), renderer.getForeground());
        return renderer.getBackground();
    }

    @Test
    void lightRetainsHistoricalColorsAndSystemDefaultsAfterRoundTrip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var laf = UIManager.getLookAndFeel();
            var metal = MetalLookAndFeel.getCurrentTheme();
            try {
                AppTheme.LIGHT.install();
                JTable reference = new JTable();
                try (EditSession session = new EditSession(ByteSource.of(new byte[] { 0, -1, 1 }),
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    grid.clearSelection();
                    Color plain = grid.getBackground();
                    Color foreground = grid.getForeground();
                    AppTheme.DARK.install();
                    SwingUtilities.updateComponentTreeUI(grid);
                    grid.applyPalette(GridPalette.DARK);
                    AppTheme.LIGHT.install();
                    SwingUtilities.updateComponentTreeUI(grid);
                    grid.applyPalette(GridPalette.LIGHT);
                    assertEquals(reference.getBackground(), grid.getBackground());
                    assertEquals(reference.getForeground(), grid.getForeground());
                    assertEquals(reference.getTableHeader().getBackground(), grid.getTableHeader().getBackground());
                    assertEquals(reference.getTableHeader().getForeground(), grid.getTableHeader().getForeground());
                    assertEquals(plain, cellColor(grid, 0));
                    assertEquals(foreground, grid.prepareRenderer(grid.getCellRenderer(0, 0), 0, 0).getForeground());
                    assertEquals(new Color(112, 118, 125), grid.palette().ZERO_INK());
                    assertEquals(new Color(246, 218, 231), cellColor(grid, 1));
                    assertEquals(new Color(230, 232, 235), cellColor(grid, 3));
                    assertEquals(new Color(139, 144, 150), grid.getGridColor());
                    var header = grid.getTableHeader().getDefaultRenderer().getTableCellRendererComponent(
                            grid, "1", false, false, -1, 0);
                    assertEquals(plain, header.getBackground());
                    assertEquals(foreground, header.getForeground());
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            } finally {
                try {
                    MetalLookAndFeel.setCurrentTheme(metal);
                    UIManager.setLookAndFeel(laf);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    @Test
    void settingsDefaultInvalidUnavailableAndRoundTrip() throws Exception {
        MemoryStore store = new MemoryStore();
        assertEquals(AppTheme.LIGHT, ThemeStore.load(store));
        store.value = "unknown";
        assertEquals(AppTheme.LIGHT, ThemeStore.load(store));
        store.failRead = true;
        assertEquals(AppTheme.LIGHT, ThemeStore.load(store));
        store.failRead = false;
        store.write("dark");
        assertEquals(AppTheme.DARK, ThemeStore.load(store));
        store.write("light");
        assertEquals(AppTheme.LIGHT, ThemeStore.load(store));
    }

    @Test
    void switchingKeepsTabsSessionsSelectionScrollSearchAndHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var laf = UIManager.getLookAndFeel();
            var metal = MetalLookAndFeel.getCurrentTheme();
            Dialogs dialogs = new Dialogs();
            MainWindowFixture app = new MainWindowFixture(new JPanel(), dialogs, new Clipboard("theme-test"));
            MemoryStore store = new MemoryStore();
            app.configureTheme(store, AppTheme::install);
            try {
                // The menu is usable without an open document.
                app.menuItem("ダーク").doClick();
                assertEquals(AppTheme.DARK, app.theme());
                app.openSource(ByteSource.of(new byte[8000]), null, "one");
                app.openSource(ByteSource.of(new byte[8000]), null, "two");
                HexGrid first = app.gridAt(0);
                EditSession session = app.sessionAt(0);
                session.edit(new long[] { 0 }, new byte[] { 42 });
                first.columnNames().updateHeader(0, "列名");
                first.setSearch("2A", true);
                first.findNext();
                drainEvents();
                long hit = first.search().getCurrentHit();
                first.changeSelection(3, 2, false, false);
                first.changeSelection(4, 4, false, true);
                app.scrollAt(0).setSize(300, 160);
                app.scrollAt(0).doLayout();
                app.scrollAt(0).getViewport().setViewPosition(new Point(70, 80));
                var scroll = app.scrollAt(0);
                scroll.getViewport().doLayout();
                scroll.getViewport().setViewPosition(new Point(70, 80));
                Point position = scroll.getViewport().getViewPosition();
                int firstRow = first.rowAtPoint(position);
                int firstColumn = first.columnAtPoint(position);
                var cell = first.getCellRect(firstRow, firstColumn, true);
                int selectedRow = first.getSelectedRow();
                int selectedColumn = first.getSelectedColumn();
                app.menuItem("ライト").doClick();
                assertEquals(UIManager.getSystemLookAndFeelClassName(),
                        UIManager.getLookAndFeel().getClass().getName());
                app.menuItem("ダーク").doClick();
                assertSame(first, app.gridAt(0));
                assertSame(session, app.sessionAt(0));
                assertEquals(1, app.selectedIndex());
                assertEquals(selectedRow, first.getSelectedRow());
                assertEquals(selectedColumn, first.getSelectedColumn());
                app.select(0);
                drainEvents();
                Point restored = scroll.getViewport().getViewPosition();
                assertEquals(firstRow, first.rowAtPoint(restored));
                assertEquals(firstColumn, first.columnAtPoint(restored));
                var resized = first.getCellRect(firstRow, firstColumn, true);
                assertEquals(Math.min(position.x - cell.x, resized.width - 1), restored.x - resized.x);
                assertEquals(Math.min(position.y - cell.y, resized.height - 1), restored.y - resized.y);
                assertEquals("列名", first.columnNames().get(0));
                assertEquals("2A", first.search().getQuery());
                assertEquals(hit, first.search().getCurrentHit());
                assertTrue(session.dirty());
                assertEquals(42, session.get(0));
                for (int i = 0; i < 2; i++) {
                    HexGrid grid = app.gridAt(i);
                    assertSame(GridPalette.DARK, grid.palette());
                    assertEquals(GridPalette.DARK.HEADER_BG(), grid.getTableHeader().getBackground());
                    var renderer = grid.getTableHeader().getDefaultRenderer().getTableCellRendererComponent(
                            grid, "1", false, false, -1, 0);
                    assertEquals(GridPalette.DARK.HEADER_BG(), renderer.getBackground());
                    assertEquals(GridPalette.DARK.BACKGROUND(), app.scrollAt(i).getViewport().getBackground());
                }
                app.select(0);
                first.edits().history(false);
                assertEquals(0, session.get(0));
                first.edits().history(true);
                assertEquals(42, session.get(0));
                app.openSource(ByteSource.of(new byte[8]), null, "three");
                assertSame(GridPalette.DARK, app.grid().palette());
                app.switchTheme(AppTheme.LIGHT);
                assertSame(GridPalette.LIGHT, first.palette());
                for (int i = 0; i < app.tabCount(); i++) {
                    assertEquals(UIManager.getColor("Viewport.background"),
                            app.scrollAt(i).getViewport().getBackground());
                    assertEquals(UIManager.getColor("Viewport.background"),
                            app.scrollAt(i).getRowHeader().getBackground());
                    assertNull(app.scrollAt(i).getCorner(JScrollPane.UPPER_LEFT_CORNER));
                }
                assertTrue(((JRadioButtonMenuItem) app.menuItem("ライト")).isSelected());
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            } finally {
                app.closeAll();
                try {
                    MetalLookAndFeel.setCurrentTheme(metal);
                    UIManager.setLookAndFeel(laf);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    @Test
    void activeAndHiddenTabsRestoreLogicalPositionsWhenThemeMetricsReallyChange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var oldFont = UIManager.put("Table.font", new java.awt.Font("Dialog", java.awt.Font.PLAIN, 12));
            var oldHeader = UIManager.put("TableHeader.font", new java.awt.Font("Dialog", java.awt.Font.PLAIN, 12));
            var app = new MainWindowFixture(new JPanel(), new Dialogs(), new Clipboard("theme-position"));
            app.configureTheme(null, theme -> {
                int size = theme == AppTheme.DARK ? 44 : 12;
                UIManager.put("Table.font", new java.awt.Font("Dialog", java.awt.Font.PLAIN, size));
                UIManager.put("TableHeader.font", new java.awt.Font("Dialog", java.awt.Font.PLAIN, size + 6));
            });
            try {
                app.openSource(ByteSource.of(new byte[24_000]), null, "one");
                app.openSource(ByteSource.of(new byte[24_000]), null, "two");
                for (int i = 0; i < 2; i++) {
                    HexGrid grid = app.gridAt(i);
                    grid.geometry().rewrap(60 + i * 20);
                    var pane = app.scrollAt(i);
                    pane.setSize(330, 210);
                    pane.doLayout();
                    pane.getViewport().doLayout();
                    var top = grid.getCellRect(5 + i, 8 + i, true);
                    pane.getViewport().setViewPosition(new Point(top.x + 3, top.y + 4));
                }
                int oldHeight = app.gridAt(0).getRowHeight();
                app.switchTheme(AppTheme.DARK);
                assertTrue(app.gridAt(0).getRowHeight() > oldHeight);
                for (int i : new int[] { 1, 0 }) {
                    app.select(i);
                    drainEvents();
                    var grid = app.gridAt(i);
                    var position = app.scrollAt(i).getViewport().getViewPosition();
                    assertEquals(5 + i, grid.rowAtPoint(position));
                    assertEquals(8 + i, grid.columnAtPoint(position));
                    var cell = grid.getCellRect(5 + i, 8 + i, true);
                    assertEquals(new Point(cell.x + 3, cell.y + 4), position);
                }
            } finally {
                app.closeAll();
                UIManager.put("Table.font", oldFont);
                UIManager.put("TableHeader.font", oldHeader);
            }
        });
    }

    @Test
    void startupReadsBothStoresOffEdtAndDeliversTheSettingsOnEdt() throws Exception {
        var settings = new java.util.concurrent.CompletableFuture<List<Object>>();
        var themes = new MemoryStore() {
            @Override
            public String read() {
                assertFalse(SwingUtilities.isEventDispatchThread());
                return "dark";
            }
        };
        var displays = new GridDisplayStore() {
            public String read() {
                assertFalse(SwingUtilities.isEventDispatchThread());
                return "height=manual:48;font=Dialog@Infinity";
            }

            public void write(String value) { throw new AssertionError(); }
        };
        SwingUtilities.invokeAndWait(() -> WindowSettings.load(themes, displays, (theme, display) -> {
            assertTrue(SwingUtilities.isEventDispatchThread());
            settings.complete(List.of(theme, display));
        }));
        assertEquals(List.of(AppTheme.DARK, new GridDisplay(GridDisplay.HeightMode.MANUAL, 48, null, 0)),
                settings.get(10, TimeUnit.SECONDS));
    }

    @Test
    void failedApplicationRollsBackAndFailedSaveKeepsRunningTheme() throws Exception {
        Dialogs dialogs = new Dialogs();
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = new MainWindowFixture(new JPanel(), dialogs, new Clipboard("failure"));
            MemoryStore store = new MemoryStore();
            List<AppTheme> installed = new ArrayList<>();
            app.configureTheme(store, theme -> {
                installed.add(theme);
                if (theme == AppTheme.DARK) throw new Exception("install failed");
            });
            app.menuItem("ダーク").doClick();
            assertEquals(List.of(AppTheme.DARK, AppTheme.LIGHT), installed);
            assertEquals(AppTheme.LIGHT, app.theme());
            assertTrue(((JRadioButtonMenuItem) app.menuItem("ライト")).isSelected());
            assertNull(store.value);
            assertEquals(1, dialogs.errors);
            app.configureTheme(store, theme -> {
            });
            store.failWrite = true;
            app.switchTheme(AppTheme.DARK);
            assertEquals(AppTheme.DARK, app.theme());
            assertNull(store.value);
        });
        assertTrue(dialogs.notice.await(10, TimeUnit.SECONDS));
        assertEquals(1, dialogs.notices);
    }

    private static double contrast(Color a, Color b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }

    private static double luminance(Color c) {
        return .2126 * channel(c.getRed()) + .7152 * channel(c.getGreen()) + .0722 * channel(c.getBlue());
    }

    private static double channel(int value) {
        double v = value / 255.0;
        return v <= .04045 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4);
    }

    private static class MemoryStore implements ThemeStore {
        String value;
        boolean failRead, failWrite;

        public String read() throws Exception {
            if (failRead) throw new Exception("unavailable");
            return value;
        }

        public void write(String next) throws Exception {
            if (failWrite) throw new Exception("read only");
            value = next;
        }
    }

    private static class Dialogs implements AppDialogs {
        int errors, notices;
        final CountDownLatch notice = new CountDownLatch(1);

        public Path chooseOpen() { return null; }

        public Path chooseSave(Path path) { return null; }

        public boolean confirmOverwrite(Path path) { return false; }

        public CloseChoice confirmClose(String name) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) { errors++; }

        public void notice(String title, String message, boolean warning) {
            assertTrue(SwingUtilities.isEventDispatchThread());
            notices++;
            notice.countDown();
        }
    }
}
