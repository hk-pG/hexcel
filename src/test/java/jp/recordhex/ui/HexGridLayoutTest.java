package jp.recordhex.ui;

import java.awt.Component;
import java.awt.datatransfer.Clipboard;
import java.util.Map;
import java.util.TreeMap;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Column names and record length are view-only; they never touch data, unsaved state, or history. */
class HexGridLayoutTest {

    private static HexGrid grid(int width, byte[] bytes) {
        var session = new EditSession(ByteSource.of(bytes), new Clipboard("test"));
        return new HexGrid(session, width, () -> {
        });
    }

    @Test
    void setColumnNameAndClear() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            assertEquals("", grid.columnName(4));
            grid.setColumnName(4, "種別");
            assertEquals("種別", grid.columnName(4));
            // same name on several columns
            grid.setColumnName(9, "種別");
            assertEquals("種別", grid.columnName(9));
            // header keeps the one-based column number visible
            assertEquals("5 種別", headerValue(grid, 4));
            assertEquals("10 種別", headerValue(grid, 9));
            assertEquals("1", headerValue(grid, 0));
            // clearing returns to default column number
            grid.setColumnName(4, "");
            assertEquals("", grid.columnName(4));
            assertEquals("5", headerValue(grid, 4));
            grid.setColumnName(9, "種別");
            grid.setColumnName(9, "   "); // blank clears
            assertEquals("", grid.columnName(9));
            grid.setColumnName(9, null);
            assertEquals("", grid.columnName(9));
        });
    }

    @Test
    void unicodeNamesRoundTripInHeader() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            grid.setColumnName(4, "種別 区分 🚀");
            assertEquals("5 種別 区分 🚀", headerValue(grid, 4));
            assertTrue(render(grid, 4).getText().contains("5<br>種"), "number and name use separate lines");
            grid.setColumnName(4, "");
            assertEquals("5", render(grid, 4).getText());
        });
    }

    @Test
    void longNamesAreTruncatedInHeaderButFullInTooltipAndWidthUnchanged() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            TableColumn column = grid.getColumnModel().getColumn(4);
            int widthBefore = column.getWidth();
            String longName = "とても長い列名".repeat(8);
            grid.setColumnName(4, longName);
            assertEquals(widthBefore, column.getWidth(), "cell width not widened for a name");
            JLabel rendered = render(grid, 4);
            String shown = rendered.getText();
            assertTrue(shown.contains("5<br>と"), shown);
            assertFalse(shown.contains(longName), shown);
            assertEquals("5 " + longName, rendered.getToolTipText());
        });
    }

    @Test
    void statusShowsLogicalPositionAndCountsOnlyRealBytesInSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(4, new byte[6]);
            grid.changeSelection(0, 1, false, false);
            grid.changeSelection(1, 3, false, true);
            assertTrue(grid.positionSummary().contains("オフセット 0x1"));
            assertTrue(grid.positionSummary().contains("行 1–2 / 列 2–4（4 バイト）"));
            assertEquals(1, grid.rowNumber(0));
            assertEquals(2, grid.rowNumber(1));
        });
    }

    @Test
    void rowNumbersFollowTheVirtualWindow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var source = new ByteSource() {
                public long size() { return 3_000_000_000L; }

                public byte get(long index) { return 0; }
            };
            var grid = new HexGrid(new EditSession(source, new Clipboard("test")), 1, () -> {
            });
            grid.reveal(source.size() - 1);
            assertEquals(source.size(), grid.rowNumber(grid.getSelectedRow()));
            assertTrue(grid.positionSummary().contains("0xB2D05DFF"));
            assertEquals(grid.getPreferredSize().height, grid.rowHeader().getPreferredSize().height);
        });
    }

    @Test
    void nameDoesNotChangeDataUnsavedOrHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] bytes = new byte[200];
            for (int i = 0; i < bytes.length; i++)
                bytes[i] = (byte) i;
            var session = new EditSession(ByteSource.of(bytes), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 80, () -> {
            });
            // make an edit so dirty + history are non-trivial
            grid.reveal(0);
            grid.input(4);
            grid.input(1);
            assertTrue(session.dirty());
            long revision = session.revision();
            long size = session.size();
            boolean dirty = session.dirty();
            byte[] snapshot = readAll(session);

            grid.setColumnName(4, "種別");
            grid.rewrap(16); // layout operation
            grid.rewrap(80);
            grid.setColumnName(4, "");
            grid.applyLayout(40, Map.of(1, "x"));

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
            grid.setColumnName(4, "種別");
            grid.setColumnName(70, "末尾");
            // shrink to width 8: in-range stays at same position; out-of-range retained in tab
            grid.rewrap(8);
            assertEquals("種別", grid.columnName(4));
            assertEquals("末尾", grid.columnName(70), "out-of-range retained");
            assertEquals(1, grid.columnNamesSnapshot().size(), "only in-range saved");
            assertEquals("種別", grid.columnNamesSnapshot().get(4));
            // regrow restores
            grid.rewrap(80);
            assertEquals("末尾", grid.columnName(70));
            assertEquals("5 種別", headerValue(grid, 4));
            assertEquals("71 末尾", headerValue(grid, 70));
        });
    }

    @Test
    void recordLengthChangeUsesRewrapAndKeepsSelectedLogicalByte() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[400]);
            grid.reveal(100); // some logical byte
            long anchor = grid.selectedIndex();
            grid.rewrap(16);
            assertEquals(anchor, grid.selectedIndex(), "selected logical byte preserved");
            assertEquals(16, grid.getColumnCount());
        });
    }

    @Test
    void applyLayoutSwitchesWidthAndNamesTogetherAndPreservesAnchor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[400]);
            grid.setColumnName(0, "old");
            grid.reveal(100);
            long anchor = grid.selectedIndex();
            TreeMap<Integer, String> names = new TreeMap<>();
            names.put(4, "種別");
            names.put(15, "末尾");
            grid.applyLayout(16, names);
            assertEquals(16, grid.getColumnCount());
            assertEquals("", grid.columnName(0), "old names replaced");
            assertEquals("種別", grid.columnName(4));
            assertEquals("末尾", grid.columnName(15));
            assertEquals(anchor, grid.selectedIndex(), "selected logical byte preserved");
            assertEquals(2, grid.columnNamesSnapshot().size());
        });
    }

    @Test
    void headerMenuOffersColumnNameEditing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            assertNotNull(grid.columnNameMenu());
            JMenuItem item = null;
            for (Component c : grid.columnNameMenu().getComponents()) {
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
            grid.setColumnNamePrompter((column, current) -> {
                seenColumn[0] = column;
                seenCurrent[0] = current;
                return "種別";
            });
            grid.editColumnNameAt(4);
            assertEquals(4, seenColumn[0]);
            assertEquals("", seenCurrent[0]);
            assertEquals("種別", grid.columnName(4));
            // cancel (null) leaves unchanged
            grid.setColumnNamePrompter((column, current) -> null);
            grid.editColumnNameAt(4);
            assertEquals("種別", grid.columnName(4));
            // empty string clears
            grid.setColumnNamePrompter((column, current) -> "");
            grid.editColumnNameAt(4);
            assertEquals("", grid.columnName(4));
            // out-of-range column is ignored
            grid.setColumnNamePrompter((column, current) -> {
                throw new AssertionError();
            });
            grid.editColumnNameAt(999);
        });
    }

    @Test
    void headerMenuEditOpensPrompterForClickedColumn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(80, new byte[200]);
            int[] column = { -1 };
            grid.setColumnNamePrompter((c, current) -> {
                column[0] = c;
                return null;
            });
            // simulate the action wired to the menu item; column recorded by popup trigger in real use
            grid.editColumnNameAt(7);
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
