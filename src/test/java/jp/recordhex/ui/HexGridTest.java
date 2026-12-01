package jp.recordhex.ui;

import java.awt.Color;
import java.awt.Component;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.MouseWheelEvent;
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

    @Test void wheelInsideAFittingFileMovesTheViewportByOneRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[64]), new Clipboard("test"));
            HexGrid grid = new HexGrid(session, 8, () -> {});
            JScrollPane pane = show(grid, 320, grid.getRowHeight() * 3 + 80);
            int stride = grid.getRowHeight();
            int y = pane.getViewport().getViewPosition().y;
            wheel(grid, 1);
            assertEquals(y + stride, pane.getViewport().getViewPosition().y);
            assertEquals(0, grid.indexAt(0, 0));
            wheel(grid, -1);
            assertEquals(y, pane.getViewport().getViewPosition().y);
            assertEquals(0, grid.selectedIndex());
            grid.dispatchEvent(new MouseWheelEvent(grid, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                    java.awt.event.InputEvent.SHIFT_DOWN_MASK, 4, 4, 4, 4, 0, false,
                    MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1));
            assertEquals(0, grid.indexAt(0, 0));
            assertEquals(y, pane.getViewport().getViewPosition().y);
        });
    }

    @Test void emptyFileIgnoresWheelAndScrollbar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = new HexGrid(new EditSession(ByteSource.of(new byte[0]), new Clipboard("test")), 1, () -> {});
            JScrollPane pane = show(grid, 200, 160);
            wheel(grid, 1);
            pane.getVerticalScrollBar().setValue(100);
            assertEquals(0, grid.getRowCount());
            assertEquals(-1, grid.selectedIndex());
        });
    }

    @Test void wheelScrollbarAndKeysCrossThePixelBoundaryWithoutSkippingRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int width : new int[]{1, 3000, 10001}) {
                for (int stride : new int[]{20_000, 56_000}) crossBoundary(width, stride);
            }
        });
    }

    private static void crossBoundary(int width, int stride) {
        int cap = Integer.MAX_VALUE / stride;
        long fileRows = cap + 30L;
        int tail = width == 1 ? width : Math.min(17, width - 1);
        long length = (fileRows - 1) * width + tail;
        long past = (long) cap * width;
        Clipboard clipboard = new Clipboard("test");
        EditSession session = new EditSession(new ByteSource() {
            public long size() { return length; }
            public byte get(long index) { return index == past ? (byte) 0x41 : 0; }
        }, clipboard);
        HexGrid grid = new HexGrid(session, width, () -> {});
        grid.setRowHeight(stride);
        JScrollPane pane = show(grid, 420, stride * 3 + 120);
        assertEquals(cap, grid.getRowCount());
        assertTrue(grid.getPreferredSize().height > 0);
        assertEquals((long) grid.getRowCount() * grid.getRowHeight(), grid.getPreferredSize().height);
        assertTrue((long) grid.getRowCount() * grid.getRowHeight() <= Integer.MAX_VALUE);

        long rowStart = past - width;
        grid.reveal(rowStart);
        assertEquals(rowStart, grid.selectedIndex());
        assertEquals(0, grid.indexAt(0, 0));
        press(grid, KeyStroke.getKeyStroke("DOWN"));
        assertEquals(past, grid.selectedIndex());
        assertEquals(width, grid.indexAt(0, 0));
        assertEquals(past, grid.indexAt(grid.getRowCount() - 1, 0));
        assertEquals(grid.indexAt(0, 0) + width, grid.indexAt(1, 0));
        press(grid, KeyStroke.getKeyStroke("DOWN"));
        assertEquals(past + width, grid.selectedIndex());
        press(grid, KeyStroke.getKeyStroke("UP"));
        press(grid, KeyStroke.getKeyStroke("UP"));
        assertEquals(rowStart, grid.selectedIndex());
        assertEquals(2L * width, grid.indexAt(0, 0));
        assertEquals(grid.indexAt(0, 0) + width, grid.indexAt(1, 0));

        long last = length - 1;
        grid.reveal(last);
        assertEquals(last, grid.selectedIndex());
        assertEquals(last, grid.indexAt(grid.getSelectedRow(), tail - 1));
        if (tail < width) assertEquals(-1, grid.indexAt(grid.getSelectedRow(), tail));
        grid.reveal(rowStart);

        int row = grid.getSelectedRow();
        grid.changeSelection(row, width - 1, false, false);
        assertEquals(rowStart + width - 1, grid.selectedIndex());
        grid.changeSelection(row, 0, false, false);
        assertEquals(rowStart, grid.selectedIndex());

        grid.reveal(0);
        int visible = Math.max(1, pane.getViewport().getExtentSize().height / grid.getRowHeight());
        press(grid, KeyStroke.getKeyStroke("PAGE_DOWN"));
        assertEquals((long) visible * width, grid.selectedIndex());
        press(grid, KeyStroke.getKeyStroke("PAGE_UP"));
        assertEquals(0, grid.selectedIndex());

        JScrollBar bar = pane.getVerticalScrollBar();
        bar.setValue(0);
        int limit = bar.getMaximum() - bar.getModel().getExtent();
        int y = pane.getViewport().getViewPosition().y;
        wheel(grid, 1);
        assertEquals(0, grid.indexAt(0, 0));
        assertEquals(y + stride, pane.getViewport().getViewPosition().y);
        bar.setValue(limit);
        assertEquals(0, grid.indexAt(0, 0));
        long shown = shownRow(grid, pane, width);
        arrow(bar, 1);
        arrow(bar, -1);
        assertEquals(shown, shownRow(grid, pane, width));
        for (int guard = 0; grid.indexAt(0, 0) > 0; guard++) {
            assertTrue(guard < 5);
            bar.setValue(0);
            assertTrue(bar.getUnitIncrement(-1) > 0);
            long origin = grid.indexAt(0, 0);
            arrow(bar, -1);
            assertTrue(grid.indexAt(0, 0) < origin);
        }
        bar.setValue(0);
        arrow(bar, -1);
        assertEquals(0, grid.indexAt(0, 0));

        bar.setValue(limit);
        long top = grid.indexAt(0, 0);
        wheel(grid, 1);
        assertEquals(top + width, grid.indexAt(0, 0));
        bar.setValue(0);
        assertEquals(top + width, grid.indexAt(0, 0));
        wheel(grid, -1);
        assertEquals(top, grid.indexAt(0, 0));
        bar.setValue(limit);
        var block = new MouseWheelEvent(grid, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                0, 4, 4, 4, 4, 0, false, MouseWheelEvent.WHEEL_BLOCK_SCROLL, 1, 1);
        grid.dispatchEvent(block);
        assertEquals(top + (long) visible * width, grid.indexAt(0, 0));
        bar.setValue(0);
        block = new MouseWheelEvent(grid, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                0, 4, 4, 4, 4, 0, false, MouseWheelEvent.WHEEL_BLOCK_SCROLL, 1, -1);
        grid.dispatchEvent(block);
        assertEquals(top, grid.indexAt(0, 0));

        grid.reveal(past);
        assertEquals("A", grid.previewAt(grid.getSelectedRow(), grid.getSelectedColumn()));
        assertEquals("41", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
        press(grid, KeyStroke.getKeyStroke('F'));
        press(grid, KeyStroke.getKeyStroke('F'));
        assertEquals(past + 1, grid.selectedIndex());
        assertEquals((byte) 0xFF, session.get(past));
        assertEquals(0, session.get(past + 1));
        grid.history(false);
        assertEquals(past, grid.selectedIndex());
        assertEquals((byte) 0x41, session.get(past));
        clipboard.setContents(new StringSelection("AB"), null);
        grid.paste();
        assertEquals((byte) 0xAB, session.get(past));
        assertEquals(past, grid.selectedIndex());
        assertEquals(0, session.get(Math.min(length - 1, past + 1)));
        grid.history(false);
        assertEquals((byte) 0x41, session.get(past));

        grid.setCharset(StandardCharsets.UTF_8);
        assertEquals(past, grid.selectedIndex());
        grid.setRowHeight(stride + 8);
        assertEquals(past, grid.selectedIndex());
        grid.rewrap(width == 1 ? 8 : 4);
        assertEquals(past, grid.selectedIndex());
    }

    private static JScrollPane show(HexGrid grid, int width, int height) {
        JScrollPane pane = new JScrollPane(grid);
        pane.setSize(width, height);
        pane.doLayout();
        return pane;
    }

    private static long shownRow(HexGrid grid, JScrollPane pane, int width) {
        int y = pane.getViewport().getViewPosition().y;
        return grid.indexAt(0, 0) / width + (long) y / grid.getRowHeight();
    }

    /** Scrollbar arrow: positive direction is down, matching {@link JScrollBar#getUnitIncrement(int)}. */
    private static void arrow(JScrollBar bar, int direction) {
        bar.setValue(bar.getValue() + direction * bar.getUnitIncrement(direction));
    }

    private static void wheel(HexGrid grid, int rotation) {
        grid.dispatchEvent(new MouseWheelEvent(grid, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                0, 4, 4, 4, 4, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, rotation));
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
