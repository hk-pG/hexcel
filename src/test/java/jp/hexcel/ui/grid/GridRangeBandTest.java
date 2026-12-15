package jp.hexcel.ui.grid;

import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GridRangeBandTest {
    private static HexGrid grid() {
        return new HexGrid(new EditSession(ByteSource.of(new byte[256]), new MemoryClipboard()), 64, () -> {
        });
    }

    private static LayoutField field(int start, int length, String name) {
        return new LayoutField(name, start, length, LayoutField.Type.TEXT, 0, 0);
    }

    @Test
    void paintsOneBandUnderUnchangedByteNumbersAndClipsToViewport() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid();
            var header = grid.getTableHeader();
            JScrollPane pane = new JScrollPane(grid);
            pane.setColumnHeaderView(header);
            int side = header.getHeaderRect(0).width;
            pane.setSize(17 * side, 200);
            for (GridPalette colors : List.of(GridPalette.LIGHT, GridPalette.DARK)) {
                grid.applyPalette(colors);
                grid.controls().setNamedRanges(List.of());
                BufferedImage before = paint(pane, 5 * side);
                var wide = field(7, 12, "取引先コード");
                var narrow = field(19, 1, "日本語で長い名前".repeat(10));
                grid.controls().setNamedRanges(List.of(wide, narrow));
                BufferedImage after = paint(pane, 5 * side);
                var metrics = grid.geometry().getMetrics();
                int split = metrics.headerBaseline(1) - metrics.headings().getAscent();
                for (int y = 0; y < split; y++)
                    for (int x = 0; x < after.getWidth(); x++)
                        assertEquals(before.getRGB(x, y), after.getRGB(x, y), "byte numbers stay in place");
                assertEquals(side, header.getHeaderRect(0).width);
                assertEquals(wide.name(), GridRangeBand.label(metrics, wide.name(), 12 * side, false, false));
                String abbreviated = GridRangeBand.label(metrics, narrow.name(), side, false, false);
                assertFalse(abbreviated.isEmpty() || abbreviated.equals("…"));
                assertEquals("◆", GridRangeBand.label(metrics, narrow.name(), metrics.headings().stringWidth("◆") + 2,
                        false, false));
                assertEquals(colors.GRID().getRGB(), after.getRGB(2 * side, split));
                assertEquals(colors.GRID().getRGB(), after.getRGB(14 * side - 1, split));
                assertEquals(colors.HEADER_BG().getRGB(), after.getRGB(4 * side, split), "no internal separator");
                assertTrue(hasInk(after, 7 * side, 9 * side, split, colors.HEADER_BG().getRGB()));
                assertTrue(hasInk(after, 14 * side + 2, 15 * side - 2, split, colors.HEADER_BG().getRGB()));

                pane.setSize(6 * side, 200);
                BufferedImage clipped = paint(pane, 10 * side + 3);
                assertEquals(10 * side + 3, pane.getColumnHeader().getViewPosition().x);
                String label = GridRangeBand.label(metrics, wide.name(), clipped.getWidth(), true, true);
                assertTrue(label.startsWith("‹") && label.endsWith("›"), label);
                assertTrue(hasInk(clipped, 0, clipped.getWidth(), split, colors.HEADER_BG().getRGB()));
                assertEquals(colors.HEADER_BG().getRGB(), clipped.getRGB(0, split));
                pane.setSize(17 * side, 200);
            }
        });
    }

    private static boolean hasInk(BufferedImage image, int start, int end, int split, int background) {
        for (int y = split + 1; y < image.getHeight() - 1; y++)
            for (int x = start; x < end; x++)
                if (image.getRGB(x, y) != background) return true;
        return false;
    }

    private static BufferedImage paint(JScrollPane pane, int offset) {
        pane.doLayout();
        pane.getViewport().doLayout();
        pane.getColumnHeader().doLayout();
        pane.getViewport().setViewPosition(new Point(offset, 0));
        var viewport = pane.getColumnHeader();
        var image = new BufferedImage(viewport.getWidth(), viewport.getHeight(), BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        viewport.paint(g);
        g.dispose();
        return image;
    }

    @Test
    void fullNamesFollowLogicalSelectionWithoutChangingHiddenHints() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid();
            var hints = Map.of(1, "旧1", 3, "旧2");
            grid.controls().setColumnLayout(64, hints);
            grid.changeSelection(0, 3, false, false);
            var narrow = field(2, 1, "日本語の長い名称".repeat(20));
            var wide = field(3, 8, "取引先コード");
            grid.controls().setNamedRanges(List.of(narrow, wide));
            assertEquals("4–11列（8バイト）  取引先コード", grid.controls().getSelectedRangeText());
            grid.changeSelection(0, 1, false, false);
            grid.changeSelection(2, 5, false, true);
            assertEquals("2列（旧列名）  旧1\n3列（1バイト）  " + narrow.name()
                    + "\n4–11列（8バイト）  取引先コード", grid.controls().getSelectedRangeText());
            assertEquals(hints, grid.controls().getColumnNamesSnapshot());
            var r = grid.getTableHeader().getDefaultRenderer();
            JLabel label = (JLabel) r.getTableCellRendererComponent(grid, "", false, false, -1, 5);
            assertTrue(label.getAccessibleContext().getAccessibleName().contains("4–11列（8バイト）  取引先コード"));
            grid.controls().setNamedRanges(List.of());
            assertEquals("2列（旧列名）  旧1\n4列（旧列名）  旧2", grid.controls().getSelectedRangeText());
        });
    }

    @Test
    void keyboardAndHeaderUseTheSameRangeEditorWithoutMovingSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid();
            int[] at = { -1 };
            grid.controls().setRangeEditor(column -> at[0] = column);
            grid.changeSelection(0, 3, false, false);
            grid.changeSelection(1, 8, false, true);
            Object key = grid.getInputMap().get(KeyStroke.getKeyStroke("shift F10"));
            grid.getActionMap().get(key).actionPerformed(null);
            assertEquals(3, at[0]);
            grid.columnHeader().editColumnNameAt(17);
            assertEquals(17, at[0]);
            assertEquals(new HexGrid.ColumnRange(3, 6), grid.getLayoutFieldColumns());
            grid.controls().setRecordWidth(63);
            grid.changeSelection(4, 5, false, false); // only four bytes in final record
            assertNull(grid.getLayoutFieldColumns());
            grid.getActionMap().get(key).actionPerformed(null);
            assertEquals(17, at[0], "padding is not a logical selection");
        });
    }
}
