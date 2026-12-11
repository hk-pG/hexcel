package jp.hexcel.ui;

import java.awt.AWTKeyStroke;
import java.awt.Color;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.datatransfer.Clipboard;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.RecordText;
import jp.hexcel.testing.TestFileLinks;
import jp.hexcel.ui.AppDialogs.CloseChoice;
import jp.hexcel.ui.grid.GridPalette;
import jp.hexcel.ui.grid.GridTestAccess;
import jp.hexcel.ui.grid.HexGrid;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class HexcelAppTest {
    @TempDir
    Path dir;

    @Test
    void startWithoutArgumentsKeepsAnEmptyWorkspace() throws Exception {
        Path file = dir.resolve("opened.bin");
        Files.write(file, new byte[] { 0x41 });
        ScriptDialogs dialogs = new ScriptDialogs();
        dialogs.open = file;
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            try {
                app.start(new String[0]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            assertEquals(0, app.tabCount());
            assertEquals("Hexcel", app.titleText());
            assertNull(app.session());
            assertTrue(app.menuItem("開く…").isEnabled());
            assertTrue(app.menuItem("テーマ").isEnabled());
            for (String label : List.of("上書き保存", "別名保存…", "閉じる", "元に戻す", "やり直す",
                    "コピー", "貼り付け", "検索欄へ移動", "行を挿入", "レコードを削除",
                    "レイアウトを保存", "保存済みレイアウト")) {
                assertFalse(app.menuItem(label).isEnabled(), label);
            }
            try {
                app.menuItem("開く…").doClick();
                assertEquals(1, app.tabCount());
                assertArrayEquals(new byte[] { 0x41 }, bytesOf(app.session()));
            } finally {
                app.closeAll();
            }
        });
    }

    @Test
    void startWithAPathOpensTheFile() throws Exception {
        Path file = dir.resolve("startup.bin");
        Files.write(file, new byte[] { 0x41, 0x42 });
        ScriptDialogs dialogs = new ScriptDialogs();
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            try {
                app.start(new String[] { file.toString() });
                assertEquals(1, app.tabCount());
                assertEquals(file.toAbsolutePath().normalize(), app.session().file());
                assertArrayEquals(new byte[] { 0x41, 0x42 }, bytesOf(app.session()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                app.closeAll();
            }
        });
    }

    @Test
    void ctrlTabFollowsDisplayOrderAndKeepsASingleTabDigit() throws Exception {
        Path[] files = new Path[4];
        for (int i = 0; i < files.length; i++) {
            files[i] = dir.resolve((char) ('a' + i) + ".bin");
            Files.write(files[i], new byte[] { 1, 2, 3, 4 });
        }
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                for (Path file : files)
                    app.openPath(file);
                assertEquals(4, app.tabCount());
                app.select(0);
                app.select(3);
                app.select(1);
                fire(app, "next-tab");
                assertEquals(2, app.selectedIndex());
                assertTrue(app.tabTitle(2).contains("c.bin"));
                app.select(3);
                fire(app, "next-tab");
                assertEquals(0, app.selectedIndex());
                fire(app, "previous-tab");
                assertEquals(3, app.selectedIndex());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        closeQuietly(holder[0], dialogs);

        ScriptDialogs aloneDialogs = new ScriptDialogs();
        MainWindowFixture[] alone = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(aloneDialogs);
            alone[0] = app;
            try {
                app.openPath(files[0]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            HexGrid grid = app.grid();
            GridTestAccess.reveal(grid, 0);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 0));
            fire(app, "next-tab");
            fire(app, "previous-tab");
            assertEquals("4_", grid.getValueAt(0, 0));
            assertFalse(app.session().dirty());
        });
        closeQuietly(alone[0], aloneDialogs);
    }

    @Test
    void ctrlTabOnTheFocusedGridFollowsDisplayOrder() throws Exception {
        Path[] files = new Path[4];
        for (int i = 0; i < files.length; i++) {
            files[i] = dir.resolve("grid-" + (char) ('a' + i) + ".bin");
            Files.write(files[i], new byte[] { 1, 2, 3, 4 });
        }
        ScriptDialogs dialogs = new ScriptDialogs();
        JPanel host = new JPanel();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = new MainWindowFixture(host, dialogs, new Clipboard("tabs"),
                    jp.hexcel.core.layout.LayoutStore.inMemory());
            holder[0] = app;
            try {
                for (Path file : files)
                    app.openPath(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            host.addNotify();
            app.select(0);
            app.select(3);
            app.select(1);
            HexGrid grid = app.grid();
            assertFalse(grid.getFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS)
                    .contains(AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK)));
            assertFalse(grid.getFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS)
                    .contains(AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB,
                            InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK)));
            GridTestAccess.reveal(grid, 0);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 0));
            dispatchCtrlTab(grid, false);
            assertEquals(2, app.selectedIndex());
            assertNotEquals("4_", grid.getValueAt(0, 0));
            assertFalse(app.sessionAt(1).dirty());
            app.select(3);
            dispatchCtrlTab(app.grid(), false);
            assertEquals(0, app.selectedIndex());
            dispatchCtrlTab(app.grid(), true);
            assertEquals(3, app.selectedIndex());
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void switchingTabsRestoresPlaceSearchAndDropsTheNibble() throws Exception {
        byte[] data = new byte[800];
        data[20] = 0x11;
        data[21] = 0x11;
        Path a = dir.resolve("a.bin");
        Path b = dir.resolve("b.bin");
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        HexGrid[] grids = new HexGrid[2];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            app.openSource(ByteSource.of(data), a, "a.bin");
            app.openSource(ByteSource.of(new byte[32]), b, "b.bin");
            grids[1] = app.grid();
            app.select(0);
            app.applyWidthText("16");
            app.applyCharset("UTF-8");
            grids[0] = app.grid();
            app.applySearch("11", true);
            app.grid().findNext();
        });
        finishSearch(grids[0]);

        int[] row = new int[1];
        int[] col = new int[1];
        int[] leadRow = new int[1];
        int[] leadCol = new int[1];
        int[] horizontal = new int[1];
        Point[] view = new Point[1];
        long[] origin = new long[1];
        long[] selected = new long[1];
        long[] hit = new long[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = holder[0];
            HexGrid grid = grids[0];
            assertEquals(20, GridTestAccess.currentSearchHit(grid));
            var pane = app.scrollAt(0);
            pane.setSize(100, grid.getRowHeight() * 2 + 24);
            pane.doLayout();
            GridTestAccess.reveal(grid, 16L * 4 + 2);
            row[0] = grid.getSelectedRow();
            col[0] = grid.getSelectedColumn();
            int otherRow = Math.min(row[0] + 1, grid.getRowCount() - 1);
            int otherCol = Math.min(col[0] + 2, 15);
            grid.changeSelection(row[0], col[0], false, false);
            grid.changeSelection(otherRow, otherCol, false, true);
            int requested = Math.min(30, pane.getHorizontalScrollBar().getMaximum());
            pane.getHorizontalScrollBar().setValue(requested);
            horizontal[0] = pane.getHorizontalScrollBar().getValue();
            view[0] = new Point(pane.getViewport().getViewPosition());
            origin[0] = GridTestAccess.byteIndexAt(grid, 0, 0);
            selected[0] = GridTestAccess.selectedByteIndex(grid);
            hit[0] = GridTestAccess.currentSearchHit(grid);
            leadRow[0] = grid.getSelectedRow();
            leadCol[0] = grid.getSelectedColumn();
            assertTrue(horizontal[0] > 0, "horizontal scrollbar did not move");
            assertTrue(grid.isCellSelected(row[0], col[0]) && grid.isCellSelected(otherRow, otherCol));
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(leadRow[0], leadCol[0]));
            app.select(1);
            assertEquals("", app.searchText());
            assertEquals("文字列", app.searchModeItem());
            assertEquals(80, app.grid().getColumnCount());
            assertEquals(Charset.forName("MS932"), app.grid().charset());
            app.applySearch("FF", true);
            app.grid().findNext();
        });
        finishSearch(grids[1]);
        SwingUtilities.invokeAndWait(() -> fire(holder[0], "find-next"));
        finishSearch(grids[1]);

        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = holder[0];
            HexGrid grid = grids[0];
            int otherRow = Math.min(row[0] + 1, grid.getRowCount() - 1);
            int otherCol = Math.min(col[0] + 2, 15);
            assertEquals(20, GridTestAccess.currentSearchHit(grid));
            app.select(0);
            assertNotEquals("4_", grid.getValueAt(leadRow[0], leadCol[0]));
            assertEquals(0, app.session().get(selected[0]));
            assertFalse(app.session().dirty());
            assertEquals(selected[0], GridTestAccess.selectedByteIndex(grid));
            assertEquals(origin[0], GridTestAccess.byteIndexAt(grid, 0, 0));
            assertEquals(view[0], app.scrollAt(0).getViewport().getViewPosition());
            assertEquals(horizontal[0], app.scrollAt(0).getHorizontalScrollBar().getValue());
            assertEquals(hit[0], GridTestAccess.currentSearchHit(grid));
            assertTrue(grid.controls().isSearchHex());
            assertEquals("11", grid.controls().getSearchQuery());
            assertEquals("11", app.searchText());
            assertEquals("Hex", app.searchModeItem());
            assertEquals(16, grid.getColumnCount());
            assertEquals(StandardCharsets.UTF_8, grid.charset());
            assertTrue(grid.isCellSelected(row[0], col[0]));
            assertTrue(grid.isCellSelected(otherRow, otherCol));
            assertEquals(80, app.gridAt(1).getColumnCount());
            assertEquals(Charset.forName("MS932"), app.gridAt(1).charset());
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void logicalScrollSurvivesATabSwitch() throws Exception {
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            int stride = 56_000;
            int width = 4;
            int cap = Integer.MAX_VALUE / stride;
            long fileRows = cap + 8L;
            long length = fileRows * width;
            app.openSource(new ByteSource() {
                public long size() { return length; }

                public byte get(long index) { return 0; }
            }, null, "huge");
            app.applyWidthText(Integer.toString(width));
            HexGrid grid = app.grid();
            grid.setRowHeight(stride);
            assertEquals(cap, grid.getRowCount());
            long last = length - 1;
            GridTestAccess.reveal(grid, last);
            long origin = GridTestAccess.byteIndexAt(grid, 0, 0);
            assertTrue(origin > 0);
            assertEquals(last, GridTestAccess.selectedByteIndex(grid));
            app.openSource(ByteSource.of(new byte[4]), null, "small");
            GridTestAccess.reveal(app.grid(), 1);
            app.select(0);
            assertEquals(origin, GridTestAccess.byteIndexAt(grid, 0, 0));
            assertEquals(last, GridTestAccess.selectedByteIndex(grid));
            assertEquals(2, app.tabCount());
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void eachTabKeepsItsOwnHistory() throws Exception {
        Path a = dir.resolve("a.bin");
        Path b = dir.resolve("b.bin");
        Files.write(a, new byte[] { 0x11, 0x22, 0x33, 0x44 });
        Files.write(b, new byte[] { 0x00, 0x00, 0x00, 0x00 });
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.openPath(a);
                app.openPath(b);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            app.select(0);
            HexGrid first = app.grid();
            GridTestAccess.reveal(first, 0);
            press(first, KeyStroke.getKeyStroke('4'));
            press(first, KeyStroke.getKeyStroke('1'));
            assertEquals(0x41, app.session().get(0));
            assertTrue(app.tabTitle(0).startsWith("* "));
            assertTrue(app.titleText().startsWith("* "));

            app.select(1);
            assertFalse(app.titleText().startsWith("* "));
            assertEquals("b.bin", app.tabTitle(1));
            app.menuItem("元に戻す").doClick();
            assertEquals(0x00, app.session().get(0));
            assertEquals(0x41, app.sessionAt(0).get(0));

            app.select(0);
            assertTrue(app.titleText().startsWith("* a.bin"));
            app.menuItem("元に戻す").doClick();
            assertEquals(0x11, app.session().get(0));
            assertFalse(app.session().dirty());
            assertFalse(app.tabTitle(0).startsWith("* "));
            app.menuItem("やり直す").doClick();
            assertEquals(0x41, app.session().get(0));
            assertTrue(app.session().dirty());

            GridTestAccess.reveal(first, 0);
            first.changeSelection(0, 0, false, false);
            first.controls().copy();
            app.select(1);
            HexGrid second = app.grid();
            GridTestAccess.reveal(second, 0);
            second.changeSelection(0, 0, false, false);
            second.controls().paste();
            assertEquals(0x41, app.session().get(0));
            assertEquals(0x41, app.sessionAt(0).get(0));
            assertTrue(app.session().changed(0));
            assertFalse(app.sessionAt(0).changed(1));
            app.menuItem("元に戻す").doClick();
            assertEquals(0x00, app.session().get(0));
            assertEquals(0x41, app.sessionAt(0).get(0));
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void newTabInheritsDisplaySettingsAndReusesTheSamePath() throws Exception {
        Path a = dir.resolve("a.bin");
        Path b = dir.resolve("b.bin");
        Path c = dir.resolve("c.bin");
        Files.write(a, new byte[] { 1, 2, 3, 4 });
        Files.write(b, new byte[] { 5, 6, 7, 8 });
        Files.write(c, new byte[] { 9, 9, 9, 9 });
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[2];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.openPath(a);
                assertEquals(80, app.grid().getColumnCount());
                assertEquals(Charset.forName("MS932"), app.grid().charset());
                app.openPath(b);
                app.applyWidthText("30");
                app.applyCharset("UTF-8");
                app.openPath(c);
                assertEquals(3, app.tabCount());
                assertEquals(30, app.grid().getColumnCount());
                assertEquals(StandardCharsets.UTF_8, app.grid().charset());
                app.select(0);
                assertEquals(80, app.grid().getColumnCount());
                assertEquals(Charset.forName("MS932"), app.grid().charset());
                app.select(1);
                assertEquals(30, app.grid().getColumnCount());
                assertEquals(StandardCharsets.UTF_8, app.grid().charset());

                app.sessionAt(0).overwrite(0, (byte) 0x7E);
                app.openPath(a.getParent().resolve(".").resolve(a.getFileName()));
                assertEquals(3, app.tabCount());
                assertEquals(0, app.selectedIndex());
                assertEquals((byte) 0x7E, app.session().get(0));
                dialogs.open = a;
                app.menuItem("開く…").doClick();
                assertEquals(3, app.tabCount());
                assertEquals(0, app.selectedIndex());

                dialogs.open = dir.resolve("missing.bin");
                app.menuItem("開く…").doClick();
                assertEquals(3, app.tabCount());
                assertFalse(dialogs.errors.isEmpty());

                MainWindowFixture sample = app(new ScriptDialogs());
                holder[1] = sample;
                sample.openSample();
                assertEquals(16, sample.grid().getColumnCount());
                assertEquals(Charset.forName("MS932"), sample.grid().charset());
                assertNull(sample.session().file());
                assertEquals("MS932 サンプル", sample.tabTitle(0));
                sample.openPath(a);
                assertEquals(2, sample.tabCount());
                assertEquals(16, sample.grid().getColumnCount());
                assertEquals(1, sample.session().get(0));
                sample.select(0);
                assertEquals(16, sample.grid().getColumnCount());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        closeQuietly(holder[0], dialogs);
        if (holder[1] != null) closeQuietly(holder[1], new ScriptDialogs());
    }

    @Test
    void symbolicLinkHasItsOwnTabAndCanBeReopened() throws Exception {
        Path file = Files.write(dir.resolve("file.bin"), new byte[] { 1 });
        Path link = dir.resolve("link.bin");
        TestFileLinks.createOrSkip(link, file);
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                MainWindowFixture app = holder[0] = app(dialogs);
                try {
                    app.openPath(file);
                    app.openPath(link);
                    app.openPath(link);
                    assertEquals(2, app.tabCount());
                    assertEquals(link.toAbsolutePath().normalize(), app.session().file());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } finally {
            closeQuietly(holder[0], dialogs);
        }
    }

    @Test
    void newTabInheritsTheCurrentCharsetWithoutGuessingBytes() throws Exception {
        // 「あ」 in UTF-8 and in MS932. Opening must keep the current charset and the stored bytes.
        byte[] utf8A = { (byte) 0xE3, (byte) 0x81, (byte) 0x82 };
        byte[] ms932A = { (byte) 0x82, (byte) 0xA0 };
        Path utf8 = dir.resolve("utf8.txt");
        Path ms932 = dir.resolve("ms932.txt");
        Path plain = dir.resolve("plain.bin");
        Files.write(utf8, utf8A);
        Files.write(ms932, ms932A);
        Files.write(plain, new byte[] { 0x41 });
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.openSample();
                assertEquals(Charset.forName("MS932"), app.grid().charset());

                dialogs.open = utf8;
                app.menuItem("開く…").doClick();
                assertEquals(2, app.tabCount());
                assertEquals(1, app.selectedIndex());
                assertEquals(Charset.forName("MS932"), app.grid().charset());
                assertEquals(Charset.forName("MS932"), app.gridAt(0).charset());
                assertEquals((byte) 0xE3, app.session().get(0));
                assertEquals((byte) 0x81, app.session().get(1));
                assertEquals((byte) 0x82, app.session().get(2));
                assertFalse(app.session().dirty());

                app.applyCharset("UTF-8");
                dialogs.open = ms932;
                app.menuItem("開く…").doClick();
                assertEquals(3, app.tabCount());
                assertEquals(2, app.selectedIndex());
                assertEquals(StandardCharsets.UTF_8, app.grid().charset());
                assertEquals(StandardCharsets.UTF_8, app.gridAt(1).charset());
                assertEquals((byte) 0x82, app.session().get(0));
                assertEquals((byte) 0xA0, app.session().get(1));
                assertFalse(app.session().dirty());

                app.select(0);
                assertEquals(Charset.forName("MS932"), app.grid().charset());
                app.openPath(plain);
                assertEquals(4, app.tabCount());
                assertEquals(3, app.selectedIndex());
                assertEquals(Charset.forName("MS932"), app.grid().charset());
                assertEquals(Charset.forName("MS932"), app.gridAt(0).charset());
                assertEquals(StandardCharsets.UTF_8, app.gridAt(1).charset());
                assertEquals(StandardCharsets.UTF_8, app.gridAt(2).charset());
                assertEquals((byte) 0x41, app.session().get(0));
                assertFalse(app.session().dirty());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void dropOpensFromAnEmptyWorkspaceAndMultipleFilesKeepTheirOrder() throws Exception {
        Path a = dir.resolve("a.bin");
        Path b = dir.resolve("b.bin");
        Path empty = dir.resolve("empty.bin");
        Files.write(a, new byte[] { 1 });
        Files.write(b, new byte[] { 2 });
        Files.write(empty, new byte[0]);
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.start(new String[0]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            app.openDropped(List.of(a));
            assertEquals(1, app.tabCount());
            assertEquals(0, app.selectedIndex());
            assertTrue(app.tabTitle(0).contains("a.bin"));

            app.openDropped(List.of(b, empty));
            assertEquals(3, app.tabCount());
            assertEquals(2, app.selectedIndex());
            assertTrue(app.tabTitle(1).contains("b.bin"));
            assertTrue(app.tabTitle(2).contains("empty.bin"));
            assertEquals(0L, app.session().size());
            assertTrue(dialogs.notices.isEmpty());

            app.openDropped(List.of(empty, a));
            assertEquals(3, app.tabCount());
            assertEquals(0, app.selectedIndex());
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void droppingAnOpenFileKeepsItsSelectionEditsAndHistory() throws Exception {
        Path a = dir.resolve("a.bin");
        Files.write(a, new byte[] { 1, 2, 3, 4 });
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.openPath(a);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            HexGrid grid = app.grid();
            GridTestAccess.reveal(grid, 0);
            grid.changeSelection(0, 0, false, false);
            press(grid, KeyStroke.getKeyStroke('4'));
            press(grid, KeyStroke.getKeyStroke('1'));
            assertEquals(0x41, app.session().get(0));
            grid.changeSelection(0, 2, false, false);

            app.openDropped(List.of(a));
            assertEquals(1, app.tabCount());
            assertEquals(0, app.selectedIndex());
            assertEquals(0x41, app.session().get(0));
            assertTrue(app.session().dirty());
            assertEquals(0, grid.getSelectedRow());
            assertEquals(2, grid.getSelectedColumn());
            assertTrue(dialogs.notices.isEmpty());

            app.menuItem("元に戻す").doClick();
            assertEquals(1, app.session().get(0));
            assertFalse(app.session().dirty());
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void dropSkipsFailuresAndReportsThemOnceAfterOpeningTheRest() throws Exception {
        Path folder = Files.createDirectory(dir.resolve("folder"));
        Path missing = dir.resolve("missing.bin");
        Path a = dir.resolve("a.bin");
        Path b = dir.resolve("b.bin");
        Files.write(a, new byte[] { 1 });
        Files.write(b, new byte[] { 2 });
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.openSample();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            app.openDropped(List.of(folder, a, missing, b));
            assertEquals(3, app.tabCount());
            assertEquals(2, app.selectedIndex());
            assertTrue(app.tabTitle(1).contains("a.bin"));
            assertTrue(app.tabTitle(2).contains("b.bin"));
            assertEquals(1, dialogs.notices.size());
            String notice = dialogs.notices.get(0);
            assertTrue(notice.contains("folder"), notice);
            assertTrue(notice.contains("フォルダーです"), notice);
            assertTrue(notice.contains("missing.bin"), notice);
            assertTrue(notice.contains("ファイルが見つかりません"), notice);
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void droppingOnlyFailuresKeepsTheSelectedTab() throws Exception {
        Path folder = Files.createDirectory(dir.resolve("folder"));
        Path missing = dir.resolve("missing.bin");
        Path a = dir.resolve("a.bin");
        Path b = dir.resolve("b.bin");
        Files.write(a, new byte[] { 1 });
        Files.write(b, new byte[] { 2 });
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.openPath(a);
                app.openPath(b);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            app.select(0);
            app.openDropped(List.of(folder, missing));
            assertEquals(2, app.tabCount());
            assertEquals(0, app.selectedIndex());
            assertEquals((byte) 1, app.session().get(0));
            assertEquals(1, dialogs.notices.size());
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void closeCancelAndFailedSaveLeaveTheTab() throws Exception {
        Path file = dir.resolve("a.bin");
        byte[] original = { 1, 2, 3, 4 };
        Files.write(file, original);
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                MainWindowFixture app = new MainWindowFixture(new JPanel(), dialogs, new Clipboard("tabs"),
                        (session, target) -> {
                            assertEquals(file, target);
                            throw new IOException("injected save failure");
                        });
                holder[0] = app;
                try {
                    app.openPath(file);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                HexGrid grid = app.grid();
                GridTestAccess.reveal(grid, 0);
                press(grid, KeyStroke.getKeyStroke('4'));
                press(grid, KeyStroke.getKeyStroke('1'));
                assertEquals(0x41, app.session().get(0));
            });
            SwingUtilities.invokeAndWait(() -> {
                MainWindowFixture app = holder[0];
                dialogs.close = CloseChoice.CANCEL;
                app.menuItem("閉じる").doClick();
                assertEquals(1, dialogs.closeAsks);
                assertEquals(1, app.tabCount());
                assertEquals(0x41, app.session().get(0));
                assertTrue(dialogs.errors.isEmpty());
                try {
                    assertArrayEquals(original, Files.readAllBytes(file));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }

                dialogs.close = CloseChoice.SAVE;
                app.menuItem("閉じる").doClick();
                assertEquals(1, app.tabCount());
                assertTrue(app.session().dirty());
                assertEquals(1, dialogs.errors.size());
                assertTrue(dialogs.errors.getFirst().contains("injected save failure"));
                try {
                    assertArrayEquals(original, Files.readAllBytes(file));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                app.menuItem("元に戻す").doClick();
                assertEquals(1, app.session().get(0));
                assertFalse(app.session().dirty());
            });
        } finally {
            closeQuietly(holder[0], dialogs);
        }
    }

    @Test
    void saveAndDiscardCloseOnlyThatTab() throws Exception {
        Path a = dir.resolve("a.bin");
        Path b = dir.resolve("b.bin");
        Path keep = dir.resolve("keep.bin");
        Files.write(a, new byte[] { 1, 2, 3, 4 });
        Files.write(b, new byte[] { 5, 6, 7, 8 });
        Files.write(keep, new byte[] { 9, 9, 9, 9 });
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            try {
                app.openPath(a);
                app.openPath(b);
                app.select(0);
                GridTestAccess.reveal(app.grid(), 0);
                press(app.grid(), KeyStroke.getKeyStroke('4'));
                press(app.grid(), KeyStroke.getKeyStroke('1'));
                app.select(1);
                GridTestAccess.reveal(app.grid(), 0);
                press(app.grid(), KeyStroke.getKeyStroke('4'));
                press(app.grid(), KeyStroke.getKeyStroke('2'));

                dialogs.close = CloseChoice.CANCEL;
                app.menuItem("閉じる").doClick();
                assertEquals(2, app.tabCount());
                assertArrayEquals(new byte[] { 5, 6, 7, 8 }, Files.readAllBytes(b));
                assertEquals(1, dialogs.closeAsks);

                dialogs.close = CloseChoice.DISCARD;
                app.menuItem("閉じる").doClick();
                assertEquals(1, app.tabCount());
                assertArrayEquals(new byte[] { 5, 6, 7, 8 }, Files.readAllBytes(b));
                assertEquals(0x41, app.session().get(0));
                assertTrue(app.tabTitle(0).contains("a.bin"));

                dialogs.close = CloseChoice.SAVE;
                app.menuItem("閉じる").doClick();
                assertEquals(0, app.tabCount());
                assertArrayEquals(new byte[] { 0x41, 2, 3, 4 }, Files.readAllBytes(a));

                app.openSample();
                GridTestAccess.reveal(app.grid(), 0);
                press(app.grid(), KeyStroke.getKeyStroke('4'));
                press(app.grid(), KeyStroke.getKeyStroke('5'));
                assertTrue(app.session().dirty());
                dialogs.save = null;
                dialogs.close = CloseChoice.SAVE;
                int asks = dialogs.closeAsks;
                app.menuItem("閉じる").doClick();
                assertEquals(asks + 1, dialogs.closeAsks);
                assertEquals(1, app.tabCount());
                assertTrue(app.session().dirty());

                dialogs.save = keep;
                dialogs.overwrite = false;
                app.menuItem("閉じる").doClick();
                assertEquals(1, dialogs.overwriteAsks);
                assertEquals(1, app.tabCount());
                assertArrayEquals(new byte[] { 9, 9, 9, 9 }, Files.readAllBytes(keep));
                assertTrue(app.session().dirty());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        closeQuietly(holder[0], dialogs);

        ScriptDialogs cleanDialogs = new ScriptDialogs();
        MainWindowFixture[] clean = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(cleanDialogs);
            clean[0] = app;
            try {
                app.openPath(a);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            int before = cleanDialogs.closeAsks;
            app.closeButton(0).doClick();
            assertEquals(0, app.tabCount());
            assertEquals(before, cleanDialogs.closeAsks);
        });
        closeQuietly(clean[0], cleanDialogs);

        ScriptDialogs windowDialogs = new ScriptDialogs();
        MainWindowFixture[] window = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(windowDialogs);
            window[0] = app;
            try {
                app.openPath(a);
                app.openPath(b);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            app.select(0);
            app.session().overwrite(0, (byte) 0x55);
            app.select(1);
            windowDialogs.close = CloseChoice.CANCEL;
            int prompts = windowDialogs.closeAsks;
            assertFalse(app.closeAll());
            assertEquals(prompts + 1, windowDialogs.closeAsks);
            assertEquals(1, app.tabCount());
            assertTrue(app.session().dirty());
            assertTrue(app.tabTitle(0).contains("a.bin"));
            windowDialogs.close = CloseChoice.DISCARD;
            assertTrue(app.closeAll());
            assertEquals(0, app.tabCount());
        });
        closeQuietly(window[0], windowDialogs);
    }

    @Test
    void rowShortcutsEditBytesAndRespectSelectionAndTextFocus() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ScriptDialogs dialogs = new ScriptDialogs();
            MainWindowFixture app = app(dialogs);
            var originalManager = KeyboardFocusManager.getCurrentKeyboardFocusManager();
            class FocusManager extends java.awt.DefaultKeyboardFocusManager {
                java.awt.Component owner;

                @Override
                public java.awt.Component getFocusOwner() { return owner; }
            }
            var focus = new FocusManager();
            KeyboardFocusManager.setCurrentKeyboardFocusManager(focus);
            try {
                byte[] original = { 1, 2, 3, 4, 5, 6, 7, 8 };
                app.openSource(ByteSource.of(original), null, "rows");
                app.applyWidthText("4");
                var insert = (MainWindowKeys.RowShortcutMenuItem) app.menuItem("行を挿入");
                var delete = (MainWindowKeys.RowShortcutMenuItem) app.menuItem("レコードを削除");
                assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS,
                        MainWindowKeys.menuShortcutMask() | InputEvent.SHIFT_DOWN_MASK), insert.getAccelerator());
                assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, MainWindowKeys.menuShortcutMask()),
                        delete.getAccelerator());
                for (int modifier : new int[] { InputEvent.CTRL_DOWN_MASK, MainWindowKeys.menuShortcutMask() }) {
                    for (int[] entry : new int[][] {
                            { KeyEvent.VK_EQUALS, InputEvent.SHIFT_DOWN_MASK },
                            { KeyEvent.VK_ADD, 0 }, { KeyEvent.VK_ADD, InputEvent.SHIFT_DOWN_MASK },
                            { KeyEvent.VK_PLUS, 0 }, { KeyEvent.VK_PLUS, InputEvent.SHIFT_DOWN_MASK },
                            { KeyEvent.VK_SEMICOLON, 0 }, { KeyEvent.VK_SEMICOLON, InputEvent.SHIFT_DOWN_MASK },
                            { KeyEvent.VK_MINUS, 0 }, { KeyEvent.VK_SUBTRACT, 0 } }) {
                        boolean inserting = entry[0] != KeyEvent.VK_MINUS && entry[0] != KeyEvent.VK_SUBTRACT;
                        var key = KeyStroke.getKeyStroke(entry[0], modifier | entry[1]);
                        Object name = app.tabs().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(key);
                        assertNotNull(name, key.toString());
                        Action action = app.tabs().getActionMap().get(name);
                        GridTestAccess.reveal(app.grid(), 0);
                        focus.owner = app.grid();
                        assertTrue(action.isEnabled(), key.toString());
                        action.actionPerformed(new ActionEvent(app.tabs(), 0, ""));
                        assertArrayEquals(inserting ? new byte[] { 1, 2, 3, 4, 32, 32, 32, 32, 5, 6, 7, 8 }
                                : new byte[] { 5, 6, 7, 8 }, bytesOf(app.session()));
                        app.menuItem("元に戻す").doClick(0);
                        assertArrayEquals(original, bytesOf(app.session()));

                        // Search/width/header editors are all JTextComponents, even when read-only.
                        for (var text : new javax.swing.text.JTextComponent[] {
                                new javax.swing.JTextField(), new javax.swing.JTextArea() }) {
                            focus.owner = text;
                            assertFalse(action.isEnabled());
                            action.actionPerformed(new ActionEvent(app.tabs(), 0, ""));
                            var item = inserting ? insert : delete;
                            assertFalse(item.processKeyBinding(key, new KeyEvent(text, KeyEvent.KEY_PRESSED,
                                    0, modifier | entry[1], entry[0], KeyEvent.CHAR_UNDEFINED),
                                    JComponent.WHEN_IN_FOCUSED_WINDOW, true));
                            assertArrayEquals(original, bytesOf(app.session()));
                        }
                        focus.owner = app.grid();
                        if (!inserting) {
                            app.grid().clearSelection();
                            assertFalse(action.isEnabled());
                            action.actionPerformed(new ActionEvent(app.tabs(), 0, ""));
                            assertArrayEquals(original, bytesOf(app.session()));
                        }
                    }
                }
                app.closeAll();
                assertFalse(app.tabs().getActionMap().get("insert-record").isEnabled());
                assertFalse(app.tabs().getActionMap().get("delete-record").isEnabled());
            } finally {
                KeyboardFocusManager.setCurrentKeyboardFocusManager(originalManager);
                dialogs.close = CloseChoice.DISCARD;
                app.closeAll();
            }
        });
    }

    @Test
    void menuShortcutsUseThePlatformModifier() throws Exception {
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            int mask = MainWindowKeys.menuShortcutMask();
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_O, mask), app.menuItem("開く…").getAccelerator());
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_S, mask), app.menuItem("上書き保存").getAccelerator());
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_S, mask | InputEvent.SHIFT_DOWN_MASK),
                    app.menuItem("別名保存…").getAccelerator());
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_W, mask), app.menuItem("閉じる").getAccelerator());
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_Z, mask), app.menuItem("元に戻す").getAccelerator());
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_Z, mask | InputEvent.SHIFT_DOWN_MASK),
                    app.menuItem("やり直す").getAccelerator());
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_C, mask), app.menuItem("コピー").getAccelerator());
            assertEquals(KeyStroke.getKeyStroke(KeyEvent.VK_V, mask), app.menuItem("貼り付け").getAccelerator());

            KeyStroke next = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK);
            KeyStroke previous = KeyStroke.getKeyStroke(KeyEvent.VK_TAB,
                    InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);
            var windowMap = app.tabs().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
            assertEquals("next-tab", windowMap.get(next));
            assertEquals("previous-tab", windowMap.get(previous));
            var forward = app.tabs().getFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS);
            var backward = app.tabs().getFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS);
            assertFalse(forward.contains(AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK)));
            assertTrue(forward.contains(AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB, 0)));
            assertFalse(backward.contains(AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB,
                    InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK)));

            try {
                app.openSample();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            HexGrid grid = app.grid();
            GridTestAccess.reveal(grid, 0);
            press(grid, KeyStroke.getKeyStroke('4'));
            fire(app, "escape-tab");
            assertNotEquals("4_", grid.getValueAt(0, 0));
            assertFalse(app.session().dirty());
            app.closeButton(0).doClick();
            assertEquals(0, app.tabCount());
            assertFalse(app.menuItem("上書き保存").isEnabled());
            assertFalse(app.menuItem("閉じる").isEnabled());
        });
        closeQuietly(holder[0], dialogs);
    }

    @Test
    void closingATabDiscardsItsQueuedSearchContinuation() throws Exception {
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        HexGrid[] grids = new HexGrid[1];
        boolean[] runningBeforeClose = new boolean[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            app.openSource(ByteSource.of(new byte[] { 0, 0x42 }), dir.resolve("queued.bin"), "queued.bin");
            HexGrid grid = app.grid();
            grids[0] = grid;
            GridTestAccess.reveal(grid, 0);
            app.applySearch("42", true);
            GridTestAccess.setSearchBudget(grid, 1);
            GridTestAccess.setSearchChunkHook(grid, () -> {
                GridTestAccess.setSearchChunkHook(grid, null);
                // Close runs in the queue before the continuation posted by this chunk.
                SwingUtilities.invokeLater(() -> {
                    runningBeforeClose[0] = GridTestAccess.isSearchRunning(grid);
                    app.closeButton(0).doClick(0);
                });
            });
            grid.findNext();
        });
        SwingUtilities.invokeAndWait(() -> {
            // Wait through the first chunk so the close and continuation have both been posted.
        });
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grids[0];
            assertTrue(runningBeforeClose[0]);
            assertEquals(0, holder[0].tabCount());
            assertFalse(GridTestAccess.isSearchRunning(grid));
            assertNull(GridTestAccess.searchFailure(grid));
            assertEquals(-1, GridTestAccess.currentSearchHit(grid));
            assertEquals(0, GridTestAccess.selectedByteIndex(grid));
        });
    }

    @Test
    void escapeKeepsTheSearchFieldAndConfirmedHighlights() throws Exception {
        Charset ms932 = Charset.forName("MS932");
        byte[] word = RecordText.encode("日本語", ms932);
        assertNotNull(word);
        int width = word.length + 1;
        byte[] data = new byte[width * 2];
        System.arraycopy(word, 0, data, 0, word.length);
        System.arraycopy(word, 0, data, width, word.length);
        ScriptDialogs dialogs = new ScriptDialogs();
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(dialogs);
            holder[0] = app;
            app.openSource(ByteSource.of(data), dir.resolve("jp.bin"), "jp.bin");
            app.applyWidthText(Integer.toString(width));
            app.applySearch("日本語", false);
            assertEquals("日本語", app.searchText());
            app.grid().findNext();
        });
        finishSearch(holder[0].grid());
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = holder[0];
            HexGrid grid = app.grid();
            assertEquals(0, GridTestAccess.currentSearchHit(grid));
            grid.changeSelection(0, width - 1, false, false);
            assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 0));
            assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, 0));
            fire(app, "escape-tab");
            assertEquals("日本語", app.searchText());
            assertEquals("日本語", grid.controls().getSearchQuery());
            assertEquals("文字列", app.searchModeItem());
            assertEquals(0, GridTestAccess.currentSearchHit(grid));
            assertEquals((long) width - 1, GridTestAccess.selectedByteIndex(grid));
            assertFalse(GridTestAccess.isSearchRunning(grid));
            assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 0));
            assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, 0));
            assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, word.length - 1));
        });
        closeQuietly(holder[0], dialogs);
    }

    /**
     * Issue #23 repro on the production window: edit one byte, insert a row, Undo, Redo, Undo,
     * save, save-as, then a single Undo restores the last edit. No history entry is left empty
     * or selection-only. Save itself is not an undo step.
     */
    @Test
    void firstUndoAfterSaveRestoresTheEditWhenAnInsertWasUndone() throws Exception {
        byte[] initial = new byte[64];
        initial[3] = 0x30;
        Path path = dir.resolve("sample.bin");
        Files.write(path, initial);
        Path copy = dir.resolve("copy.bin");
        ScriptDialogs dialogs = new ScriptDialogs();
        dialogs.save = copy;
        MainWindowFixture[] holder = new MainWindowFixture[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                MainWindowFixture app = app(dialogs);
                holder[0] = app;
                app.openPath(path);
                app.applyWidthText("64");
                HexGrid grid = app.grid();

                // 1 byte edit: 0x30 -> 0x41 at byte 3.
                grid.changeSelection(0, 3, false, false);
                press(grid, KeyStroke.getKeyStroke('4'));
                press(grid, KeyStroke.getKeyStroke('1'));
                assertEquals(0x41, app.session().get(3));

                // Insert a row, Undo it, Redo it, Undo it again.
                app.menuItem("行を挿入").doClick();
                assertEquals(128, app.session().size());
                app.menuItem("元に戻す").doClick();
                assertEquals(64, app.session().size());
                app.menuItem("やり直す").doClick();
                assertEquals(128, app.session().size());
                app.menuItem("元に戻す").doClick();
                assertEquals(64, app.session().size());
                assertEquals(0x41, app.session().get(3));

                // Save (Ctrl+S) and save-as (Ctrl+Shift+S); saving is not an undo step.
                app.menuItem("上書き保存").doClick();
                app.menuItem("別名保存…").doClick();
                assertFalse(app.session().dirty());
                assertFalse(app.session().changed(3));
                byte[] saved = Files.readAllBytes(path);
                assertArrayEquals(saved, Files.readAllBytes(copy));
                assertEquals(0x41, saved[3]);

                // One Ctrl+Z restores the last edit.
                app.menuItem("元に戻す").doClick();
                assertEquals(0x30, app.session().get(3));
                assertTrue(app.session().dirty());
                assertTrue(app.session().changed(3));
                assertEquals(64, app.session().size());
                assertArrayEquals(saved, Files.readAllBytes(path));
                assertArrayEquals(saved, Files.readAllBytes(copy));

                // Nothing else is left on the undo stack for this edit.
                app.menuItem("元に戻す").doClick();
                assertEquals(0x30, app.session().get(3));
                assertEquals(64, app.session().size());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        closeQuietly(holder[0], dialogs);
    }

    private static MainWindowFixture app(ScriptDialogs dialogs) {
        return new MainWindowFixture(new JPanel(), dialogs, new Clipboard("tabs"),
                jp.hexcel.core.layout.LayoutStore.inMemory());
    }

    private static byte[] bytesOf(jp.hexcel.core.edit.EditSession session) {
        byte[] out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++)
            out[i] = session.get(i);
        return out;
    }

    private static void closeQuietly(MainWindowFixture app, ScriptDialogs dialogs) throws Exception {
        if (app == null || app.tabCount() == 0) return;
        SwingUtilities.invokeAndWait(() -> {
            dialogs.close = CloseChoice.DISCARD;
            app.closeAll();
        });
    }

    private static void dispatchCtrlTab(JComponent component, boolean shift) {
        int modifiers = InputEvent.CTRL_DOWN_MASK | (shift ? InputEvent.SHIFT_DOWN_MASK : 0);
        KeyEvent event = new KeyEvent(component, KeyEvent.KEY_PRESSED, System.currentTimeMillis(),
                modifiers, KeyEvent.VK_TAB, KeyEvent.CHAR_UNDEFINED);
        component.dispatchEvent(event);
        assertTrue(event.isConsumed(), "Ctrl+Tab was not handled");
    }

    private static void fire(MainWindowFixture app, String name) {
        Action action = app.tabs().getActionMap().get(name);
        assertNotNull(action, name);
        action.actionPerformed(new ActionEvent(app.tabs(), ActionEvent.ACTION_PERFORMED, name));
    }

    private static void press(HexGrid grid, KeyStroke key) {
        for (int condition : new int[] { JComponent.WHEN_FOCUSED, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT }) {
            Object binding = grid.getInputMap(condition).get(key);
            if (binding != null) {
                Action action = grid.getActionMap().get(binding);
                assertNotNull(action);
                action.actionPerformed(new ActionEvent(grid, ActionEvent.ACTION_PERFORMED, ""));
                return;
            }
        }
        fail("unbound " + key);
    }

    private static Color paint(HexGrid grid, int row, int col) {
        return grid.prepareRenderer(grid.getCellRenderer(row, col), row, col).getBackground();
    }

    private static void finishSearch(HexGrid grid) throws Exception {
        boolean[] done = { false };
        for (int i = 0; i < 100_000 && !done[0]; i++) {
            SwingUtilities.invokeAndWait(() -> {
                if (GridTestAccess.searchFailure(grid) != null)
                    throw new AssertionError(GridTestAccess.searchFailure(grid));
                done[0] = !GridTestAccess.isSearchRunning(grid);
            });
        }
        assertTrue(done[0], "search still running");
    }

    private static final class ScriptDialogs implements AppDialogs {
        Path open;
        Path save;
        boolean overwrite = true;
        CloseChoice close = CloseChoice.CANCEL;
        int closeAsks;
        int overwriteAsks;
        final List<String> errors = new ArrayList<>();
        final List<String> notices = new ArrayList<>();

        public Path chooseOpen() { return open; }

        public Path chooseSave(Path suggested) { return save; }

        public boolean confirmOverwrite(Path target) {
            overwriteAsks++;
            return overwrite;
        }

        public CloseChoice confirmClose(String name) {
            closeAsks++;
            return close;
        }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) { errors.add(title + " " + message); }

        public void notice(String title, String message, boolean warning) {
            errors.add(title + " " + message);
            notices.add(title + " " + message);
        }
    }

    @Test
    void deleteRecordMenuDeletesSelectedRowsAndIsDisabledWithoutSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(new ScriptDialogs());
            app.openSource(ByteSource.of(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 }), null, "x");
            HexGrid grid = app.grid();
            app.applyWidthText("4");

            javax.swing.JMenuItem item = app.menuItem("レコードを削除");
            assertNotNull(item);

            // no selection -> disabled
            grid.clearSelection();
            assertFalse(app.menuItem("レコードを削除").isEnabled(), "no selection");

            // single cell -> enabled
            grid.changeSelection(1, 1, false, false);
            assertTrue(app.menuItem("レコードを削除").isEnabled());

            // rectangular multi-row -> delete all covered rows in one undo step
            grid.changeSelection(1, 0, false, false);
            grid.changeSelection(2, 3, false, true);
            app.menuItem("レコードを削除").doClick();
            assertEquals(4, app.session().size());
            assertArrayEquals(new byte[] { 1, 2, 3, 4 }, bytesOf(app.session()));
            // undo restores
            app.menuItem("元に戻す").doClick();
            assertEquals(12, app.session().size());
        });
    }

    @Test
    void deleteRecordMenuDisabledOnEmptyFile() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MainWindowFixture app = app(new ScriptDialogs());
            app.openSource(ByteSource.of(new byte[0]), null, "empty");
            app.menuItem("レコードを削除").doClick(); // no-op
            assertEquals(0, app.session().size());
            assertFalse(app.menuItem("レコードを削除").isEnabled());
        });
    }
}
