package jp.hexcel.ui.grid;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Point;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;

/** Grid display settings: band height, square hex cells, shared column width, persistence. */
class GridDisplayTest {
    private static GridDisplay manual(int px) {
        return new GridDisplay(GridDisplay.HeightMode.MANUAL, px, null, 0f);
    }

    @Test
    void serializeParseRoundTripAndInvalidValues() {
        GridDisplay custom = new GridDisplay(GridDisplay.HeightMode.MANUAL, 32, "MS Gothic", 12f);
        assertEquals(custom, GridDisplay.parse(custom.serialize()));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse(null));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse(""));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("garbage"));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("height=manual:0;font=;;;"));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("height=manual:x"));
        GridDisplay auto = GridDisplay.parse("height=auto;font=default");
        assertEquals(GridDisplay.HeightMode.AUTO, auto.heightMode);
        assertFalse(auto.customFont());
        // A family containing the separator characters still round-trips.
        GridDisplay tricky = new GridDisplay(GridDisplay.HeightMode.AUTO, 0, "A;B@C\\", 9.5f);
        assertEquals(tricky, GridDisplay.parse(tricky.serialize()));
    }

    @Test
    void validatesEachSettingIndependentlyAtConstructionAndOnLoad() {
        for (int px : new int[] { 8, 512 }) {
            for (float pt : new float[] { 6, 96 }) {
                GridDisplay value = new GridDisplay(GridDisplay.HeightMode.MANUAL, px, "Missing", pt);
                assertTrue(value.customHeight());
                assertTrue(value.customFont());
                assertEquals(value, GridDisplay.parse(value.serialize()));
            }
        }
        for (int px : new int[] { 7, 513, Integer.MAX_VALUE }) {
            GridDisplay parsed = GridDisplay.parse("height=manual:" + px + ";font=Missing@12");
            assertFalse(parsed.customHeight());
            assertEquals("Missing", parsed.fontFamily);
        }
        for (String size : new String[] { "5.99", "96.01", "Infinity", "-Infinity", "NaN", "1e30" }) {
            GridDisplay parsed = GridDisplay.parse("height=manual:48;font=Dialog@" + size);
            assertEquals(manual(48), parsed);
        }
        assertEquals(GridDisplay.SYSTEM,
                new GridDisplay(GridDisplay.HeightMode.MANUAL, Integer.MAX_VALUE, "Dialog", Float.NaN));
    }

    @Test
    void manualHeightStacksTwoBandsAndKeepsHexCellsSquare() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[64]), new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 8, () -> {
                    });
                    int autoBand = grid.geometry().getMetrics().bandHeight();
                    int autoWidth = grid.getColumnModel().getColumn(0).getWidth();
                    int autoHeight = grid.getRowHeight();
                    assertEquals(2 * autoBand + grid.getRowMargin(), autoHeight);

                    grid.geometry().applyDisplay(manual(40));
                    assertEquals(40, grid.geometry().getMetrics().bandHeight());
                    // Shared column width grows so the hex-only cell stays square.
                    assertEquals(Math.max(autoWidth, 40), grid.getColumnModel().getColumn(0).getWidth());
                    int sharedWidth = grid.getColumnModel().getColumn(0).getWidth();
                    assertEquals(2 * 40 + grid.getRowMargin(), grid.getRowHeight());

                    grid.setPreviewVisible(false);
                    assertEquals(sharedWidth, grid.getRowHeight(), "hex-only cell is square");
                    grid.setPreviewVisible(true);
                    assertEquals(sharedWidth, grid.getColumnModel().getColumn(0).getWidth(),
                            "column width is shared between preview modes");
                    assertEquals(2 * 40 + grid.getRowMargin(), grid.getRowHeight());

                    // Back to automatic restores the computed size.
                    grid.geometry().applyDisplay(GridDisplay.SYSTEM);
                    assertEquals(autoBand, grid.geometry().getMetrics().bandHeight());
                    assertEquals(autoWidth, grid.getColumnModel().getColumn(0).getWidth());
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void manualHeightBelowMinimumAppliesTheMinimum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[16]), new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    int floor = grid.geometry().getMetrics().minBandHeight();
                    grid.geometry().applyDisplay(manual(GridDisplay.MIN_HEIGHT));
                    assertEquals(floor, grid.geometry().getMetrics().bandHeight(),
                            "band height clamps to the text/frame minimum");
                    assertEquals(2 * floor + grid.getRowMargin(), grid.getRowHeight());
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void applyDisplayKeepsByteCaretRectangleWidthAndHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = new byte[400];
            for (int i = 0; i < data.length; i++)
                data[i] = (byte) i;
            try {
                try (EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 16, () -> {
                    });
                    JScrollPane scroll = new JScrollPane(grid);
                    scroll.setSize(400, 200);
                    scroll.doLayout();
                    session.edit(new long[] { 3 }, new byte[] { 0x55 });
                    grid.navigation().reveal(100);
                    grid.changeSelection(5, 2, false, false);
                    grid.changeSelection(6, 9, false, true);
                    long caret = grid.navigation().getSelectedIndex();
                    long firstRow = grid.geometry().getWindow().first();
                    long selTop = grid.rowHeader().rowNumber(grid.getSelectedRows()[0]);
                    long selBottom = grid.rowHeader()
                            .rowNumber(grid.getSelectedRows()[grid.getSelectedRows().length - 1]);
                    int selLeft = grid.getSelectedColumns()[0];
                    int selRight = grid.getSelectedColumns()[grid.getSelectedColumns().length - 1];
                    scroll.getViewport().setViewPosition(new Point(120, 80));
                    Point before = scroll.getViewport().getViewPosition();
                    int firstColumn = grid.columnAtPoint(before);
                    int firstViewRow = grid.rowAtPoint(before);
                    var firstCell = grid.getCellRect(firstViewRow, firstColumn, true);

                    grid.geometry().applyDisplay(manual(64));

                    assertEquals(caret, grid.navigation().getSelectedIndex(), "caret stays on the same byte");
                    assertEquals(firstRow, grid.geometry().getWindow().first(),
                            "first visible logical row is preserved");
                    assertEquals(firstColumn, grid.columnAtPoint(scroll.getViewport().getViewPosition()),
                            "first visible column is preserved");
                    Point after = scroll.getViewport().getViewPosition();
                    assertEquals(firstViewRow, grid.rowAtPoint(after));
                    var resized = grid.getCellRect(firstViewRow, firstColumn, true);
                    assertEquals(before.x - firstCell.x, after.x - resized.x);
                    assertEquals(before.y - firstCell.y, after.y - resized.y);
                    assertEquals(16, grid.getColumnCount(), "record width is unchanged");
                    assertEquals(0x55, session.get(3), "edited byte is unchanged");
                    assertTrue(session.dirty());
                    int[] rows = grid.getSelectedRows();
                    assertEquals(2, rows.length);
                    assertEquals(selTop, grid.rowHeader().rowNumber(rows[0]), "selection top keeps its logical row");
                    assertEquals(selBottom, grid.rowHeader().rowNumber(rows[rows.length - 1]),
                            "selection bottom keeps its logical row");
                    int[] cols = grid.getSelectedColumns();
                    assertEquals(selLeft, cols[0]);
                    assertEquals(selRight, cols[cols.length - 1]);
                    session.undo();
                    assertEquals((byte) 3, session.get(3), "undo still restores the edit");
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void virtualWindowKeepsLongVisibleRowAndOffscreenEditTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            long length = (long) Integer.MAX_VALUE + 500_000_000L;
            try (EditSession session = new EditSession(new ByteSource() {
                public long size() { return length; }

                public byte get(long index) { return 0; }
            }, new MemoryClipboard())) {
                HexGrid grid = new HexGrid(session, 1, () -> {
                });
                JScrollPane pane = new JScrollPane(grid);
                pane.setSize(300, 240);
                pane.doLayout();
                pane.getViewport().doLayout();
                grid.navigation().reveal(length - 1);
                long caret = length - grid.getRowCount() + 10;
                grid.navigation().reveal(caret);
                int y = grid.getPreferredSize().height - pane.getViewport().getHeight() - 17;
                pane.getViewport().setViewPosition(new Point(0, y));
                int originalRow = grid.rowAtPoint(new Point(0, y));
                long first = grid.rowHeader().rowNumber(originalRow);
                int offset = y - grid.getCellRect(originalRow, 0, true).y;
                assertTrue(first > Integer.MAX_VALUE);

                grid.geometry().applyDisplay(manual(512));
                Point position = pane.getViewport().getViewPosition();
                int row = grid.rowAtPoint(position);
                assertEquals(first, grid.rowHeader().rowNumber(row));
                assertEquals(offset, position.y - grid.getCellRect(row, 0, true).y);
                assertEquals(-1, grid.getSelectedRow());
                assertEquals(caret, grid.navigation().getSelectedIndex());

                grid.input().input(0xA);
                grid.input().input(0xB);
                assertEquals((byte) 0xAB, session.get(caret));
                assertEquals((byte) 0, session.get(caret + 1));
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
    }

    @Test
    void shrinkClampsOffsetsAndPartiallyFilledTailKeepsTheSameEditTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int width = 16;
            int length = width * 100 + 3;
            try (EditSession session = new EditSession(ByteSource.of(new byte[length]), new MemoryClipboard())) {
                HexGrid grid = new HexGrid(session, width, () -> {
                });
                JScrollPane pane = new JScrollPane(grid);
                pane.setSize(150, 110);
                grid.geometry().applyDisplay(manual(200));
                pane.doLayout();
                pane.getViewport().doLayout();
                grid.navigation().reveal(length - 1);
                var cell = grid.getCellRect(20, 8, true);
                pane.getViewport().setViewPosition(new Point(cell.x + cell.width - 1, cell.y + cell.height - 1));
                grid.geometry().applyDisplay(GridDisplay.SYSTEM);
                Point view = pane.getViewport().getViewPosition();
                assertEquals(20, grid.rowAtPoint(view));
                assertEquals(8, grid.columnAtPoint(view));
                var resized = grid.getCellRect(20, 8, true);
                assertEquals(resized.width - 1, view.x - resized.x);
                assertEquals(resized.height - 1, view.y - resized.y);
                assertEquals(length - 1, grid.navigation().getSelectedIndex());
                grid.input().input(0xF);
                grid.input().input(0xF);
                assertEquals((byte) 0xFF, session.get(length - 1));
                assertEquals(length, session.size());
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
    }

}
