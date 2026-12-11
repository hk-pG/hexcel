package jp.hexcel.ui;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Map;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.UIManager;
import javax.swing.SwingUtilities;
import javax.swing.table.TableCellRenderer;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.testing.MemoryClipboard;
import jp.hexcel.ui.grid.GridTestAccess;
import jp.hexcel.ui.grid.HexGrid;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GridHeaderThemeTest {
    @Test
    void mixedHeaderPaintsBothBaselinesAtItsActualScrollPaneHeight() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var previous = UIManager.getLookAndFeel();
            var previousMetal = javax.swing.plaf.metal.MetalLookAndFeel.getCurrentTheme();
            try (EditSession session = new EditSession(ByteSource.of(new byte[16]), new MemoryClipboard())) {
                HexGrid grid = GridTestAccess.newGrid(session, 10_003);
                JScrollPane pane = new JScrollPane(grid);
                pane.setColumnHeaderView(grid.getTableHeader());
                pane.setRowHeaderView(grid.controls().getRowHeaderView());
                pane.setSize(620, 260);
                String name = "種別🚀 区分".repeat(20);
                grid.controls().setColumnLayout(10_003, Map.of(4, name, 888, name, 999, name, 10_002, name));
                for (AppTheme theme : AppTheme.values()) {
                    grid.controls().beginThemeUpdate();
                    theme.install();
                    SwingUtilities.updateComponentTreeUI(pane);
                    grid.applyPalette(theme.palette);
                    grid.controls().finishThemeUpdate();
                    for (int fontSize : new int[] { 6, 72, 96 }) {
                        for (boolean manual : new boolean[] { false, true }) {
                            grid.controls().setDisplay(manual
                                    ? GridTestAccess.manualDisplay(48, "Dialog", fontSize)
                                    : GridTestAccess.automaticDisplay("Dialog", fontSize));
                            for (boolean preview : new boolean[] { true, false }) {
                                grid.setPreviewVisible(preview);
                                pane.doLayout();
                                pane.getViewport().doLayout();
                                pane.getColumnHeader().doLayout();
                                var header = grid.getTableHeader();
                                var headings = GridTestAccess.headingMetrics(grid);
                                assertEquals(UIManager.getFont("TableHeader.font"), header.getFont());
                                assertEquals(pane.getColumnHeader().getHeight(), header.getHeight());
                                int lineHeight = headings.getHeight();
                                assertEquals(2 * lineHeight + 2 * GridTestAccess.headerPadding(), header.getHeight());
                                checkHeaderPaint(pane, grid, 0, false);
                                for (int named : new int[] { 4, 888, 999, 10_002 }) {
                                    checkHeaderPaint(pane, grid, named, true);
                                    assertEquals((named + 1) + " " + name, render(grid, named).getToolTipText());
                                }
                            }
                        }
                    }
                }
                grid.controls().setRecordWidth(4);
                pane.doLayout();
                assertEquals(GridTestAccess.headingMetrics(grid).getHeight() + 2 * GridTestAccess.headerPadding(),
                        pane.getColumnHeader().getHeight());
                grid.controls().setRecordWidth(10_003);
                pane.doLayout();
                pane.getColumnHeader().doLayout();
                checkHeaderPaint(pane, grid, 4, true);
                GridTestAccess.setColumnName(grid, 0, name);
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
        var headings = GridTestAccess.headingMetrics(grid);
        int start = cell.x - offset;
        int split = GridTestAccess.headerPadding() + headings.getHeight();
        int background = render(grid, column).getBackground().getRGB();
        String number = Integer.toString(column + 1);
        int advance = headings.stringWidth(number);
        assertTrue(advance <= cell.width - 2 * GridTestAccess.headerPadding());
        int left = start + (cell.width - advance) / 2;
        for (char digit : number.toCharArray()) {
            int right = left + headings.charWidth(digit);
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

    private static JLabel render(HexGrid grid, int col) {
        TableCellRenderer renderer = grid.getTableHeader().getDefaultRenderer();
        Object value = grid.getColumnModel().getColumn(col).getHeaderValue();
        Component c = renderer.getTableCellRendererComponent(grid, value, false, false, -1, col);
        return (JLabel) c;
    }
}
