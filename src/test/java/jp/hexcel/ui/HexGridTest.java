package jp.hexcel.ui;

import java.awt.Color;
import java.awt.Point;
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
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;
import jp.hexcel.core.*;
import jp.hexcel.core.edit.*;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HexGridTest {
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

    @Test
    void previewToggleKeepsTheLogicalByteAndHexOnlyCellsSquare() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var session = new EditSession(ByteSource.of(new byte[9]), new MemoryClipboard());
            var grid = new HexGrid(session, 4, () -> {
            });
            grid.navigation().reveal(5);
            grid.setPreviewVisible(false);
            assertEquals(5, grid.navigation().getSelectedIndex());
            grid.geometry().rewrap(3);
            assertEquals(grid.getRowHeight(), grid.getCellRect(0, 0, true).width);
            commitIme(grid, "A");
            assertFalse(session.dirty());
            press(grid, KeyStroke.getKeyStroke('4'));
            press(grid, KeyStroke.getKeyStroke('2'));
            grid.setPreviewVisible(true);
            assertEquals(6, grid.navigation().getSelectedIndex());
            assertEquals("B", grid.previewAt(1, 2));
            grid.edits().history(false);
            assertFalse(session.dirty());
        });
    }

    @Test
    void twoLineCellsKeepGridLinesAcrossSelectionInputAndRewrap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[8]), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            assertEquals(new JTable().getFont(), grid.getFont());
            var metrics = grid.getFontMetrics(grid.getFont());
            for (int width : new int[] { 4, 3 }) {
                grid.geometry().rewrap(width);
                grid.setSize(grid.getPreferredSize());
                grid.doLayout();
                assertTrue(grid.getRowHeight() >= metrics.getHeight() * 2);
                int column = grid.getCellRect(0, 0, true).width;
                for (int col = 0; col < width; col++) {
                    assertEquals(column, grid.getCellRect(0, col, true).width);
                    assertTrue(grid.getRowHeight() > grid.getCellRect(0, col, true).width);
                }
                grid.navigation().reveal(0);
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

    @Test
    void saveDiscardsUncommittedHexDigit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[] { 0, 1 }), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 2, () -> {
            });
            grid.navigation().reveal(0);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 0));
            grid.input().cancelInput();
            assertEquals("00", grid.getValueAt(0, 0));
            assertEquals(0, session.get(0));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
        });
    }

    @Test
    void twoDigitsCommitAndAdvanceAcrossRecordBoundary() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[5]), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.navigation().reveal(3);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 3));
            assertFalse(session.dirty());
            press(grid, KeyStroke.getKeyStroke('a'));
            assertEquals(4, grid.navigation().getSelectedIndex());
            assertEquals(0x4a, session.get(3));
            grid.edits().history(false);
            assertEquals(3, grid.navigation().getSelectedIndex());
            assertFalse(session.dirty());
            grid.edits().history(true);
            assertEquals(0x4a, session.get(3));
            press(grid, KeyStroke.getKeyStroke('9'));
            grid.changeSelection(1, 2, false, false);
            press(grid, KeyStroke.getKeyStroke('f'));
            assertEquals("", grid.getValueAt(1, 2));
            assertEquals("4A", grid.getValueAt(0, 3));
        });
    }

    @Test
    void tableTargetsSameLogicalByteAfterWindowMovesAndRewrap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ByteSource huge = new ByteSource() {
                public long size() { return (long) Integer.MAX_VALUE * 80 + 3; }

                public byte get(long index) { return (byte) index; }
            };
            EditSession session = new EditSession(huge, new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 80, () -> {
            });
            long last = huge.size() - 1;
            grid.navigation().reveal(last);
            assertEquals(last, grid.navigation().getSelectedIndex());
            assertEquals(last, grid.navigation().indexAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            press(grid, KeyStroke.getKeyStroke('F'));
            press(grid, KeyStroke.getKeyStroke('F'));
            grid.navigation().reveal(0);
            grid.edits().history(false);
            assertEquals(last, grid.navigation().getSelectedIndex());
            assertEquals((byte) last, session.get(last));
            grid.geometry().rewrap(3000);
            assertEquals(last, grid.navigation().getSelectedIndex());
            press(grid, KeyStroke.getKeyStroke("UP"));
            assertEquals(last - 3000, grid.navigation().getSelectedIndex());
        });
    }

    @Test
    void rectangleSelectionCopiesAndPastesFromTopLeft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = { 0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77 };
            Clipboard clipboard = new Clipboard("test");
            EditSession session = new EditSession(ByteSource.of(data), new AwtClipboardPort(clipboard));
            var notices = new ArrayList<PasteResult>();
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.edits().setNotice(notices::add);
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
            grid.edits().copy();
            assertEquals("11\t22\n55\t66", text(clipboard));

            clipboard.setContents(new StringSelection("AA\tBB\tGG"), null);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            grid.edits().paste();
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
            grid.edits().history(false);
            assertArrayEquals(data, bytes(session));
            assertEquals(-1L, session.undo());

            grid.changeSelection(0, 0, false, false);
            press(grid, KeyStroke.getKeyStroke("shift DOWN"));
            press(grid, KeyStroke.getKeyStroke("shift RIGHT"));
            grid.edits().copy();
            assertEquals("00\t11\n44\t55", text(clipboard));

            grid.changeSelection(1, 2, false, false);
            grid.changeSelection(0, 1, false, true);
            clipboard.setContents(new StringSelection("0A\t0B\r\n0C\t0D\r\n"), null);
            grid.edits().paste();
            assertEquals((byte) 0x0a, session.get(1));
            assertEquals((byte) 0x0b, session.get(2));
            assertEquals((byte) 0x0c, session.get(5));
            assertEquals((byte) 0x0d, session.get(6));
            assertEquals(0, session.get(0));
            grid.edits().history(false);
            assertArrayEquals(data, bytes(session));
        });
    }

    @Test
    void pasteFromGridTrimsOnlyPastTheRecordAndKeepsFarBytes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ByteSource huge = new ByteSource() {
                public long size() { return (long) Integer.MAX_VALUE * 80 + 3; }

                public byte get(long index) { return (byte) index; }
            };
            Clipboard clipboard = new Clipboard("test");
            EditSession session = new EditSession(huge, new AwtClipboardPort(clipboard));
            var notices = new ArrayList<PasteResult>();
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.edits().setNotice(notices::add);
            long last = huge.size() - 1;
            grid.navigation().reveal(last);
            grid.edits().copy();
            assertEquals(HexFormat.of().withUpperCase().toHexDigits((byte) last), text(clipboard));

            grid.geometry().rewrap(4);
            grid.navigation().reveal(2);
            clipboard.setContents(new StringSelection("AB\tCD\tEF"), null);
            grid.edits().paste();
            assertEquals("レコードの右端を超えた部分を切り捨てました。", notices.get(0).message());
            assertEquals((byte) 0xab, session.get(2));
            assertEquals((byte) 0xcd, session.get(3));
            assertEquals((byte) 4, session.get(4));
            grid.edits().history(false);
            assertEquals((byte) 2, session.get(2));
            assertEquals((byte) 3, session.get(3));
            assertEquals(-1L, session.undo());
        });
    }

    @Test
    void previewShowsLeadCharacterBlankContinuationAndStopsAtRecordEnd() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Charset ms932 = Charset.forName("MS932");
            byte[] split = { 0x41, 0x41, 0x41, (byte) 0x82, (byte) 0xA0, 0x42, 0x00 };
            EditSession session = new EditSession(ByteSource.of(split), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, ms932, () -> {
            });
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

            grid.geometry().rewrap(8);
            assertEquals("あ", grid.previewAt(0, 3));
            assertEquals("", grid.previewAt(0, 4));
            assertEquals("B", grid.previewAt(0, 5));
        });
    }

    @Test
    void utf8FourByteCharacterAndIsolatedByteStayOnTheirColumns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = {
                    (byte) 0xF0, (byte) 0xA0, (byte) 0xAE, (byte) 0xB7,
                    0x41, (byte) 0x80, 0x42, 0x20
            };
            EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 8, StandardCharsets.UTF_8, () -> {
            });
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

            grid.navigation().reveal(1);
            press(grid, KeyStroke.getKeyStroke('F'));
            press(grid, KeyStroke.getKeyStroke('F'));
            assertEquals((byte) 0xFF, session.get(1));
            assertEquals((byte) 0xF0, session.get(0));
            assertEquals("\uFFFD", grid.previewAt(0, 0));
            assertEquals("FF", grid.getValueAt(0, 1));
            grid.edits().history(false);
            assertEquals(ext, grid.previewAt(0, 0));
            assertEquals("", grid.previewAt(0, 1));
        });
    }

    @Test
    void imeCommitOverwritesInOneStepAndStopsAtRecordOrFileEnd() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = { 0, 1, 2, 3, 4, 5, 6, 7 };
            EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard());
            int[] changes = { 0 };
            HexGrid grid = new HexGrid(session, 4, () -> changes[0]++);
            grid.navigation().reveal(0);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(0, 0));
            commitIme(grid, "あ");
            assertNotEquals("4_", grid.getValueAt(0, 0));
            assertEquals((byte) 0x82, session.get(0));
            assertEquals((byte) 0xA0, session.get(1));
            assertEquals(2, session.get(2));
            assertEquals(2, grid.navigation().getSelectedIndex());
            assertEquals(1, changes[0]);
            grid.edits().history(false);
            assertArrayEquals(data, bytes(session));
            assertEquals(0, grid.navigation().getSelectedIndex());
            assertEquals(-1L, session.undo());

            grid.navigation().reveal(3);
            commitIme(grid, "あ");
            assertArrayEquals(data, bytes(session));
            assertFalse(session.dirty());
            assertEquals(3, grid.navigation().getSelectedIndex());
            assertEquals(-1L, session.undo());

            grid.navigation().reveal(0);
            commitIme(grid, "あ" + new String(Character.toChars(0x1F600)));
            assertArrayEquals(data, bytes(session));
            assertEquals(-1L, session.undo());

            grid.setCharset(StandardCharsets.UTF_8);
            assertEquals(0, grid.navigation().getSelectedIndex());
            commitIme(grid, new String(Character.toChars(0x20BB7)));
            assertEquals(4, grid.navigation().getSelectedIndex());
            assertEquals((byte) 0xF0, session.get(0));
            assertEquals((byte) 0xB7, session.get(3));
            assertEquals(4, session.get(4));
            grid.edits().history(false);
            assertArrayEquals(data, bytes(session));
            assertEquals(-1L, session.undo());

            byte[] tail = { 0, 1, 2, 3, 4 };
            EditSession shortFile = new EditSession(ByteSource.of(tail), new MemoryClipboard());
            HexGrid tailGrid = new HexGrid(shortFile, 8, () -> {
            });
            tailGrid.navigation().reveal(4);
            commitIme(tailGrid, "あ");
            assertArrayEquals(tail, bytes(shortFile));
            assertEquals(4, tailGrid.navigation().getSelectedIndex());
            tailGrid.navigation().reveal(3);
            commitIme(tailGrid, "あ");
            assertEquals((byte) 0x82, shortFile.get(3));
            assertEquals((byte) 0xA0, shortFile.get(4));
            assertEquals(4, tailGrid.navigation().getSelectedIndex());
        });
    }

    @Test
    void imeCompositionCancelsWithoutACommandAndCharsetKeepsTheByte() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = { 0, 1, 2, 3, 4, 5, 6, 7 };
            EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(5);
            press(grid, KeyStroke.getKeyStroke('4'));
            composeIme(grid, "あ");
            assertEquals("あ", characterInput(grid).composition());
            assertEquals("05", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertFalse(session.dirty());
            var caret = characterInput(grid).characterCaret();
            var cell = grid.getCellRect(grid.getSelectedRow(), grid.getSelectedColumn(), false);
            assertEquals(cell.y, caret.y);
            assertTrue(caret.x >= cell.x);
            assertTrue(caret.height <= Math.max(1, cell.height / 2));
            assertEquals(caret, grid.getInputMethodRequests().getTextLocation(null));

            press(grid, KeyStroke.getKeyStroke("ESCAPE"));
            assertEquals("", characterInput(grid).composition());
            assertArrayEquals(data, bytes(session));
            assertNotEquals("4_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(-1L, session.undo());

            grid.navigation().reveal(1);
            composeIme(grid, "あ");
            press(grid, KeyStroke.getKeyStroke("DOWN"));
            assertEquals("", characterInput(grid).composition());
            assertArrayEquals(data, bytes(session));

            grid.navigation().reveal(2);
            composeIme(grid, "い");
            grid.simulateFocus(false);
            assertEquals("", characterInput(grid).composition());
            assertEquals(2, session.get(2));

            grid.navigation().reveal(2);
            composeIme(grid, "う");
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("", characterInput(grid).composition());
            assertEquals("4_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertFalse(session.dirty());
            press(grid, KeyStroke.getKeyStroke("ESCAPE"));

            grid.navigation().reveal(6);
            long index = grid.navigation().getSelectedIndex();
            grid.setCharset(StandardCharsets.UTF_8);
            assertEquals(index, grid.navigation().getSelectedIndex());
            assertEquals(StandardCharsets.UTF_8, grid.charset());
            assertFalse(session.dirty());
            grid.setCharset(Charset.forName("MS932"));
            assertEquals(index, grid.navigation().getSelectedIndex());
            press(grid, KeyStroke.getKeyStroke('A'));
            grid.setCharset(StandardCharsets.UTF_8);
            assertEquals("A_", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
            assertEquals(index, grid.navigation().getSelectedIndex());
            assertFalse(session.dirty());
        });
    }

    @Test
    void identicalImeCommitAdvancesWithoutHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = { (byte) 0x82, (byte) 0xA0, 0x41, 0x00 };
            EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.navigation().reveal(0);
            commitIme(grid, "あ");
            assertFalse(session.dirty());
            assertEquals(2, grid.navigation().getSelectedIndex());
            assertEquals(-1L, session.undo());
            assertEquals("A", grid.previewAt(0, 2));
        });
    }

    @Test
    void partialRowInsertColorsOnlyNewBytesAndUndoesOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x11, 0x22, 0x33, 0x44, 0x55, 0x66 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            int[] updates = { 0 };
            HexGrid grid = new HexGrid(session, 4, () -> updates[0]++);
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(4);
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(1, 0));
            assertFalse(session.dirty());
            grid.edits().insertRecord();
            assertEquals(1, updates[0]);
            assertEquals(12, session.size());
            assertEquals(3, grid.getRowCount());
            assertEquals(8, grid.navigation().getSelectedIndex());
            assertArrayEquals(new byte[] {
                    0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20
            }, bytes(session));
            assertEquals("55", grid.getValueAt(1, 0));
            assertEquals("20", grid.getValueAt(1, 2));
            assertEquals("20", grid.getValueAt(2, 1));
            assertFalse(grid.isCellSelected(1, 0));
            assertFalse(grid.isCellSelected(1, 2));
            assertEquals(grid.getBackground(), background(grid, 1, 0));
            assertEquals(GridPalette.LIGHT.CHANGED_BG(), background(grid, 1, 2));
            assertEquals(GridPalette.LIGHT.CHANGED_BG(), background(grid, 2, 1));
            for (int i = 0; i < 6; i++)
                assertFalse(session.changed(i));
            for (int i = 6; i < 12; i++)
                assertTrue(session.changed(i));
            grid.edits().history(false);
            assertEquals(2, grid.getRowCount());
            assertEquals(5, grid.navigation().getSelectedIndex());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
            grid.edits().history(true);
            assertEquals(8, grid.navigation().getSelectedIndex());
            assertEquals(0x20, session.get(6));
        });
    }

    @Test
    void insertedRowMatchesOtherRowsAndShowsTheCharacterLine() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x41, 0x42, 0x43, 0x44, 0x45, 0x46 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            int height = grid.getRowHeight();
            var metrics = grid.getFontMetrics(grid.getFont());
            assertTrue(height >= metrics.getHeight() * 2, height + " vs " + metrics.getHeight());
            grid.navigation().reveal(0);
            grid.edits().insertRecord();
            assertEquals(3, grid.getRowCount());
            assertEquals(0x20, session.get(4));
            for (int row = 0; row < grid.getRowCount(); row++) {
                assertEquals(height, grid.getRowHeight(row), "row " + row);
                assertEquals(height, grid.getCellRect(row, 0, true).height, "row " + row);
            }
            session.overwrite(4, (byte) 0x41);
            assertEquals("A", grid.previewAt(1, 0));
            var image = new java.awt.image.BufferedImage(grid.getWidth(), grid.getHeight(),
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try {
                grid.paint(graphics);
            } finally {
                graphics.dispose();
            }
            var cell = grid.getCellRect(1, 0, false);
            int mid = cell.y + cell.height / 2;
            int background = image.getRGB(cell.x + 1, cell.y + 1);
            assertTrue(ink(image, cell, cell.y, mid, background) > 0, "character line");
            assertTrue(ink(image, cell, mid, cell.y + cell.height, background) > 0, "hex line");

            EditSession empty = new EditSession(ByteSource.of(new byte[0]), new MemoryClipboard());
            HexGrid blank = new HexGrid(empty, 4, () -> {
            });
            blank.edits().insertRecord();
            int blankHeight = blank.getRowHeight();
            assertTrue(blankHeight >= blank.getFontMetrics(blank.getFont()).getHeight() * 2);
            assertEquals(blankHeight, blank.getRowHeight(0));
            assertEquals(blankHeight, blank.getCellRect(0, 0, true).height);
        });
    }

    @Test
    void insertUsesTheCurrentWidthAndRewrapDoesNotTouchTheUnsavedFlag() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            assertFalse(session.dirty());
            grid.geometry().rewrap(8);
            assertFalse(session.dirty());
            assertArrayEquals(initial, bytes(session));
            grid.geometry().rewrap(4);
            grid.navigation().reveal(0);
            grid.edits().insertRecord();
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
            for (int i = 0; i < changed.length; i++)
                changed[i] = session.changed(i);
            grid.geometry().rewrap(3);
            assertTrue(session.dirty());
            assertArrayEquals(inserted, bytes(session));
            for (int i = 0; i < changed.length; i++)
                assertEquals(changed[i], session.changed(i));
            grid.navigation().reveal(0);
            grid.clearSelection();
            grid.edits().insertRecord();
            assertArrayEquals(inserted, bytes(session));
            grid.geometry().rewrap(3);
            grid.navigation().reveal(0);
            grid.edits().insertRecord();
            assertEquals(15, session.size());
            assertEquals(0x20, session.get(3));
            assertEquals(0x11, session.get(0));
            assertEquals(0x55, session.get(11));
            assertFalse(session.changed(11));
        });
    }

    @Test
    void emptyFileInsertsTheFirstRowFromTheGrid() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[0]), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            assertEquals(0, grid.getRowCount());
            grid.edits().insertRecord();
            assertEquals(1, grid.getRowCount());
            assertEquals(0, grid.navigation().getSelectedIndex());
            assertEquals(4, session.size());
            for (int i = 0; i < 4; i++) {
                assertEquals(0x20, session.get(i));
                assertTrue(session.changed(i));
            }
            grid.edits().insertRecord();
            assertEquals(8, session.size());
            assertEquals(4, grid.navigation().getSelectedIndex());
            grid.edits().history(false);
            grid.edits().history(false);
            assertEquals(0, session.size());
            assertEquals(0, grid.getRowCount());
            assertFalse(session.dirty());
            grid.edits().history(true);
            assertEquals(4, session.size());
            assertEquals(0, grid.navigation().getSelectedIndex());
            grid.edits().history(true);
            assertEquals(8, session.size());
            assertEquals(4, grid.navigation().getSelectedIndex());
        });
    }

    private static int ink(java.awt.image.BufferedImage image, java.awt.Rectangle cell, int y0, int y1,
            int background) {
        int count = 0;
        int x1 = Math.min(image.getWidth(), cell.x + cell.width);
        int end = Math.min(image.getHeight(), y1);
        for (int y = Math.max(0, y0); y < end; y++) {
            for (int x = Math.max(0, cell.x); x < x1; x++) {
                int rgb = image.getRGB(x, y);
                int delta = Math.abs(((rgb >> 16) & 255) - ((background >> 16) & 255))
                        + Math.abs(((rgb >> 8) & 255) - ((background >> 8) & 255))
                        + Math.abs((rgb & 255) - (background & 255));
                if (delta > 48) count++;
            }
        }
        return count;
    }

    // ---- レコードを削除 (row-wise delete) --------------------------------------

    @Test
    void deleteRecordSingleCellRemovesWholeRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88, 0x09, 0x0A };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(5); // middle row, any column
            grid.edits().deleteRecord();
            assertArrayEquals(new byte[] { 0x11, 0x22, 0x33, 0x44, 0x09, 0x0A }, bytes(session));
            // shifted-only bytes not changed
            for (int i = 0; i < session.size(); i++)
                assertFalse(session.changed(i), "byte " + i);
            // caret to original first removed row col 0 (following record remains)
            assertEquals(4, grid.navigation().getSelectedIndex());
            // single selection, rectangle cleared
            assertEquals(1, grid.getSelectedRowCount());
            assertEquals(1, grid.getSelectedColumnCount());
            assertEquals(2, grid.getRowCount());
        });
    }

    @Test
    void deleteRecordRectangleRemovesTopToBottomRowsRegardlessOfColumn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = new byte[16];
            for (int i = 0; i < 16; i++)
                initial[i] = (byte) (i + 1);
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            // rectangle rows 1..2, partial columns
            grid.changeSelection(1, 1, false, false);
            grid.changeSelection(2, 3, false, true);
            grid.edits().deleteRecord();
            // rows 1 and 2 removed; rows 0 and 3 remain
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 13, 14, 15, 16 }, bytes(session));
            assertEquals(2, grid.getRowCount());
            // caret to original first removed row col0
            assertEquals(4, grid.navigation().getSelectedIndex());
            assertEquals(1, grid.getSelectedRowCount());
            assertEquals(1, grid.getSelectedColumnCount());
        });
    }

    @Test
    void deleteRecordShortFinalRowRemovesOnlyExistingBytes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(8); // short final row (only 2 bytes)
            grid.edits().deleteRecord();
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08 }, bytes(session));
            assertEquals(8, session.size());
            // tail deletion: last remaining row col 0
            assertEquals(4, grid.navigation().getSelectedIndex());
            assertEquals(2, grid.getRowCount());
        });
    }

    @Test
    void deleteRecordAllRowsEmptiesAndClearsSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 1, 2, 3, 4, 5, 6 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.changeSelection(0, 0, false, false);
            grid.changeSelection(1, 3, false, true); // rectangle all rows
            grid.edits().deleteRecord();
            assertEquals(0, session.size());
            assertEquals(0, grid.getRowCount());
            assertFalse(grid.navigation().hasLogicalSelection());
            assertEquals(-1, grid.getSelectedRow());
            assertEquals(-1, grid.getSelectedColumn());
            assertEquals(-1, grid.navigation().getSelectedIndex());
            // undo restores, redo empties again
            grid.edits().history(false);
            assertArrayEquals(initial, bytes(session));
            assertEquals(2, grid.getRowCount());
            grid.edits().history(true);
            assertEquals(0, session.size());
            assertEquals(0, grid.getRowCount());
        });
    }

    @Test
    void deleteRecordCancelsUncommittedHexDigitAndIme() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(4);
            // uncommitted hex digit on selected cell
            press(grid, KeyStroke.getKeyStroke('4'));
            assertEquals("4_", grid.getValueAt(1, 0));
            grid.edits().deleteRecord();
            // pending digit cancelled; no overwrite recorded; row 1 removed
            assertArrayEquals(new byte[] { 0x41, 0x42, 0x43, 0x44 }, bytes(session));
            // only the delete is on history; undo restores row, no overwrite undone first
            grid.edits().history(false);
            assertArrayEquals(initial, bytes(session));
            // no extra history from cancelled digit
            assertFalse(session.dirty());
            assertEquals(-1, session.undo());

        });
    }

    @Test
    void deleteRecordCancelsImeComposition() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);
            composeIme(grid, "あ");
            assertEquals("あ", characterInput(grid).composition());
            grid.edits().deleteRecord();
            assertEquals("", characterInput(grid).composition()); // composition cancelled
            // composition not committed; only the selected row is removed
            assertArrayEquals(new byte[] { 0x45, 0x46, 0x47, 0x48 }, bytes(session));
        });
    }

    @Test
    void deleteRecordUpdatesPreviewSearchAndRowCount() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41, 0x41 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            int[] updates = { 0 };
            HexGrid grid = new HexGrid(session, 4, () -> updates[0]++);
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);
            grid.setSearch("A", false);
            int rowsBefore = grid.getRowCount();
            grid.edits().deleteRecord();
            assertEquals(rowsBefore - 1, grid.getRowCount());
            assertEquals(4, session.size());
            // preview reflects new content
            assertEquals("A", grid.previewAt(0, 0));
            // search not stuck on stale hit; row count consistent
            assertEquals(-1, grid.search().getCurrentHit());
            assertTrue(updates[0] > 0);
            // no leftover hits on removed rows
            assertEquals(0, grid.search().paintSpan());
        });
    }

    @Test
    void deleteRecordSearchFindsUpdatedContent() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // rows: AAAA BBBB CCCC DDDD
            byte[] initial = "AAAABBBBCCCCDDDD".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);
            grid.setSearch("C", false);
            // delete row containing CCCC
            grid.navigation().reveal(8);
            grid.edits().deleteRecord();
            assertEquals(12, session.size());
            assertEquals(-1, grid.search().getCurrentHit()); // stale hit cleared
            // content after delete no longer contains CCCC; DDDD shifted left to row 2
            String after = new String(bytes(session), java.nio.charset.StandardCharsets.US_ASCII);
            assertEquals("AAAABBBBDDDD", after);
            // undo restores; search still consistent with revision
            grid.edits().history(false);
            assertEquals(16, session.size());
            assertEquals("CCCC",
                    new String(new byte[] { session.get(8), session.get(9), session.get(10), session.get(11) },
                            java.nio.charset.StandardCharsets.US_ASCII));
        });
    }

    @Test
    void deleteRecordOnEmptyFileIsNoOp() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[0]), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.edits().deleteRecord();
            assertEquals(0, session.size());
            assertFalse(session.dirty());
            assertFalse(grid.navigation().hasLogicalSelection());
            assertEquals(-1, session.undo());
        });
    }

    @Test
    void deleteRecordUndoRedoRestoresBytesMarksAndCursor() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(1); // row0
            session.overwrite(5, (byte) 0x99); // overwritten retained byte
            grid.navigation().reveal(4); // row1
            grid.edits().deleteRecord();
            byte[] afterDelete = bytes(session);
            // undo restores bytes + marks, cursor to restored first row
            grid.edits().history(false);
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x05, (byte) 0x99, 0x07, 0x08, 0x09, 0x0A },
                    bytes(session));
            assertEquals(4, grid.navigation().getSelectedIndex());
            assertTrue(session.changed(5));
            // retained overwritten byte outside range kept its mark through shift
            // redo removes same byte range
            grid.edits().history(true);
            assertArrayEquals(afterDelete, bytes(session));
            assertEquals(4, grid.navigation().getSelectedIndex());
        });
    }

    @Test
    void deleteRecordRedoAfterWidthChangeKeepsSameByteRange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(4); // row1 at width 4
            grid.edits().deleteRecord(); // delete bytes [4,8)
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 9, 10, 11, 12 }, bytes(session));
            // undo restores
            grid.edits().history(false);
            assertArrayEquals(initial, bytes(session));
            // change width between undo and redo; redo still deletes exactly [4,8)
            grid.geometry().rewrap(3);
            grid.geometry().rewrap(5);
            grid.geometry().rewrap(4);
            grid.edits().history(true);
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 9, 10, 11, 12 }, bytes(session));
        });
    }

    @Test
    void deleteRecordTargetIndependentOfViewportAndLogicalPosition() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // far logical row, scrolled viewport; target must not depend on display row offset
            int width = 4;
            int rows = 100;
            byte[] initial = new byte[width * rows];
            for (int i = 0; i < initial.length; i++)
                initial[i] = (byte) (i & 0xFF);
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, width, () -> {
            });
            grid.setSize(200, 60);
            grid.doLayout();
            long targetRow = 73;
            long at = targetRow * width;
            grid.navigation().reveal(at); // scrolls window; selected cell at `at`
            assertTrue(grid.navigation().getSelectedIndex() == at);
            grid.edits().deleteRecord();
            // exactly that logical row removed; content before/after intact
            for (long i = 0; i < at; i++)
                assertEquals((byte) (i & 0xFF), session.get(i));
            for (long i = at; i < session.size(); i++)
                assertEquals((byte) ((i + width) & 0xFF), session.get(i));
            assertEquals(initial.length - width, session.size());
            // caret back to removed row col0
            assertEquals(at, grid.navigation().getSelectedIndex());
            // not marked changed
            assertFalse(session.changed(at));
        });
    }

    @Test
    void deleteRecordMovedOnlyBytesNotChangedRetainedOverwrittenKept() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
            EditSession session = new EditSession(ByteSource.of(initial), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            session.overwrite(8, (byte) 77); // retained byte after range, overwritten
            grid.navigation().reveal(0);
            grid.edits().deleteRecord(); // delete row0
            // 77 (was byte8) now at byte4, still changed; shifted-only not changed
            assertEquals(77, session.get(4));
            assertTrue(session.changed(4));
            assertFalse(session.changed(0));
            assertFalse(session.changed(3));
        });
    }

    private static Color background(HexGrid grid, int row, int col) {
        Component component = grid.prepareRenderer(grid.getCellRenderer(row, col), row, col);
        return component.getBackground();
    }

    @Test
    void wheelInsideAFittingFileMovesTheViewportByOneRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[64]), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 8, () -> {
            });
            JScrollPane pane = show(grid, 320, grid.getRowHeight() * 3 + 80);
            int stride = grid.getRowHeight();
            int y = pane.getViewport().getViewPosition().y;
            wheel(grid, 1);
            assertEquals(y + stride, pane.getViewport().getViewPosition().y);
            assertEquals(0, grid.navigation().indexAt(0, 0));
            wheel(grid, -1);
            assertEquals(y, pane.getViewport().getViewPosition().y);
            assertEquals(0, grid.navigation().getSelectedIndex());
            grid.dispatchEvent(new MouseWheelEvent(grid, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                    java.awt.event.InputEvent.SHIFT_DOWN_MASK, 4, 4, 4, 4, 0, false,
                    MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1));
            assertEquals(0, grid.navigation().indexAt(0, 0));
            assertEquals(y, pane.getViewport().getViewPosition().y);
        });
    }

    @Test
    void emptyFileIgnoresWheelAndScrollbar() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = new HexGrid(new EditSession(ByteSource.of(new byte[0]), new MemoryClipboard()), 1, () -> {
            });
            JScrollPane pane = show(grid, 200, 160);
            wheel(grid, 1);
            pane.getVerticalScrollBar().setValue(100);
            assertEquals(0, grid.getRowCount());
            assertEquals(-1, grid.navigation().getSelectedIndex());
        });
    }

    @Test
    void wheelScrollbarAndKeysCrossThePixelBoundaryWithoutSkippingRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (int width : new int[] { 1, 3000, 10001 }) {
                for (int stride : new int[] { 20_000, 56_000 })
                    crossBoundary(width, stride);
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
        }, new AwtClipboardPort(clipboard));
        HexGrid grid = new HexGrid(session, width, () -> {
        });
        grid.setRowHeight(stride);
        JScrollPane pane = show(grid, 420, stride * 3 + 120);
        assertEquals(cap, grid.getRowCount());
        assertTrue(grid.getPreferredSize().height > 0);
        assertEquals((long) grid.getRowCount() * grid.getRowHeight(), grid.getPreferredSize().height);
        assertTrue((long) grid.getRowCount() * grid.getRowHeight() <= Integer.MAX_VALUE);

        long rowStart = past - width;
        grid.navigation().reveal(rowStart);
        assertEquals(rowStart, grid.navigation().getSelectedIndex());
        assertEquals(0, grid.navigation().indexAt(0, 0));
        press(grid, KeyStroke.getKeyStroke("DOWN"));
        assertEquals(past, grid.navigation().getSelectedIndex());
        assertEquals(width, grid.navigation().indexAt(0, 0));
        assertEquals(past, grid.navigation().indexAt(grid.getRowCount() - 1, 0));
        assertEquals(grid.navigation().indexAt(0, 0) + width, grid.navigation().indexAt(1, 0));
        press(grid, KeyStroke.getKeyStroke("DOWN"));
        assertEquals(past + width, grid.navigation().getSelectedIndex());
        press(grid, KeyStroke.getKeyStroke("UP"));
        press(grid, KeyStroke.getKeyStroke("UP"));
        assertEquals(rowStart, grid.navigation().getSelectedIndex());
        assertEquals(2L * width, grid.navigation().indexAt(0, 0));
        assertEquals(grid.navigation().indexAt(0, 0) + width, grid.navigation().indexAt(1, 0));

        long last = length - 1;
        grid.navigation().reveal(last);
        assertEquals(last, grid.navigation().getSelectedIndex());
        assertEquals(last, grid.navigation().indexAt(grid.getSelectedRow(), tail - 1));
        if (tail < width) assertEquals(-1, grid.navigation().indexAt(grid.getSelectedRow(), tail));
        grid.navigation().reveal(rowStart);

        int row = grid.getSelectedRow();
        grid.changeSelection(row, width - 1, false, false);
        assertEquals(rowStart + width - 1, grid.navigation().getSelectedIndex());
        grid.changeSelection(row, 0, false, false);
        assertEquals(rowStart, grid.navigation().getSelectedIndex());

        grid.navigation().reveal(0);
        int visible = Math.max(1, pane.getViewport().getExtentSize().height / grid.getRowHeight());
        press(grid, KeyStroke.getKeyStroke("PAGE_DOWN"));
        assertEquals((long) visible * width, grid.navigation().getSelectedIndex());
        press(grid, KeyStroke.getKeyStroke("PAGE_UP"));
        assertEquals(0, grid.navigation().getSelectedIndex());

        JScrollBar bar = pane.getVerticalScrollBar();
        bar.setValue(0);
        int limit = bar.getMaximum() - bar.getModel().getExtent();
        int y = pane.getViewport().getViewPosition().y;
        wheel(grid, 1);
        assertEquals(0, grid.navigation().indexAt(0, 0));
        assertEquals(y + stride, pane.getViewport().getViewPosition().y);
        bar.setValue(limit);
        assertEquals(0, grid.navigation().indexAt(0, 0));
        long shown = shownRow(grid, pane, width);
        arrow(bar, 1);
        arrow(bar, -1);
        assertEquals(shown, shownRow(grid, pane, width));
        for (int guard = 0; grid.navigation().indexAt(0, 0) > 0; guard++) {
            assertTrue(guard < 5);
            bar.setValue(0);
            assertTrue(bar.getUnitIncrement(-1) > 0);
            long origin = grid.navigation().indexAt(0, 0);
            arrow(bar, -1);
            assertTrue(grid.navigation().indexAt(0, 0) < origin);
        }
        bar.setValue(0);
        arrow(bar, -1);
        assertEquals(0, grid.navigation().indexAt(0, 0));

        bar.setValue(limit);
        long top = grid.navigation().indexAt(0, 0);
        wheel(grid, 1);
        assertEquals(top + width, grid.navigation().indexAt(0, 0));
        bar.setValue(0);
        assertEquals(top + width, grid.navigation().indexAt(0, 0));
        wheel(grid, -1);
        assertEquals(top, grid.navigation().indexAt(0, 0));
        bar.setValue(limit);
        var block = new MouseWheelEvent(grid, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                0, 4, 4, 4, 4, 0, false, MouseWheelEvent.WHEEL_BLOCK_SCROLL, 1, 1);
        grid.dispatchEvent(block);
        assertEquals(top + (long) visible * width, grid.navigation().indexAt(0, 0));
        bar.setValue(0);
        block = new MouseWheelEvent(grid, MouseWheelEvent.MOUSE_WHEEL, System.currentTimeMillis(),
                0, 4, 4, 4, 4, 0, false, MouseWheelEvent.WHEEL_BLOCK_SCROLL, 1, -1);
        grid.dispatchEvent(block);
        assertEquals(top, grid.navigation().indexAt(0, 0));

        grid.navigation().reveal(past);
        assertEquals("A", grid.previewAt(grid.getSelectedRow(), grid.getSelectedColumn()));
        assertEquals("41", grid.getValueAt(grid.getSelectedRow(), grid.getSelectedColumn()));
        press(grid, KeyStroke.getKeyStroke('F'));
        press(grid, KeyStroke.getKeyStroke('F'));
        assertEquals(past + 1, grid.navigation().getSelectedIndex());
        assertEquals((byte) 0xFF, session.get(past));
        assertEquals(0, session.get(past + 1));
        grid.edits().history(false);
        assertEquals(past, grid.navigation().getSelectedIndex());
        assertEquals((byte) 0x41, session.get(past));
        clipboard.setContents(new StringSelection("AB"), null);
        grid.edits().paste();
        assertEquals((byte) 0xAB, session.get(past));
        assertEquals(past, grid.navigation().getSelectedIndex());
        assertEquals(0, session.get(Math.min(length - 1, past + 1)));
        grid.edits().history(false);
        assertEquals((byte) 0x41, session.get(past));

        grid.setCharset(StandardCharsets.UTF_8);
        assertEquals(past, grid.navigation().getSelectedIndex());
        grid.setRowHeight(stride + 8);
        assertEquals(past, grid.navigation().getSelectedIndex());
        grid.geometry().rewrap(width == 1 ? 8 : 4);
        assertEquals(past, grid.navigation().getSelectedIndex());
    }

    @Test
    void dimensionChangesKeepBothSelectionDirectionsForTheNextShiftAndEdit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (EditSession session = new EditSession(ByteSource.of(new byte[1024]), new MemoryClipboard())) {
                HexGrid grid = new HexGrid(session, 16, () -> {
                });
                var pane = show(grid, 400, 240);
                pane.getViewport().setViewPosition(new Point(170, 190));
                for (int[] columns : new int[][] { { 8, 3 }, { 3, 8 } }) {
                    grid.changeSelection(7, columns[0], false, false);
                    grid.changeSelection(4, columns[1], false, true);
                    grid.geometry().applyDisplay(new GridDisplay(GridDisplay.HeightMode.MANUAL, 80, "Dialog", 32));
                    grid.setPreviewVisible(false);
                    grid.geometry().applyDisplay(GridDisplay.SYSTEM);
                    grid.setPreviewVisible(true);
                    assertEquals(7, grid.getSelectionModel().getAnchorSelectionIndex());
                    assertEquals(4, grid.getSelectionModel().getLeadSelectionIndex());
                    var columnSelection = grid.getColumnModel().getSelectionModel();
                    assertEquals(columns[0], columnSelection.getAnchorSelectionIndex());
                    assertEquals(columns[1], columnSelection.getLeadSelectionIndex());
                    press(grid, KeyStroke.getKeyStroke("shift LEFT"));
                    int newLead = columns[1] - 1;
                    assertEquals(columns[0], columnSelection.getAnchorSelectionIndex());
                    assertEquals(newLead, columnSelection.getLeadSelectionIndex());
                    long target = grid.navigation().indexAt(4, Math.min(columns[0], newLead));
                    press(grid, KeyStroke.getKeyStroke('A'));
                    press(grid, KeyStroke.getKeyStroke('B'));
                    assertEquals((byte) 0xAB, session.get(target));
                    assertEquals(target, session.undo());
                }
            } catch (Exception ex) {
                throw new AssertionError(ex);
            }
        });
    }

    @Test
    void backgroundPriorityFollowsTheAgreedOrder() {
        Color plain = Color.WHITE;
        for (int mask = 0; mask < 128; mask++) {
            boolean input = (mask & 1) != 0;
            boolean selected = (mask & 2) != 0;
            boolean empty = (mask & 4) != 0;
            boolean current = (mask & 8) != 0;
            boolean hit = (mask & 16) != 0;
            boolean changed = (mask & 32) != 0;
            boolean ff = (mask & 64) != 0;
            Color expected = plain;
            if (ff) expected = GridPalette.LIGHT.FF_BG();
            if (changed) expected = GridPalette.LIGHT.CHANGED_BG();
            if (hit) expected = GridPalette.LIGHT.HIT_BG();
            if (current) expected = GridPalette.LIGHT.CURRENT_HIT_BG();
            if (empty) expected = GridPalette.LIGHT.EMPTY_BG();
            if (selected) expected = GridPalette.LIGHT.SELECT_BG();
            if (input) expected = GridPalette.LIGHT.INPUT_BG();
            assertEquals(expected,
                    GridPalette.LIGHT.background(plain, input, selected, empty, current, hit, changed, ff),
                    Integer.toBinaryString(mask));
        }
        assertEquals(GridPalette.LIGHT.ZERO_INK(), GridPalette.LIGHT.hexInk("00", Color.BLACK));
        assertEquals(Color.BLACK, GridPalette.LIGHT.hexInk("4_", Color.BLACK));
        assertEquals(Color.BLACK, GridPalette.LIGHT.hexInk("FF", Color.BLACK));
    }

    @Test
    void rendererPaintsSearchHitsUnderTheHigherColors() throws Exception {
        byte[] source = { 0x00, 0x00, (byte) 0xFF, 0x00, 0x00, 0x11 };
        try (EditSession session = new EditSession(ByteSource.of(source), new MemoryClipboard())) {
            session.overwrite(0, (byte) 0xAA);
            session.overwrite(1, (byte) 0xBB);
            session.overwrite(4, (byte) 0xFF);
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {
                });
                box[0] = grid;
                grid.setSearch("AA BB", true);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(0, grid.navigation().getSelectedIndex());
                assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 1));
                assertEquals(GridPalette.LIGHT.FF_BG(), paint(grid, 0, 2));
                assertEquals(grid.getBackground(), paint(grid, 0, 3));
                assertEquals(GridPalette.LIGHT.ZERO_INK(),
                        GridPalette.LIGHT.hexInk(grid.getValueAt(0, 3).toString(), Color.BLACK));
                grid.changeSelection(1, 3, false, false);
                assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 1, 3));
                assertEquals(GridPalette.LIGHT.EMPTY_BG(), paint(grid, 1, 2));
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 0));
                grid.changeSelection(0, 2, false, false);
                assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 0, 2));
                press(grid, KeyStroke.getKeyStroke('4'));
                assertEquals(GridPalette.LIGHT.INPUT_BG(), paint(grid, 0, 2));
                press(grid, KeyStroke.getKeyStroke("ESCAPE"));
                grid.setSearch("FF", true);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(2, grid.navigation().getSelectedIndex());
                grid.changeSelection(1, 3, false, false);
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 2));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, 0));
                assertNotEquals(GridPalette.LIGHT.FF_BG(), paint(grid, 1, 0));
                assertNotEquals(GridPalette.LIGHT.CHANGED_BG(), paint(grid, 1, 0));
                grid.setSearch("00", true);
                grid.changeSelection(1, 3, false, false);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                grid.changeSelection(1, 3, false, false);
                assertEquals(3, grid.search().getCurrentHit());
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 3));
                var component = grid.prepareRenderer(grid.getCellRenderer(0, 3), 0, 3);
                assertEquals(GridPalette.LIGHT.ZERO_INK(),
                        GridPalette.LIGHT.hexInk(grid.getValueAt(0, 3).toString(), component.getForeground()));
                assertNotEquals(GridPalette.LIGHT.ZERO_INK(), component.getForeground());
            });
        }
    }

    @Test
    void searchCyclesInsideOneRecordAndDropsARejectedQuery() throws Exception {
        byte[] data = { 0x01, 0x02, 0x01, 0x02, 0x09, 0x09, 0x09, 0x09 };
        try (EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {
                });
                box[0] = grid;
                grid.navigation().reveal(3);
                grid.setSearch("01 02", true);
                grid.findNext();
            });
            finishSearch(box[0]);
            assertEquals(0, onEdt(box[0], grid -> grid.navigation().getSelectedIndex()));
            SwingUtilities.invokeAndWait(() -> box[0].findNext());
            finishSearch(box[0]);
            assertEquals(2, onEdt(box[0], grid -> grid.navigation().getSelectedIndex()));
            SwingUtilities.invokeAndWait(() -> press(box[0], KeyStroke.getKeyStroke("F3")));
            finishSearch(box[0]);
            assertEquals(0, onEdt(box[0], grid -> grid.navigation().getSelectedIndex()));
            SwingUtilities.invokeAndWait(() -> press(box[0], KeyStroke.getKeyStroke("shift F3")));
            finishSearch(box[0]);
            assertEquals(2, onEdt(box[0], grid -> grid.navigation().getSelectedIndex()));
            SwingUtilities.invokeAndWait(() -> press(box[0], KeyStroke.getKeyStroke("ENTER")));
            finishSearch(box[0]);
            assertEquals(0, onEdt(box[0], grid -> grid.navigation().getSelectedIndex()));
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                grid.navigation().reveal(2);
                grid.setSearch("GG", true);
                grid.findNext();
                grid.setSearch("4", true);
                press(grid, KeyStroke.getKeyStroke('4'));
                grid.setSearch("0102", true);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(2, grid.navigation().getSelectedIndex());
                assertNotEquals("4_", grid.getValueAt(0, 2));
                assertEquals(0x01, session.get(2));
                assertEquals(-1, session.undo());
                assertEquals(1, grid.search().getRetainedHitCount());
                grid.geometry().rewrap(8);
                assertEquals(-1, grid.search().getCurrentHit());
                grid.changeSelection(0, 0, false, false);
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 1));
            });
        }
    }

    @Test
    void equivalentHexQueryKeepsTheHitAndQueuedSearchUntilTheModeChanges() throws Exception {
        byte[] data = { 0x41, 0, 0x41 };
        try (EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 3, StandardCharsets.US_ASCII, () -> {
                });
                box[0] = grid;
                grid.navigation().reveal(0);
                grid.setSearch("41", true);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(0, grid.search().getCurrentHit());
                grid.search().setBudget(1);
                grid.findNext();
                grid.setSearch(" 41 ", true);
                assertEquals(" 41 ", grid.search().getQuery());
                assertEquals(0, grid.search().getCurrentHit());
                assertTrue(grid.search().isRunning());
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(2, grid.search().getCurrentHit());
                grid.findPrevious();
                grid.setSearch("A", false);
                assertEquals("A", grid.search().getQuery());
                assertFalse(grid.search().isHex());
                assertEquals(-1, grid.search().getCurrentHit());
                assertFalse(grid.search().isRunning());
            });
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(2, box[0].navigation().getSelectedIndex());
                assertEquals(-1, box[0].search().getCurrentHit());
            });
        }
    }

    @Test
    void bothDirectionsStayInsideTheRecordAndWrapAtTheEnds() throws Exception {
        byte[] data = {
                0x01, 0x02, 0x03, 0x04,
                0x05, 0x06, 0x07, 0x08,
                0x01, 0x02, 0x09, 0x0A
        };
        try (EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {
                });
                box[0] = grid;
                grid.setSearch("0102", true);
                grid.navigation().reveal(9);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, box[0].search().getCurrentHit());
                assertEquals(0, box[0].navigation().getSelectedIndex());
                box[0].setSearch("090A", true);
                box[0].navigation().reveal(1);
                box[0].findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(10, box[0].search().getCurrentHit());
                assertEquals(10, box[0].navigation().getSelectedIndex());
                box[0].setSearch("0405", true);
                box[0].navigation().reveal(9);
                box[0].findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].search().getCurrentHit());
                assertEquals(9, box[0].navigation().getSelectedIndex());
                box[0].findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].search().getCurrentHit());
                assertEquals(9, box[0].navigation().getSelectedIndex());
            });
        }
    }

    @Test
    void stringSearchStopsAtTheRecordAndFollowsTheCharset() throws Exception {
        byte[] data = { (byte) 0x82, (byte) 0xA0, (byte) 0x82, (byte) 0xA0 };
        Charset ms932 = Charset.forName("MS932");
        try (EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 2, ms932, () -> {
                });
                box[0] = grid;
                grid.setSearch("あ", false);
                grid.changeSelection(0, 1, false, false);
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.SELECT_BG(), paint(grid, 0, 1));
                grid.setCharset(StandardCharsets.UTF_8);
                assertEquals(-1, grid.search().getCurrentHit());
                assertEquals(grid.getBackground(), paint(grid, 0, 0));
                grid.setCharset(ms932);
                grid.setSearch("あ", false);
                grid.geometry().rewrap(1);
                grid.clearSelection();
                assertEquals(grid.getBackground(), paint(grid, 0, 0));
                grid.navigation().reveal(0);
                grid.setSearch(new String(Character.toChars(0x1F600)), false);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> assertEquals(0, box[0].navigation().getSelectedIndex()));
        }
    }

    @Test
    void visibleHitsArePaintedWithoutStoringEveryMatch() throws Exception {
        int width = 32;
        int size = width * 400;
        AtomicInteger reads = new AtomicInteger();
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }

            public byte get(long index) {
                reads.incrementAndGet();
                return 0x11;
            }
        }, new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, width, () -> {
                });
                box[0] = grid;
                grid.setSearch("11", true);
                reads.set(0);
                for (int col = 0; col < width; col++)
                    grid.prepareRenderer(grid.getCellRenderer(0, col), 0, col);
                assertTrue(reads.get() > 0 && reads.get() < width * 8);
                assertTrue(grid.search().paintSpan() > 0 && grid.search().paintSpan() <= width);
                assertEquals(0, grid.search().getRetainedHitCount());
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, box[0].navigation().getSelectedIndex());
                assertEquals(1, box[0].search().getRetainedHitCount());
                box[0].findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(1, box[0].navigation().getSelectedIndex());
                assertEquals(1, box[0].search().getRetainedHitCount());
                assertTrue(box[0].search().paintSpan() <= width);
            });
        }
    }

    @Test
    void editedBytesAreSearchedAgainInsteadOfAStoredHit() throws Exception {
        try (EditSession session = new EditSession(ByteSource.of(new byte[] { 0x0A, 0x00, 0x0A, 0x00 }),
                new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {
                });
                box[0] = grid;
                grid.setSearch("0A", true);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                grid.changeSelection(0, 1, false, false);
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 2));
                session.overwrite(0, (byte) 0x00);
                assertEquals(GridPalette.LIGHT.CHANGED_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 2));
            });
        }
    }

    @Test
    void escapeAndAChangedSessionDoNotApplyTheOldSearch() throws Exception {
        long size = 80_000;
        AtomicInteger reads = new AtomicInteger();
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }

            public byte get(long index) {
                if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
                reads.incrementAndGet();
                return index == size - 1 ? (byte) 0x5A : 0;
            }
        }, new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            AtomicInteger chunks = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 64, () -> {
                });
                box[0] = grid;
                grid.search().setBudget(500);
                grid.navigation().reveal(0);
                grid.setSearch("5A", true);
                reads.set(0);
                grid.search().setChunkHook(() -> {
                    if (chunks.incrementAndGet() == 2) press(grid, KeyStroke.getKeyStroke("ESCAPE"));
                });
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, box[0].navigation().getSelectedIndex());
                assertTrue(reads.get() < 5_000, "reads=" + reads.get());
                box[0].search().setChunkHook(null);
                box[0].search().setBudget((int) size);
                box[0].findNext();
            });
            finishSearch(box[0]);
            assertEquals(size - 1, onEdt(box[0], grid -> grid.navigation().getSelectedIndex()));

            chunks.set(0);
            SwingUtilities.invokeAndWait(() -> {
                box[0].navigation().reveal(0);
                box[0].search().setBudget(500);
                box[0].search().setChunkHook(() -> {
                    if (chunks.incrementAndGet() == 2) session.overwrite(0, (byte) 0x01);
                });
                box[0].findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, box[0].navigation().getSelectedIndex());
                box[0].setSearch("00", true);
                box[0].setSearch("5A", true);
                box[0].navigation().reveal(0);
                chunks.set(0);
                box[0].search().setChunkHook(() -> {
                    if (chunks.incrementAndGet() == 2) box[0].setSearch("FF", true);
                });
                box[0].findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, box[0].navigation().getSelectedIndex());
                assertEquals(-1, box[0].search().getCurrentHit());
                box[0].search().setChunkHook(null);
                box[0].search().setBudget((int) size);
                box[0].setSearch("5A", true);
                box[0].navigation().reveal(0);
                box[0].search().setBeforeMatch(() -> session.overwrite(1, (byte) 0x02));
                box[0].findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, box[0].navigation().getSelectedIndex());
                assertNotEquals(size - 1, box[0].search().getCurrentHit());
                assertEquals(0x02, session.get(1));
                box[0].search().setBeforeMatch(null);
                chunks.set(0);
                box[0].search().setChunkHook(() -> {
                    if (chunks.incrementAndGet() == 2) box[0].geometry().rewrap(32);
                });
                box[0].setSearch("00", true);
                box[0].setSearch("5A", true);
                box[0].navigation().reveal(0);
                box[0].search().setBudget(500);
                box[0].findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> assertEquals(0, box[0].navigation().getSelectedIndex()));
        }
    }

    @Test
    void escapeAndAChangedSessionDoNotApplyTheOldBackwardSearch() throws Exception {
        long size = 80_000;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }

            public byte get(long index) {
                if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
                return index == 0 ? (byte) 0x5A : 0;
            }
        }, new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            AtomicInteger chunks = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 64, () -> {
                });
                box[0] = grid;
                grid.navigation().reveal(size - 1);
                grid.search().setBudget(500);
                grid.setSearch("5A", true);
                grid.search().setChunkHook(() -> {
                    if (chunks.incrementAndGet() == 2) press(grid, KeyStroke.getKeyStroke("ESCAPE"));
                });
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].search().getCurrentHit());
                assertEquals(size - 1, box[0].navigation().getSelectedIndex());
                assertFalse(box[0].search().isRunning());
            });

            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                grid.search().setChunkHook(null);
                chunks.set(0);
                grid.search().setChunkHook(() -> {
                    if (chunks.incrementAndGet() == 2) session.overwrite(size - 2, (byte) 0x01);
                });
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].search().getCurrentHit());
                assertEquals(size - 1, box[0].navigation().getSelectedIndex());
            });

            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                grid.search().setChunkHook(null);
                grid.search().setBudget((int) size);
                grid.search().setBeforeMatch(() -> session.overwrite(1, (byte) 0x02));
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].search().getCurrentHit());
                assertEquals(size - 1, box[0].navigation().getSelectedIndex());
                assertEquals(0x02, session.get(1));
                box[0].search().setBeforeMatch(null);
            });
        }
    }

    @Test
    void escapeKeepsConfirmedHighlightsAndTheQuery() throws Exception {
        Charset ms932 = Charset.forName("MS932");
        byte[] word = RecordText.encode("日本語", ms932);
        assertNotNull(word);
        int width = word.length + 1;
        byte[] data = new byte[width * 2];
        System.arraycopy(word, 0, data, 0, word.length);
        System.arraycopy(word, 0, data, width, word.length);
        try (EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, width, ms932, () -> {
                });
                box[0] = grid;
                grid.setSearch("日本語", false);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(0, grid.search().getCurrentHit());
                assertEquals("日本語", grid.search().getQuery());
                assertFalse(grid.search().isHex());
                grid.changeSelection(0, width - 1, false, false);
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, word.length - 1));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, word.length - 1));
                assertEquals(grid.getBackground(), paint(grid, 1, width - 1));
                press(grid, KeyStroke.getKeyStroke("ESCAPE"));
                assertEquals("日本語", grid.search().getQuery());
                assertEquals(0, grid.search().getCurrentHit());
                assertEquals(width - 1, grid.navigation().getSelectedIndex());
                assertFalse(grid.search().isRunning());
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, 0));
                press(grid, KeyStroke.getKeyStroke('A'));
                assertEquals("A_", grid.getValueAt(0, width - 1));
                press(grid, KeyStroke.getKeyStroke("ESCAPE"));
                assertNotEquals("A_", grid.getValueAt(0, width - 1));
                assertEquals(0, session.get(width - 1));
                assertEquals("日本語", grid.search().getQuery());
                assertEquals(0, grid.search().getCurrentHit());
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 1, word.length - 1));
            });
        }
    }

    @Test
    void escapeAbortsTheWalkAndKeepsTheConfirmedHighlight() throws Exception {
        long size = 80_000;
        int width = 8;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }

            public byte get(long index) {
                if (index == 0 || index == 1 || index == 16 || index == size - 1) return 0x11;
                return 0;
            }
        }, new MemoryClipboard())) {
            HexGrid[] box = new HexGrid[1];
            AtomicInteger chunks = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, width, () -> {
                });
                box[0] = grid;
                grid.navigation().reveal(16);
                grid.setSearch("11", true);
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(16, grid.search().getCurrentHit());
                assertEquals(16, grid.navigation().getSelectedIndex());
                assertEquals("11", grid.search().getQuery());
                grid.changeSelection(2, 1, false, false);
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 2, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 1));
                grid.changeSelection(2, 0, false, false);
                grid.search().setBudget(500);
                grid.search().setChunkHook(() -> {
                    if (chunks.incrementAndGet() == 2) press(grid, KeyStroke.getKeyStroke("ESCAPE"));
                });
                grid.findNext();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = box[0];
                assertEquals(2, chunks.get());
                assertEquals(16, grid.navigation().getSelectedIndex());
                assertEquals(16, grid.search().getCurrentHit());
                assertEquals("11", grid.search().getQuery());
                assertFalse(grid.search().isRunning());
                grid.changeSelection(2, 1, false, false);
                assertEquals(GridPalette.LIGHT.CURRENT_HIT_BG(), paint(grid, 2, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 0));
                assertEquals(GridPalette.LIGHT.HIT_BG(), paint(grid, 0, 1));
                assertNotEquals(size - 1, grid.navigation().getSelectedIndex());
            });
        }
    }

    private static Color paint(HexGrid grid, int row, int col) {
        return grid.prepareRenderer(grid.getCellRenderer(row, col), row, col).getBackground();
    }

    private static long onEdt(HexGrid grid, java.util.function.ToLongFunction<HexGrid> read) throws Exception {
        long[] value = new long[1];
        SwingUtilities.invokeAndWait(() -> value[0] = read.applyAsLong(grid));
        return value[0];
    }

    private static void finishSearch(HexGrid grid) throws Exception {
        boolean[] done = { false };
        for (int i = 0; i < 100_000 && !done[0]; i++) {
            SwingUtilities.invokeAndWait(() -> {
                if (grid.search().getFailure() != null) throw new AssertionError(grid.search().getFailure());
                done[0] = !grid.search().isRunning();
            });
        }
        assertTrue(done[0], "search still running");
    }

    private static JScrollPane show(HexGrid grid, int width, int height) {
        JScrollPane pane = new JScrollPane(grid);
        pane.setSize(width, height);
        pane.doLayout();
        return pane;
    }

    private static long shownRow(HexGrid grid, JScrollPane pane, int width) {
        int y = pane.getViewport().getViewPosition().y;
        return grid.navigation().indexAt(0, 0) / width + (long) y / grid.getRowHeight();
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
        for (int i = 0; i < out.length; i++)
            out[i] = session.get(i);
        return out;
    }

    private static GridInput.CharacterInput characterInput(HexGrid grid) {
        return (GridInput.CharacterInput) grid.getInputMethodRequests();
    }

}
