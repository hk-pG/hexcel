package jp.hexcel.ui.grid;

import java.awt.Color;
import java.awt.Component;
import java.awt.Point;
import java.awt.event.ActionEvent;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.ui.grid.GridScrolling.PixelScroll;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Scroll position is decided before the viewport moves, and cell colors keep their order. */
class HexGridScrollPaintTest {
    @Test
    void pixelScrollKeepsAShortRemainderInsideTheView() {
        int stride = 10;
        int maxY = 20;
        PixelScroll inside = PixelScroll.plan(4, 5, maxY, stride);
        assertEquals(0, inside.rows());
        assertEquals(9, inside.viewY());

        PixelScroll back = PixelScroll.plan(-4, inside.viewY(), maxY, stride);
        assertEquals(0, back.rows());
        assertEquals(5, back.viewY());

        PixelScroll down = PixelScroll.plan(25, maxY, maxY, stride);
        assertEquals(3, down.rows());
        assertEquals(15, down.viewY());
        assertEquals(maxY + 25L, down.rows() * stride + down.viewY());

        PixelScroll exact = PixelScroll.plan(20, maxY, maxY, stride);
        assertEquals(2, exact.rows());
        assertEquals(maxY, exact.viewY());

        PixelScroll up = PixelScroll.plan(-25, 0, maxY, stride);
        assertEquals(-3, up.rows());
        assertEquals(5, up.viewY());
        assertEquals(-25L, up.rows() * stride + up.viewY());

        PixelScroll exactUp = PixelScroll.plan(-20, 0, maxY, stride);
        assertEquals(-2, exactUp.rows());
        assertEquals(0, exactUp.viewY());

        PixelScroll clamped = PixelScroll.plan(3, 5, 5, stride);
        assertEquals(1, clamped.rows());
        assertEquals(0, clamped.viewY());

        assertEquals(0, PixelScroll.plan(0, 4, maxY, 0).rows());
        assertEquals(4, PixelScroll.plan(0, 4, maxY, 0).viewY());

        assertEquals(-1, PixelScroll.reflectedViewY(2, 0, 15, maxY));
        assertEquals(15, PixelScroll.reflectedViewY(2, 2, 15, maxY));
        assertEquals(maxY, PixelScroll.reflectedViewY(3, 1, 15, maxY));
        assertEquals(0, PixelScroll.reflectedViewY(-3, -1, 5, maxY));
    }

    @Test
    void viewportFollowsTheDecidedPositionAndReturns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int width = 8;
            int stride = 100_000;
            int extra = 6;
            int capacity = Integer.MAX_VALUE / stride;
            long rows = capacity + (long) extra;
            long length = rows * width;
            EditSession session = new EditSession(new ByteSource() {
                public long size() { return length; }

                public byte get(long index) { return index == length - 1 ? (byte) 0x5A : 0; }
            }, new MemoryClipboard());
            HexGrid grid = new HexGrid(session, width, () -> {
            });
            grid.setRowHeight(stride);
            JScrollPane pane = show(grid, 420, stride * 3 + 120);
            assertEquals(capacity, grid.getRowCount());
            assertEquals(stride, grid.getRowHeight());

            JScrollBar bar = pane.getVerticalScrollBar();
            assertNotEquals(DefaultBoundedRangeModel.class, bar.getModel().getClass());
            int limit = bar.getMaximum() - bar.getModel().getExtent();
            int maxY = Math.max(0, grid.getPreferredSize().height - pane.getViewport().getExtentSize().height);
            bar.setValue(limit);
            assertEquals(maxY, pane.getViewport().getViewPosition().y);
            assertEquals(0, grid.navigation().getSelectedIndex());
            long top = fileTop(grid, pane, width);

            int delta = 40_000;
            PixelScroll planned = PixelScroll.plan(delta, maxY, maxY, stride);
            assertEquals(1, planned.rows());
            assertEquals(maxY - (stride - delta), planned.viewY());
            bar.setValue(limit + delta);
            assertEquals(planned.rows() * width, grid.navigation().indexAt(0, 0));
            assertEquals(planned.viewY(), pane.getViewport().getViewPosition().y);
            assertEquals(top + delta, fileTop(grid, pane, width));
            assertEquals(0, grid.navigation().getSelectedIndex());

