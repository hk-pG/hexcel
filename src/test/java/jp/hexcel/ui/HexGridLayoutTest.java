package jp.hexcel.ui;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.TreeMap;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JScrollPane;
import javax.swing.UIManager;
import javax.swing.SwingUtilities;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Column names and record length are view-only; they never touch data, unsaved state, or history. */
class HexGridLayoutTest {

    private static HexGrid grid(int width, byte[] bytes) {
        var session = new EditSession(ByteSource.of(bytes), new MemoryClipboard());
        return new HexGrid(session, width, () -> {
        });
    }

    @Test
    void setColumnNameAndClear() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            assertEquals("", grid.columnNames().get(4));
            grid.columnNames().updateHeader(4, "種別");
            assertEquals("種別", grid.columnNames().get(4));
            // same name on several columns
            grid.columnNames().updateHeader(9, "種別");
            assertEquals("種別", grid.columnNames().get(9));
            // header keeps the one-based column number visible
            assertEquals("5 種別", headerValue(grid, 4));
            assertEquals("10 種別", headerValue(grid, 9));
            assertEquals("1", headerValue(grid, 0));
            // clearing returns to default column number
            grid.columnNames().updateHeader(4, "");
            assertEquals("", grid.columnNames().get(4));
            assertEquals("5", headerValue(grid, 4));
            grid.columnNames().updateHeader(9, "種別");
            grid.columnNames().updateHeader(9, "   "); // blank clears
            assertEquals("", grid.columnNames().get(9));
            grid.columnNames().updateHeader(9, null);
            assertEquals("", grid.columnNames().get(9));
        });
    }

    @Test
    void modelColumnNamesSurviveHeaderReplacement() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(5, new byte[10]);
            grid.columnNames().updateHeader(4, "種別");
            grid.setTableHeader(new JTableHeader(grid.getColumnModel()));

            assertEquals("1", grid.getModel().getColumnName(0));
            assertEquals("5 種別", grid.getModel().getColumnName(4));
        });
    }

    @Test
    void unicodeNamesRoundTripInHeader() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            grid.columnNames().updateHeader(4, "種別 区分 🚀");
            assertEquals("5 種別 区分 🚀", headerValue(grid, 4));
            assertEquals("5 種別 区分 🚀", render(grid, 4).getToolTipText());
            grid.columnNames().updateHeader(4, "");
            assertEquals("5", render(grid, 4).getToolTipText());
        });
    }

    @Test
    void longNamesAreTruncatedInHeaderButFullInTooltipAndWidthUnchanged() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            TableColumn column = grid.getColumnModel().getColumn(4);
            int widthBefore = column.getWidth();
            String longName = "とても長い列名".repeat(8);
            grid.columnNames().updateHeader(4, longName);
            assertEquals(widthBefore, column.getWidth(), "cell width not widened for a name");
            JLabel rendered = render(grid, 4);
            String shown = grid.geometry().getMetrics().visibleColumnName(longName, widthBefore);
            assertTrue(shown.endsWith("…"), shown);
            assertTrue(grid.geometry().getMetrics().headings().stringWidth(shown) <= widthBefore
                    - 2 * GridMetrics.HEADER_PADDING);
            assertEquals("5 " + longName, rendered.getToolTipText());
        });
    }

    @Test
    void mixedHeaderPaintsBothBaselinesAtItsActualScrollPaneHeight() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var previous = UIManager.getLookAndFeel();
            var previousMetal = javax.swing.plaf.metal.MetalLookAndFeel.getCurrentTheme();
            try {
                HexGrid grid = grid(10_003, new byte[16]);
                JScrollPane pane = new JScrollPane(grid);
                pane.setColumnHeaderView(grid.getTableHeader());
                pane.setRowHeaderView(grid.rowHeader());
                pane.setSize(620, 260);
                String name = "種別🚀 区分".repeat(20);
                grid.columnNames().applyLayout(10_003, Map.of(4, name, 888, name, 999, name, 10_002, name));
                for (AppTheme theme : AppTheme.values()) {
                    grid.viewState().beginThemeUpdate();
                    theme.install();
                    SwingUtilities.updateComponentTreeUI(pane);
                    grid.applyPalette(theme.palette);
                    grid.controls().finishThemeUpdate();
                    for (int fontSize : new int[] { 6, 72, 96 }) {
                        for (GridDisplay.HeightMode height : GridDisplay.HeightMode.values()) {
                            grid.geometry().applyDisplay(new GridDisplay(height, 48, "Dialog", fontSize));
                            for (boolean preview : new boolean[] { true, false }) {
                                grid.setPreviewVisible(preview);
                                pane.doLayout();
                                pane.getViewport().doLayout();
                                pane.getColumnHeader().doLayout();
                                var header = grid.getTableHeader();
                                var metrics = grid.geometry().getMetrics();
                                assertEquals(UIManager.getFont("TableHeader.font"), header.getFont());
                                assertEquals(pane.getColumnHeader().getHeight(), header.getHeight());
                                int lineHeight = metrics.headings().getHeight();
                                assertEquals(2 * lineHeight + 2 * GridMetrics.HEADER_PADDING, header.getHeight());
                                checkHeaderPaint(pane, grid, 0, false);
                                for (int named : new int[] { 4, 888, 999, 10_002 }) {
                                    checkHeaderPaint(pane, grid, named, true);
                                    assertEquals((named + 1) + " " + name, render(grid, named).getToolTipText());
                                }
                            }
                        }
                    }
                }
                grid.geometry().rewrap(4);
                pane.doLayout();
                assertEquals(grid.geometry().getMetrics().headings().getHeight() + 2 * GridMetrics.HEADER_PADDING,
                        pane.getColumnHeader().getHeight());
                grid.geometry().rewrap(10_003);
                pane.doLayout();
                pane.getColumnHeader().doLayout();
                checkHeaderPaint(pane, grid, 4, true);
                grid.columnNames().updateHeader(0, name);
                checkHeaderPaint(pane, grid, 0, true);
            } catch (Exception ex) {
                throw new AssertionError(ex);
            } finally {
                javax.swing.plaf.metal.MetalLookAndFeel.setCurrentTheme(previousMetal);
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (Exception ex) {
                    throw new AssertionError(ex);
                }
            }
        });
    }

    private static void checkHeaderPaint(JScrollPane pane, HexGrid grid, int column, boolean named) {
        var header = grid.getTableHeader();
        Rectangle cell = header.getHeaderRect(column);
        int maxX = header.getWidth() - pane.getColumnHeader().getWidth();
        pane.getViewport().setViewPosition(new Point(Math.min(cell.x, Math.max(0, maxX)), 0));
        int offset = pane.getColumnHeader().getViewPosition().x;
        assertEquals(pane.getViewport().getViewPosition().x, offset);
        BufferedImage image = new BufferedImage(pane.getColumnHeader().getWidth(), header.getHeight(),
                BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        pane.getColumnHeader().paint(graphics);
        graphics.dispose();
        var metrics = grid.geometry().getMetrics();
        int start = cell.x - offset;
        int split = GridMetrics.HEADER_PADDING + metrics.headings().getHeight();
        int background = render(grid, column).getBackground().getRGB();
        String number = Integer.toString(column + 1);
        int advance = metrics.headings().stringWidth(number);
        assertTrue(advance <= cell.width - 2 * GridMetrics.HEADER_PADDING);
        int left = start + (cell.width - advance) / 2;
        for (char digit : number.toCharArray()) {
            int right = left + metrics.headings().charWidth(digit);
            assertTrue(inkIn(image, left, right, 0, split, background), "each digit paints in " + number);
            left = right;
        }
        assertEquals(named, inkIn(image, start, start + cell.width, split, image.getHeight(), background));
    }

    private static boolean inkIn(BufferedImage image, int left, int right, int top, int bottom, int background) {
        for (int y = top; y < bottom; y++) {
            for (int x = left; x < right; x++) {
                if (image.getRGB(x, y) != background) return true;
            }
        }
        return false;
    }

    @Test
    void statusShowsLogicalPositionAndCountsOnlyRealBytesInSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(4, new byte[6]);
            grid.changeSelection(0, 1, false, false);
            grid.changeSelection(1, 3, false, true);
            assertTrue(grid.navigation().positionSummary().contains("オフセット 0x1"));
            assertTrue(grid.navigation().positionSummary().contains("行 1–2 / 列 2–4（4 バイト）"));
            assertEquals(1, grid.rowHeader().rowNumber(0));
            assertEquals(2, grid.rowHeader().rowNumber(1));
        });
    }

    @Test
    void rowNumbersFollowTheVirtualWindow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var source = new ByteSource() {
                public long size() { return 3_000_000_000L; }

                public byte get(long index) { return 0; }
            };
            var grid = new HexGrid(new EditSession(source, new MemoryClipboard()), 1, () -> {
            });
            grid.navigation().reveal(source.size() - 1);
            assertEquals(source.size(), grid.rowHeader().rowNumber(grid.getSelectedRow()));
            assertTrue(grid.navigation().positionSummary().contains("0xB2D05DFF"));
            assertEquals(grid.getPreferredSize().height, grid.rowHeader().getPreferredSize().height);
        });
    }

    @Test
    void nameDoesNotChangeDataUnsavedOrHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] bytes = new byte[200];
            for (int i = 0; i < bytes.length; i++)
                bytes[i] = (byte) i;
            var session = new EditSession(ByteSource.of(bytes), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 80, () -> {
            });
            // make an edit so dirty + history are non-trivial
            grid.navigation().reveal(0);
            grid.input().input(4);
            grid.input().input(1);
            assertTrue(session.dirty());
            long revision = session.revision();
            long size = session.size();
            boolean dirty = session.dirty();
            byte[] snapshot = readAll(session);

            grid.columnNames().updateHeader(4, "種別");
            grid.geometry().rewrap(16); // layout operation
            grid.geometry().rewrap(80);
            grid.columnNames().updateHeader(4, "");
            grid.columnNames().applyLayout(40, Map.of(1, "x"));

            assertEquals(revision, session.revision(), "no data revision change");
            assertEquals(size, session.size());
            assertEquals(dirty, session.dirty(), "unsaved mark unchanged");
            assertArrayEquals(snapshot, readAll(session), "bytes unchanged");

            // history untouched: one undo reverts exactly the earlier byte edit
            session.undo();
            assertFalse(session.dirty());
            assertArrayEquals(bytes, readAll(session));
        });
    }

    @Test
    void shrinkRetainsInRangeAndOutOfRangeNamesRegrowRestores() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            grid.columnNames().updateHeader(4, "種別");
            grid.columnNames().updateHeader(70, "末尾");
            // shrink to width 8: in-range stays at same position; out-of-range retained in tab
            grid.geometry().rewrap(8);
            assertEquals("種別", grid.columnNames().get(4));
            assertEquals("末尾", grid.columnNames().get(70), "out-of-range retained");
            assertEquals(1, grid.columnNames().snapshot().size(), "only in-range saved");
            assertEquals("種別", grid.columnNames().snapshot().get(4));
            // regrow restores
            grid.geometry().rewrap(80);
            assertEquals("末尾", grid.columnNames().get(70));
            assertEquals("5 種別", headerValue(grid, 4));
            assertEquals("71 末尾", headerValue(grid, 70));
        });
    }

    @Test
    void recordLengthChangeUsesRewrapAndKeepsSelectedLogicalByte() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[400]);
            grid.navigation().reveal(100); // some logical byte
            long anchor = grid.navigation().getSelectedIndex();
            grid.geometry().rewrap(16);
            assertEquals(anchor, grid.navigation().getSelectedIndex(), "selected logical byte preserved");
            assertEquals(16, grid.getColumnCount());
        });
    }

    @Test
    void applyLayoutSwitchesWidthAndNamesTogetherAndPreservesAnchor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[400]);
            grid.columnNames().updateHeader(0, "old");
            grid.navigation().reveal(100);
            long anchor = grid.navigation().getSelectedIndex();
            TreeMap<Integer, String> names = new TreeMap<>();
            names.put(4, "種別");
            names.put(15, "末尾");
            grid.columnNames().applyLayout(16, names);
            assertEquals(16, grid.getColumnCount());
            assertEquals("", grid.columnNames().get(0), "old names replaced");
            assertEquals("種別", grid.columnNames().get(4));
            assertEquals("末尾", grid.columnNames().get(15));
            assertEquals(anchor, grid.navigation().getSelectedIndex(), "selected logical byte preserved");
            assertEquals(2, grid.columnNames().snapshot().size());
        });
    }

    @Test
    void headerMenuOffersColumnNameEditing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            assertNotNull(grid.columnHeader().columnNameMenu());
            JMenuItem item = null;
            for (Component c : grid.columnHeader().columnNameMenu().getComponents()) {
                if (c instanceof JMenuItem mi && "列名を編集".equals(mi.getText())) item = mi;
            }
            assertNotNull(item, "header menu has 列名を編集");
        });
    }

    @Test
    void editColumnNameAtUsesInjectedPrompter() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            int[] seenColumn = { -1 };
            String[] seenCurrent = { null };
            grid.columnHeader().setColumnNamePrompter((column, current) -> {
                seenColumn[0] = column;
                seenCurrent[0] = current;
                return "種別";
            });
            grid.columnHeader().editColumnNameAt(4);
            assertEquals(4, seenColumn[0]);
            assertEquals("", seenCurrent[0]);
            assertEquals("種別", grid.columnNames().get(4));
            // cancel (null) leaves unchanged
            grid.columnHeader().setColumnNamePrompter((column, current) -> null);
            grid.columnHeader().editColumnNameAt(4);
            assertEquals("種別", grid.columnNames().get(4));
            // empty string clears
            grid.columnHeader().setColumnNamePrompter((column, current) -> "");
            grid.columnHeader().editColumnNameAt(4);
            assertEquals("", grid.columnNames().get(4));
            // out-of-range column is ignored
            grid.columnHeader().setColumnNamePrompter((column, current) -> {
                throw new AssertionError();
            });
            grid.columnHeader().editColumnNameAt(999);
        });
    }

    @Test
    void headerMenuEditOpensPrompterForClickedColumn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            int[] column = { -1 };
            grid.columnHeader().setColumnNamePrompter((c, current) -> {
                column[0] = c;
                return null;
            });
            // simulate the action wired to the menu item; column recorded by popup trigger in real use
            grid.columnHeader().editColumnNameAt(7);
            assertEquals(7, column[0]);
        });
    }

    // ---- helpers ----

    private static String headerValue(HexGrid grid, int col) {
        return grid.getModel().getColumnName(col);
    }

    private static JLabel render(HexGrid grid, int col) {
        TableCellRenderer renderer = grid.getTableHeader().getDefaultRenderer();
        Object value = grid.getColumnModel().getColumn(col).getHeaderValue();
        Component c = renderer.getTableCellRendererComponent(grid, value, false, false, -1, col);
        return (JLabel) c;
    }

    private static byte[] readAll(EditSession session) {
        byte[] out = new byte[(int) session.size()];
        for (int i = 0; i < out.length; i++)
            out[i] = session.get(i);
        return out;
    }
}
