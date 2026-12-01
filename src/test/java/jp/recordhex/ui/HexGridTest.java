package jp.recordhex.ui;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.HexFormat;
import javax.swing.*;
import jp.recordhex.core.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HexGridTest {
    private static void press(HexGrid grid, KeyStroke key) {
        for (int condition : new int[] {JComponent.WHEN_FOCUSED, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT}) {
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

    @Test void rectangleSelectionCopiesAndPastesFromTopLeft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = {0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77};
            Clipboard clipboard = new Clipboard("test");
            EditSession session = new EditSession(ByteSource.of(data), clipboard);
            var notices = new ArrayList<PasteResult>();
            HexGrid grid = new HexGrid(session, 4, () -> {});
            grid.setNotice(notices::add);
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            assertTrue(grid.getCellSelectionEnabled());
            assertEquals(ListSelectionModel.SINGLE_INTERVAL_SELECTION, grid.getSelectionModel().getSelectionMode());
            assertEquals(ListSelectionModel.SINGLE_INTERVAL_SELECTION,
                    grid.getColumnModel().getSelectionModel().getSelectionMode());

            // Drag calls changeSelection(anchor) then changeSelection(lead, extend=true).
            // Delivering the MouseEvent itself asks the headless toolkit for the menu shortcut and throws.
            grid.changeSelection(0, 1, false, false);
            grid.changeSelection(1, 2, false, true);
            assertTrue(grid.isCellSelected(0, 1) && grid.isCellSelected(1, 2));
            assertFalse(grid.isCellSelected(0, 0) || grid.isCellSelected(1, 3));
            grid.copy();
            assertEquals("11\t22\n55\t66", text(clipboard));

            clipboard.setContents(new StringSelection("AA\tBB\tGG"), null);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            grid.paste();
            assertEquals("1行3列の値が不正です: GG", notices.get(0).message());
            assertArrayEquals(data, bytes(session));
            assertFalse(session.dirty());
            assertNotEquals("4_", grid.getValueAt(1, 2));

            notices.clear();
            clipboard.setContents(new StringSelection("aa\tBb\nCc\t"), null);
            press(grid, KeyStroke.getKeyStroke("ctrl V"));
            assertTrue(notices.isEmpty());
            assertEquals((byte) 0xaa, session.get(1));
            assertEquals((byte) 0xbb, session.get(2));
            assertEquals((byte) 0xcc, session.get(5));
            assertEquals((byte) 0x66, session.get(6));
            assertFalse(session.changed(6));
            grid.history(false);
            assertArrayEquals(data, bytes(session));
            assertEquals(-1L, session.undo());

            grid.changeSelection(0, 0, false, false);
            press(grid, KeyStroke.getKeyStroke("shift DOWN"));
            press(grid, KeyStroke.getKeyStroke("shift RIGHT"));
            grid.copy();
            assertEquals("00\t11\n44\t55", text(clipboard));

            grid.changeSelection(1, 2, false, false);
            grid.changeSelection(0, 1, false, true);
            clipboard.setContents(new StringSelection("0A\t0B\r\n0C\t0D\r\n"), null);
            grid.paste();
            assertEquals((byte) 0x0a, session.get(1));
            assertEquals((byte) 0x0b, session.get(2));
            assertEquals((byte) 0x0c, session.get(5));
            assertEquals((byte) 0x0d, session.get(6));
            assertEquals(0, session.get(0));
            grid.history(false);
            assertArrayEquals(data, bytes(session));
        });
    }

    @Test void pasteFromGridTrimsOnlyPastTheRecordAndKeepsFarBytes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ByteSource huge = new ByteSource() {
                public long size() { return (long) Integer.MAX_VALUE * 80 + 3; }
                public byte get(long index) { return (byte) index; }
            };
            Clipboard clipboard = new Clipboard("test");
            EditSession session = new EditSession(huge, clipboard);
            var notices = new ArrayList<PasteResult>();
            HexGrid grid = new HexGrid(session, 4, () -> {});
            grid.setNotice(notices::add);
            long last = huge.size() - 1;
            grid.reveal(last);
            grid.copy();
            assertEquals(HexFormat.of().withUpperCase().toHexDigits((byte) last), text(clipboard));

            grid.rewrap(4);
            grid.reveal(2);
            clipboard.setContents(new StringSelection("AB\tCD\tEF"), null);
            grid.paste();
            assertEquals("レコードの右端を超えた部分を切り捨てました。", notices.get(0).message());
            assertEquals((byte) 0xab, session.get(2));
            assertEquals((byte) 0xcd, session.get(3));
            assertEquals((byte) 4, session.get(4));
            grid.history(false);
            assertEquals((byte) 2, session.get(2));
            assertEquals((byte) 3, session.get(3));
            assertEquals(-1L, session.undo());
        });
    }

    private static String text(Clipboard clipboard) {
        try {
            return (String) clipboard.getData(DataFlavor.stringFlavor);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static byte[] bytes(EditSession session) {
        byte[] out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++) out[i] = session.get(i);
        return out;
    }
}