            int y = pane.getViewport().getViewPosition().y;
            bar.setValue(y - delta);
            assertEquals(top, fileTop(grid, pane, width));
            assertEquals(0, grid.navigation().getSelectedIndex());
            assertEquals(0, session.get(0));

            bar.setValue(0);
            bar.setValue(-stride);
            assertEquals(0, grid.navigation().indexAt(0, 0));
            assertEquals(0, pane.getViewport().getViewPosition().y);
            bar.setValue(-delta);
            assertEquals(0, grid.navigation().indexAt(0, 0));
            assertEquals(0, pane.getViewport().getViewPosition().y);

            long revealRow = rows - 2;
            grid.navigation().reveal(revealRow * width);
            assertEquals(rows - capacity - 1, grid.navigation().indexAt(0, 0) / width);
            bar.setValue(limit);
            long origin = grid.navigation().indexAt(0, 0);
            int overshoot = 2 * stride + 1_000;
            PixelScroll tooFar = PixelScroll.plan(overshoot, maxY, maxY, stride);
            assertNotEquals(maxY, tooFar.viewY());
            bar.setValue(limit + overshoot);
            assertEquals(origin + width, grid.navigation().indexAt(0, 0));
            assertEquals(maxY, pane.getViewport().getViewPosition().y);
            assertEquals(revealRow * width, grid.navigation().getSelectedIndex());

