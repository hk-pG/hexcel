package jp.recordhex.ui;

import java.awt.datatransfer.Clipboard;
import java.awt.event.ActionEvent;
import javax.swing.*;
import jp.recordhex.core.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HexGridTest {
    private static void press(HexGrid grid, KeyStroke key) {
        Object binding = grid.getInputMap().get(key);
        grid.getActionMap().get(binding).actionPerformed(new ActionEvent(grid, 0, ""));
    }

    @Test void squareCellsKeepGridLinesAcrossSelectionInputAndRewrap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[8]), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, () -> {});
            assertEquals(new JTable().getFont(), grid.getFont());
            for (int width : new int[]{4, 3}) {
                grid.rewrap(width);
                grid.setSize(grid.getPreferredSize());
                grid.doLayout();
                for (int col = 0; col < width; col++) {
                    assertEquals(grid.getRowHeight(), grid.getCellRect(0, col, true).width);
                }
                grid.reveal(0);
                press(grid, KeyStroke.getKeyStroke('4'));
                var image = new java.awt.image.BufferedImage(grid.getWidth(), grid.getHeight(),
                        java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try {
                    grid.paint(graphics);
                } finally {
                    graphics.dispose();
                }
                var cell = grid.getCellRect(0, 0, true);
                assertEquals(grid.getGridColor().getRGB(), image.getRGB(cell.width - 1, cell.height / 2));
                assertEquals(grid.getGridColor().getRGB(), image.getRGB(cell.width / 2, cell.height - 1));
            }
        });
    }

    @Test void twoDigitsCommitAndAdvanceAcrossRecordBoundary() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[5]), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, () -> {});
            grid.reveal(3);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 3));
            assertFalse(session.dirty());
            press(grid, KeyStroke.getKeyStroke('a'));
            assertEquals(4, grid.selectedIndex());
            assertEquals(0x4a, session.get(3));
            grid.history(false);
            assertEquals(3, grid.selectedIndex());
            assertFalse(session.dirty());
            grid.history(true);
            assertEquals(0x4a, session.get(3));
            press(grid, KeyStroke.getKeyStroke('9'));
            grid.changeSelection(1, 2, false, false);
            press(grid, KeyStroke.getKeyStroke('f'));
            assertEquals("", grid.getValueAt(1, 2));
            assertEquals("4A", grid.getValueAt(0, 3));
        });
    }

    @Test void tableTargetsSameLogicalByteAfterWindowMovesAndRewrap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ByteSource huge = new ByteSource() {
                public long size() { return (long) Integer.MAX_VALUE * 80 + 3; }
                public byte get(long index) { return (byte) index; }
            };
            EditSession session = new EditSession(huge, new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 80, () -> {});
            long last = huge.size() - 1;
            grid.reveal(last);
            assertEquals(last, grid.selectedIndex());
            assertEquals(last, grid.indexAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            press(grid, KeyStroke.getKeyStroke('F'));
            press(grid, KeyStroke.getKeyStroke('F'));
            grid.reveal(0);
            grid.history(false);
            assertEquals(last, grid.selectedIndex());
            assertEquals((byte) last, session.get(last));
            grid.rewrap(3000);
            assertEquals(last, grid.selectedIndex());
            press(grid, KeyStroke.getKeyStroke("UP"));
            assertEquals(last - 3000, grid.selectedIndex());
        });
    }
}
