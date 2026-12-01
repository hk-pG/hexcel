package jp.recordhex.ui;

import java.awt.Color;
import java.awt.Component;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputMethodEvent;
import java.awt.font.TextHitInfo;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.AttributedString;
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

    @Test void twoLineCellsKeepGridLinesAcrossSelectionInputAndRewrap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[8]), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, () -> {});
            assertEquals(new JTable().getFont(), grid.getFont());
            var metrics = grid.getFontMetrics(grid.getFont());
            for (int width : new int[]{4, 3}) {
                grid.rewrap(width);
                grid.setSize(grid.getPreferredSize());
                grid.doLayout();
                assertTrue(grid.getRowHeight() >= metrics.getHeight() * 2);
                int column = grid.getCellRect(0, 0, true).width;
                for (int col = 0; col < width; col++) {
                    assertEquals(column, grid.getCellRect(0, col, true).width);
                    assertTrue(grid.getRowHeight() > grid.getCellRect(0, col, true).width);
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

    @Test void saveDiscardsUncommittedHexDigit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[] {0, 1}), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 2, () -> {});
            grid.reveal(0);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 0));
            grid.prepareSave();
            assertEquals("00", grid.getValueAt(0, 0));
            assertEquals(0, session.get(0));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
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

    @Test void previewShowsLeadCharacterBlankContinuationAndStopsAtRecordEnd() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Charset ms932 = Charset.forName("MS932");
            byte[] split = {0x41, 0x41, 0x41, (byte) 0x82, (byte) 0xA0, 0x42, 0x00};
            EditSession session = new EditSession(ByteSource.of(split), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, ms932, () -> {});
            assertEquals(ms932, grid.charset());
            assertEquals("A", grid.previewAt(0, 0));
            assertEquals("\uFFFD", grid.previewAt(0, 3));
            assertEquals("82", grid.getValueAt(0, 3));
            assertEquals("\uFFFD", grid.previewAt(1, 0));
            assertEquals("A0", grid.getValueAt(1, 0));
            assertEquals("B", grid.previewAt(1, 1));
            assertEquals("\u0000", grid.previewAt(1, 2));
            assertEquals("", grid.previewAt(1, 3));
            assertEquals("", grid.getValueAt(1, 3));

            grid.rewrap(8);
            assertEquals("あ", grid.previewAt(0, 3));
            assertEquals("", grid.previewAt(0, 4));
            assertEquals("B", grid.previewAt(0, 5));
        });
    }

    @Test void utf8FourByteCharacterAndIsolatedByteStayOnTheirColumns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = {
                    (byte) 0xF0, (byte) 0xA0, (byte) 0xAE, (byte) 0xB7,
                    0x41, (byte) 0x80, 0x42, 0x20
            };
            EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 8, StandardCharsets.UTF_8, () -> {});
            String ext = new String(Character.toChars(0x20BB7));
            assertEquals(ext, grid.previewAt(0, 0));
            assertEquals("", grid.previewAt(0, 1));
            assertEquals("", grid.previewAt(0, 2));
            assertEquals("", grid.previewAt(0, 3));
            assertEquals("A", grid.previewAt(0, 4));
            assertEquals("\uFFFD", grid.previewAt(0, 5));
            assertEquals("80", grid.getValueAt(0, 5));
            assertEquals("B", grid.previewAt(0, 6));
            assertEquals(" ", grid.previewAt(0, 7));

            grid.reveal(1);
            press(grid, KeyStroke.getKeyStroke('F'));
            press(grid, KeyStroke.getKeyStroke('F'));
            assertEquals((byte) 0xFF, session.get(1));
            assertEquals((byte) 0xF0, session.get(0));
            assertEquals("\uFFFD", grid.previewAt(0, 0));
            assertEquals("FF", grid.getValueAt(0, 1));
            grid.history(false);
            assertEquals(ext, grid.previewAt(0, 0));
            assertEquals("", grid.previewAt(0, 1));
        });
    }

    @Test void imeCommitOverwritesInOneStepAndStopsAtRecordOrFileEnd() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = {0, 1, 2, 3, 4, 5, 6, 7};
            EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"));
            int[] changes = {0};
            HexGrid grid = new HexGrid(session, 4, () -> changes[0]++);
            grid.reveal(0);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 0));
            commitIme(grid, "あ");
            assertNotEquals("4_", grid.getValueAt(0, 0));
            assertEquals((byte) 0x82, session.get(0));
            assertEquals((byte) 0xA0, session.get(1));
            assertEquals(2, session.get(2));
            assertEquals(2, grid.selectedIndex());
            assertEquals(1, changes[0]);
            grid.history(false);
            assertArrayEquals(data, bytes(session));
            assertEquals(0, grid.selectedIndex());
            assertEquals(-1L, session.undo());

            grid.reveal(3);
            commitIme(grid, "あ");
            assertArrayEquals(data, bytes(session));
            assertFalse(session.dirty());
            assertEquals(3, grid.selectedIndex());
            assertEquals(-1L, session.undo());

            grid.reveal(0);
            commitIme(grid, "あ" + new String(Character.toChars(0x1F600)));
            assertArrayEquals(data, bytes(session));
            assertEquals(-1L, session.undo());

            grid.setCharset(StandardCharsets.UTF_8);
            assertEquals(0, grid.selectedIndex());
            commitIme(grid, new String(Character.toChars(0x20BB7)));
            assertEquals(4, grid.selectedIndex());
            assertEquals((byte) 0xF0, session.get(0));
            assertEquals((byte) 0xB7, session.get(3));
            assertEquals(4, session.get(4));
            grid.history(false);
            assertArrayEquals(data, bytes(session));
            assertEquals(-1L, session.undo());

            byte[] tail = {0, 1, 2, 3, 4};
            EditSession shortFile = new EditSession(ByteSource.of(tail), new Clipboard("test"));
            HexGrid tailGrid = new HexGrid(shortFile, 8, () -> {});
            tailGrid.reveal(4);
            commitIme(tailGrid, "あ");
            assertArrayEquals(tail, bytes(shortFile));
            assertEquals(4, tailGrid.selectedIndex());
            tailGrid.reveal(3);
            commitIme(tailGrid, "あ");
            assertEquals((byte) 0x82, shortFile.get(3));
            assertEquals((byte) 0xA0, shortFile.get(4));
            assertEquals(4, tailGrid.selectedIndex());
        });
    }

    @Test void imeCompositionCancelsWithoutACommandAndCharsetKeepsTheByte() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = {0, 1, 2, 3, 4, 5, 6, 7};
            EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, () -> {});
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.reveal(5);
            press(grid, KeyStroke.getKeyStroke('4'));
            composeIme(grid, "あ");
            assertEquals("あ", grid.composition());
            assertEquals("05", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertFalse(session.dirty());
            var caret = grid.characterCaret();
            var cell = grid.getCellRect(grid.getSelectedRow(), grid.getSelectedColumn(), false);
            assertEquals(cell.y, caret.y);
            assertTrue(caret.x >= cell.x);
            assertTrue(caret.height <= Math.max(1, cell.height / 2));
            assertEquals(caret, grid.getInputMethodRequests().getTextLocation(null));

            press(grid, KeyStroke.getKeyStroke("ESCAPE"));
            assertEquals("", grid.composition());
            assertArrayEquals(data, bytes(session));
            assertNotEquals("4_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(-1L, session.undo());

            grid.reveal(1);
            composeIme(grid, "あ");
            press(grid, KeyStroke.getKeyStroke("DOWN"));
            assertEquals("", grid.composition());
            assertArrayEquals(data, bytes(session));

            grid.reveal(2);
            composeIme(grid, "い");
            grid.lostFocus();
            assertEquals("", grid.composition());
            assertEquals(2, session.get(2));

            grid.reveal(2);
            composeIme(grid, "う");
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("", grid.composition());
            assertEquals("4_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertFalse(session.dirty());
            press(grid, KeyStroke.getKeyStroke("ESCAPE"));

            grid.reveal(6);
            long index = grid.selectedIndex();
            grid.setCharset(StandardCharsets.UTF_8);
            assertEquals(index, grid.selectedIndex());
            assertEquals(StandardCharsets.UTF_8, grid.charset());
            assertFalse(session.dirty());
            grid.setCharset(Charset.forName("MS932"));
            assertEquals(index, grid.selectedIndex());
            press(grid, KeyStroke.getKeyStroke('A'));
            grid.setCharset(StandardCharsets.UTF_8);
            assertEquals("A_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(index, grid.selectedIndex());
            assertFalse(session.dirty());
        });
    }

    @Test void identicalImeCommitAdvancesWithoutHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = {(byte) 0x82, (byte) 0xA0, 0x41, 0x00};
            EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, () -> {});
            grid.reveal(0);
            commitIme(grid, "あ");
            assertFalse(session.dirty());
            assertEquals(2, grid.selectedIndex());
            assertEquals(-1L, session.undo());
            assertEquals("A", grid.previewAt(0, 2));
        });
    }

    @Test void partialRowInsertColorsOnlyNewBytesAndUndoesOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = {0x11, 0x22, 0x33, 0x44, 0x55, 0x66};
            EditSession session = new EditSession(ByteSource.of(initial), new Clipboard("test"));
            int[] updates = {0};
            HexGrid grid = new HexGrid(session, 4, () -> updates[0]++);
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.reveal(4);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(1, 0));
            assertFalse(session.dirty());
            grid.insertRecord();
            assertEquals(1, updates[0]);
            assertEquals(12, session.size());
            assertEquals(3, grid.getRowCount());
            assertEquals(8, grid.selectedIndex());
            assertArrayEquals(new byte[] {
                    0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20
            }, bytes(session));
            assertEquals("55", grid.getValueAt(1, 0));
            assertEquals("20", grid.getValueAt(1, 2));
            assertEquals("20", grid.getValueAt(2, 1));
            assertFalse(grid.isCellSelected(1, 0));
            assertFalse(grid.isCellSelected(1, 2));
            assertEquals(grid.getBackground(), background(grid, 1, 0));
            assertEquals(new Color(198, 237, 212), background(grid, 1, 2));
            assertEquals(new Color(198, 237, 212), background(grid, 2, 1));
            for (int i = 0; i < 6; i++) assertFalse(session.changed(i));
            for (int i = 6; i < 12; i++) assertTrue(session.changed(i));
            grid.history(false);
            assertEquals(2, grid.getRowCount());
            assertEquals(5, grid.selectedIndex());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
            grid.history(true);
            assertEquals(8, grid.selectedIndex());
            assertEquals(0x20, session.get(6));
        });
    }

    @Test void insertUsesTheCurrentWidthAndRewrapDoesNotTouchTheUnsavedFlag() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = {0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88};
            EditSession session = new EditSession(ByteSource.of(initial), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, () -> {});
            grid.setSize(grid.getPreferredSize());
            assertFalse(session.dirty());
            grid.rewrap(8);
            assertFalse(session.dirty());
            assertArrayEquals(initial, bytes(session));
            grid.rewrap(4);
            grid.reveal(0);
            grid.insertRecord();
            assertEquals(12, session.size());
            assertArrayEquals(new byte[] {
                    0x11, 0x22, 0x33, 0x44, 0x20, 0x20, 0x20, 0x20, 0x55, 0x66, 0x77, (byte) 0x88
            }, bytes(session));
            assertFalse(grid.isCellSelected(2, 0));
            assertEquals(grid.getBackground(), background(grid, 2, 0));
            assertEquals(0x55, session.get(8));
            assertFalse(session.changed(8));
            assertTrue(session.changed(4));
            byte[] inserted = bytes(session);
            boolean[] changed = new boolean[inserted.length];
            for (int i = 0; i < changed.length; i++) changed[i] = session.changed(i);
            grid.rewrap(3);
            assertTrue(session.dirty());
            assertArrayEquals(inserted, bytes(session));
            for (int i = 0; i < changed.length; i++) assertEquals(changed[i], session.changed(i));
            grid.reveal(0);
            grid.clearSelection();
            grid.insertRecord();
            assertArrayEquals(inserted, bytes(session));
            grid.rewrap(3);
            grid.reveal(0);
            grid.insertRecord();
            assertEquals(15, session.size());
            assertEquals(0x20, session.get(3));
            assertEquals(0x11, session.get(0));
            assertEquals(0x55, session.get(11));
            assertFalse(session.changed(11));
        });
    }

    @Test void emptyFileInsertsTheFirstRowFromTheGrid() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[0]), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 4, () -> {});
            assertEquals(0, grid.getRowCount());
            grid.insertRecord();
            assertEquals(1, grid.getRowCount());
            assertEquals(0, grid.selectedIndex());
            assertEquals(4, session.size());
            for (int i = 0; i < 4; i++) {
                assertEquals(0x20, session.get(i));
                assertTrue(session.changed(i));
            }
            grid.insertRecord();
            assertEquals(8, session.size());
            assertEquals(4, grid.selectedIndex());
            grid.history(false);
            grid.history(false);
            assertEquals(0, session.size());
            assertEquals(0, grid.getRowCount());
            assertFalse(session.dirty());
            grid.history(true);
            assertEquals(4, session.size());
            assertEquals(0, grid.selectedIndex());
            grid.history(true);
            assertEquals(8, session.size());
            assertEquals(4, grid.selectedIndex());
        });
    }

    private static Color background(HexGrid grid, int row, int col) {
        Component component = grid.prepareRenderer(grid.getCellRenderer(row, col), row, col);
        return component.getBackground();
    }

    private static void commitIme(HexGrid grid, String text) {
        var event = new InputMethodEvent(grid, InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                new AttributedString(text).getIterator(), text.length(), null, null);
        grid.dispatchEvent(event);
    }

    private static void composeIme(HexGrid grid, String text) {
        var event = new InputMethodEvent(grid, InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                new AttributedString(text).getIterator(), 0,
                TextHitInfo.leading(text.length()), TextHitInfo.leading(0));
        grid.dispatchEvent(event);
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