            long last = length - 1;
            grid.navigation().reveal(last);
            bar.setValue(limit);
            int pinned = pane.getViewport().getViewPosition().y;
            long endOrigin = grid.navigation().indexAt(0, 0);
            bar.setValue(limit + delta);
            assertEquals(endOrigin, grid.navigation().indexAt(0, 0));
            assertEquals(pinned, pane.getViewport().getViewPosition().y);
            assertEquals(last, grid.navigation().getSelectedIndex());
            assertEquals("5A", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
        });
    }

    @Test
    void detachingRestoresTheScrollbarRangeAndStopsBoundaryScrolling() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int stride = 100_000;
            long rows = Integer.MAX_VALUE / stride + 6L;
            EditSession session = new EditSession(new ByteSource() {
                public long size() { return rows; }

                public byte get(long index) { return 0; }
            }, new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 1, () -> {
            });
            grid.setRowHeight(stride);
            JScrollPane pane = show(grid, 420, stride * 3 + 120);
            pane.addNotify();
            JScrollBar bar = pane.getVerticalScrollBar();
            BoundedRangeModel boundary = bar.getModel();
            int limit = boundary.getMaximum() - boundary.getExtent();
            bar.setValue(limit);
            bar.setValue(limit + stride);
            assertEquals(1, grid.navigation().indexAt(0, 0));

            pane.removeNotify();
            BoundedRangeModel restored = bar.getModel();
            assertEquals(DefaultBoundedRangeModel.class, restored.getClass());
            assertEquals(boundary.getValue(), restored.getValue());
            assertEquals(boundary.getMinimum(), restored.getMinimum());
            assertEquals(boundary.getMaximum(), restored.getMaximum());
            assertEquals(boundary.getExtent(), restored.getExtent());
            bar.setValue(limit + stride);
            assertEquals(1, grid.navigation().indexAt(0, 0));
        });
    }

    @Test
    void queuedViewRestoreUsesTheReplacementViewportAndDetachesTheOldListener() throws Exception {
        try (EditSession session = new EditSession(ByteSource.of(new byte[24_000]), new MemoryClipboard())) {
            var replacement = new AtomicReference<JScrollPane>();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 80, () -> {
                });
                JScrollPane former = new JScrollPane();
                JViewport oldViewport = former.getViewport();
                int listenersWithoutGrid = oldViewport.getChangeListeners().length;
                former.setViewportView(grid);
                assertEquals(listenersWithoutGrid + 1, oldViewport.getChangeListeners().length);
                former.setSize(330, 210);
                former.doLayout();
                oldViewport.doLayout();
                grid.changeSelection(9, 12, false, false);
                var cell = grid.getCellRect(5, 8, true);
                oldViewport.setViewPosition(new Point(cell.x + 3, cell.y + 4));

                former.setVisible(false);
                grid.setRowHeight(grid.getRowHeight() + 12);
                former.setViewportView(null);
                assertEquals(listenersWithoutGrid, oldViewport.getChangeListeners().length);
                JScrollPane next = new JScrollPane();
                JViewport newViewport = next.getViewport();
                int newListenersWithoutGrid = newViewport.getChangeListeners().length;
                next.setViewportView(grid);
                assertEquals(newListenersWithoutGrid + 1, newViewport.getChangeListeners().length);
                next.setSize(330, 210);
                next.doLayout();
                newViewport.setViewPosition(new Point());
                replacement.set(next);
            });
            SwingUtilities.invokeAndWait(() -> {
                JViewport viewport = replacement.get().getViewport();
                HexGrid grid = (HexGrid) viewport.getView();
                var cell = grid.getCellRect(5, 8, true);
                assertEquals(new Point(cell.x + 3, cell.y + 4), viewport.getViewPosition());
                assertEquals(9 * 80 + 12, grid.navigation().getSelectedIndex());
            });
        }
    }

    @Test
    void hugePositionRoundTripAndRewrapKeepTheSameByte() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ByteSource huge = new ByteSource() {
                public long size() { return (long) Integer.MAX_VALUE * 80 + 3; }

                public byte get(long index) {
                    if (index == 0) return 0x11;
                    if (index == size() - 1) return 0x5A;
                    return 0;
                }
            };
            EditSession session = new EditSession(huge, new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 80, () -> {
            });
            long last = huge.size() - 1;
            grid.navigation().reveal(last);
            assertEquals(last, grid.navigation().getSelectedIndex());
            assertEquals(last, grid.navigation().indexAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals("5A", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, grid.getSelectedRow(), grid.getSelectedColumn()));

            press(grid, KeyStroke.getKeyStroke('F'));
            assertEquals("F_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(GridPalette.LIGHT.INPUT_BG(), paint(grid, grid.getSelectedRow(), grid.getSelectedColumn()));
            assertFalse(session.dirty());

            grid.navigation().reveal(0);
            assertEquals(0, grid.navigation().getSelectedIndex());
            assertEquals("11", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(0x5A, session.get(last));

            grid.navigation().reveal(last);
            assertEquals(last, grid.navigation().getSelectedIndex());
            assertEquals("5A", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, grid.getSelectedRow(), grid.getSelectedColumn()));

            grid.geometry().rewrap(3000);
            assertEquals(last, grid.navigation().getSelectedIndex());
            assertEquals("5A", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, grid.getSelectedRow(), grid.getSelectedColumn()));
            grid.geometry().rewrap(80);
            assertEquals(last, grid.navigation().getSelectedIndex());
            assertEquals(0x5A, session.get(last));
            assertFalse(session.dirty());
        });
    }

    @Test
    void rewrapDropsAPendingNibbleAndKeepsSelectionColor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = new byte[20];
            data[5] = 0x3C;
            data[6] = (byte) 0xFF;
            EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 8, () -> {
            });
            grid.navigation().reveal(5);
            for (int width : new int[] { 3000, 10001, 4, 8 }) {
                grid.geometry().rewrap(width);
                assertEquals(5, grid.navigation().getSelectedIndex(), "width " + width);
                int row = grid.getSelectedRow();
                int col = grid.getSelectedColumn();
                assertEquals("3C", grid.getValueAt(row, col));
                assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, row, col));
                assertEquals(GridPalette.LIGHT.FF_BG(), paint(grid, 6 / width, 6 % width));
            }
            press(grid, KeyStroke.getKeyStroke('A'));
            assertEquals("A_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(GridPalette.LIGHT.INPUT_BG(), paint(grid, grid.getSelectedRow(), grid.getSelectedColumn()));
            grid.geometry().rewrap(16);
            assertEquals(5, grid.navigation().getSelectedIndex());
            assertEquals("3C", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(0x3C, session.get(5));
            assertFalse(session.dirty());
            assertEquals((byte) 0xFF, session.get(6));
        });
    }

    @Test
    void selectionAndPendingNibbleKeepTheColorOrder() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = { 0x00, (byte) 0xFF, 0x11, 0x22, 0x33 };
            EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard());
            session.overwrite(2, (byte) 0x44);
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.changeSelection(1, 3, false, false);
            assertEquals(GridPalette.LIGHT.FF_BG(), paint(grid, 0, 1));
            assertEquals(GridPalette.LIGHT.CHANGED_BG(), paint(grid, 0, 2));
            assertEquals(GridPalette.LIGHT.EMPTY_BG(), paint(grid, 1, 1));
            Component zero = renderer(grid, 0, 0);
            assertEquals(grid.getBackground(), zero.getBackground());
            assertEquals(GridPalette.LIGHT.ZERO_INK(), GridPalette.LIGHT.hexInk("00", zero.getForeground()));

            grid.changeSelection(0, 1, false, false);
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 0, 1));
            assertNotEquals(GridPalette.LIGHT.FF_BG(), paint(grid, 0, 1));

            grid.changeSelection(0, 2, false, false);
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 0, 2));
            assertNotEquals(GridPalette.LIGHT.CHANGED_BG(), paint(grid, 0, 2));
            grid.changeSelection(1, 1, false, false);
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 1, 1));
            assertNotEquals(GridPalette.LIGHT.EMPTY_BG(), paint(grid, 1, 1));

            grid.changeSelection(0, 0, false, false);
            press(grid, KeyStroke.getKeyStroke('4'));
            Component editing = renderer(grid, 0, 0);
            assertEquals("4_", grid.getValueAt(0, 0));
            assertEquals(GridPalette.LIGHT.INPUT_BG(), editing.getBackground());
            assertNotEquals(GridPalette.LIGHT.SELECT_BG(), editing.getBackground());
            assertNotEquals(GridPalette.LIGHT.ZERO_INK(), editing.getForeground());
            assertNotEquals(grid.getForeground(), editing.getForeground());
            assertEquals(GridPalette.LIGHT.ZERO_INK(), GridPalette.LIGHT.hexInk("00", editing.getForeground()));
            assertNotEquals(GridPalette.LIGHT.ZERO_INK(), GridPalette.LIGHT.hexInk("4_", editing.getForeground()));
            assertNull(((JComponent) editing).getToolTipText());

            press(grid, KeyStroke.getKeyStroke("ESCAPE"));
            assertEquals("00", grid.getValueAt(0, 0));
            assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 0, 0));
            assertEquals(0, session.get(0));
            assertEquals((byte) 0x44, session.get(2));
        });
    }

    private static long fileTop(HexGrid grid, JScrollPane pane, int width) {
        return grid.navigation().indexAt(0, 0) / width * (long) grid.getRowHeight()
                + pane.getViewport().getViewPosition().y;
    }

    private static Color paint(HexGrid grid, int row, int col) {
        return renderer(grid, row, col).getBackground();
    }

    private static Component renderer(HexGrid grid, int row, int col) {
        return grid.prepareRenderer(grid.getCellRenderer(row, col), row, col);
    }

    private static JScrollPane show(HexGrid grid, int width, int height) {
        JScrollPane pane = new JScrollPane(grid);
        pane.setSize(width, height);
        pane.doLayout();
        return pane;
    }

    private static void press(HexGrid grid, KeyStroke key) {
        for (int condition : new int[] { JComponent.WHEN_FOCUSED, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT }) {
            Object binding = grid.getInputMap(condition).get(key);
            if (binding != null) {
                var action = grid.getActionMap().get(binding);
                assertNotNull(action, binding.toString());
                action.actionPerformed(new ActionEvent(grid, 0, ""));
                return;
            }
        }
        fail("unbound " + key);
    }
}
