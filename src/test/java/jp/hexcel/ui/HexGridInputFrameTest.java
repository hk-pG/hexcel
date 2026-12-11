package jp.hexcel.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.awt.Font;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;

/** EDT painting and interaction tests for the input-mode frame (#56). */
class HexGridInputFrameTest {
    private static final int FRAME = GridPalette.LIGHT.INPUT_FRAME().getRGB() & 0xffffff;
    private static final int SELECT = GridPalette.LIGHT.SELECT_BG().getRGB() & 0xffffff;
    private static final int INPUT = GridPalette.LIGHT.INPUT_BG().getRGB() & 0xffffff;

    @Test
    void frameWrapsOnlyTheInputReceivingHalfOfTheSelectedCell() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(ascii(8), 4);
            grid.navigation().reveal(0);
            Rectangle cell = grid.getCellRect(0, 0, true);

            // Not focused: no frame.
            BufferedImage before = render(grid);
            assertEquals(0, framePixels(before, cell, Half.TOP) + framePixels(before, cell, Half.BOTTOM));

            grid.simulateFocus(true);
            // Default hex input: bottom half framed, top half not, no other cell framed.
            BufferedImage hex = render(grid);
            assertEquals(0, framePixels(hex, cell, Half.TOP), "hex mode must not frame the top half");
            assertTrue(framePixels(hex, cell, Half.BOTTOM) > 0, "hex mode frames the bottom half");
            assertFramedCellOnly(hex, grid, cell, Half.BOTTOM);

            // Character preview on, no preview hides nothing yet; other cells are not framed.
            Rectangle other = grid.getCellRect(0, 1, true);
            assertEquals(0, framePixels(hex, other, Half.TOP) + framePixels(hex, other, Half.BOTTOM));

            // Selection color is unaffected; frame is a separate layer, not on the top half in hex mode.
            assertTrue(selectionPixels(hex, cell) > 0, "selection color still applied");
            assertEquals(0, framePixels(hex, cell, Half.TOP));
        });
    }

    @Test
    void clickingTopThenBottomOfSameCellSwitchesFrameBeforeInput() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[8]), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);
            grid.simulateFocus(true);
            Rectangle cell = grid.getCellRect(0, 0, false);

            // Click top half -> character input + top frame.
            click(grid, cell, Half.TOP);
            BufferedImage top = render(grid);
            Rectangle cellRect = grid.getCellRect(0, 0, true);
            assertTrue(framePixels(top, cellRect, Half.TOP) > 0, "character mode frames the top half");
            assertEquals(0, framePixels(top, cellRect, Half.BOTTOM), "character mode must not frame the bottom half");
            assertEquals(0, grid.navigation().getSelectedIndex());

            // Same cell, click bottom half -> hex input + bottom frame, before any key.
            click(grid, cell, Half.BOTTOM);
            BufferedImage bottom = render(grid);
            assertTrue(framePixels(bottom, cellRect, Half.BOTTOM) > 0, "hex mode frames the bottom half");
            assertEquals(0, framePixels(bottom, cellRect, Half.TOP), "hex mode must not frame the top half");
            assertEquals(0, grid.navigation().getSelectedIndex(), "frame switches before input on the same cell");

            // Click top again -> back to character.
            click(grid, cell, Half.TOP);
            BufferedImage again = render(grid);
            assertTrue(framePixels(again, cellRect, Half.TOP) > 0);
            assertEquals(0, framePixels(again, cellRect, Half.BOTTOM));
        });
    }

    @Test
    void frameMatchesActualInputTargetForTopAndBottom() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[8]), new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);
            grid.simulateFocus(true);
            Rectangle cell = grid.getCellRect(0, 0, false);
            Rectangle cellRect = grid.getCellRect(0, 0, true);

            // Completion condition: top half half-width 'A' writes 0x41 immediately.
            click(grid, cell, Half.TOP);
            assertTrue(framePixels(render(grid), cellRect, Half.TOP) > 0, "framed half is the input half");
            type(grid, 'A');
            assertEquals(0x41, session.get(0) & 0xff);
            assertEquals(1, grid.navigation().getSelectedIndex(), "caret advances after character input");

            // Bottom half 'A' then 'B' -> hex nibbles -> 0xAB.
            grid.navigation().reveal(0);
            session.overwrite(0, (byte) 0x00);
            cell = grid.getCellRect(0, 0, false);
            cellRect = grid.getCellRect(0, 0, true);
            click(grid, cell, Half.BOTTOM);
            assertTrue(framePixels(render(grid), cellRect, Half.BOTTOM) > 0, "framed half is the input half");
            type(grid, 'A');
            // After first hex digit the framed cell is still the input target (uncommitted nibble).
            assertTrue(framePixels(render(grid), cellRect, Half.BOTTOM) > 0);
            assertEquals(INPUT,
                    render(grid).getRGB(cellRect.x + 2, cellRect.y + cellRect.height * 3 / 4)
                            & 0xffffff);
            type(grid, 'B');
            assertEquals(0xAB, session.get(0) & 0xff);
        });
    }

    @Test
    void rectangularSelectionFramesOnlyTheSingleInputCell() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(ascii(32), 8);
            grid.simulateFocus(true);
            grid.changeSelection(0, 1, false, false);
            grid.changeSelection(1, 2, false, true);
            assertTrue(grid.getSelectedRows().length > 1 || grid.getSelectedColumns().length > 1);
            long target = grid.navigation().getSelectedIndex();
            assertEquals(1, target, "input applies to top-left of rectangle");

            BufferedImage img = render(grid);
            assertTrue(framePixels(img, grid.getCellRect(0, 1, true), Half.BOTTOM) > 0, "top-left input cell framed");
            assertTrue(framePixels(img, grid.getCellRect(0, 1, true), Half.TOP)
                    + framePixels(img, grid.getCellRect(0, 1, true), Half.BOTTOM) == framePixelsInCell(img,
                            grid.getCellRect(0, 1, true)),
                    "only this cell has a frame");
            // No frame on any other selected cell.
            for (int r = 0; r < 2; r++) {
                for (int c = 1; c <= 2; c++) {
                    if (r == 0 && c == 1) continue;
                    Rectangle other = grid.getCellRect(r, c, true);
                    assertEquals(0, framePixelsInCell(img, other), "no frame on rectangle cell (" + r + "," + c + ")");
                }
            }
        });
    }

    @Test
    void keyMovementScrollFocusAndPreviewToggleKeepFrameOnActualTarget() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(ascii(64), 8);
            grid.simulateFocus(true);
            grid.navigation().reveal(0);
            assertTrue(framePixelsInCell(render(grid), grid.getCellRect(0, 0, true)) > 0);

            // Arrow key movement: frame follows, no stale frame at old position.
            press(grid, KeyStroke.getKeyStroke("RIGHT"));
            BufferedImage moved = render(grid);
            assertEquals(1, grid.navigation().getSelectedIndex());
            assertEquals(0, framePixelsInCell(moved, grid.getCellRect(0, 0, true)), "old cell clears");
            assertTrue(framePixelsInCell(moved, grid.getCellRect(0, 1, true)) > 0, "new cell framed");
            press(grid, KeyStroke.getKeyStroke("DOWN"));
            BufferedImage down = render(grid);
            assertEquals(9, grid.navigation().getSelectedIndex());
            assertEquals(0, framePixelsInCell(down, grid.getCellRect(0, 1, true)));
            assertTrue(framePixelsInCell(down, grid.getCellRect(1, 1, true)) > 0);

            // Focus movement: no frame when grid lacks input focus; restored on focus.
            grid.simulateFocus(false);
            assertEquals(0, totalFramePixels(render(grid)), "no frame without input focus");
            grid.simulateFocus(true);
            assertTrue(totalFramePixels(render(grid)) > 0, "frame returns with input focus");

            // Character preview off -> no half frame, plain square hex cell.
            grid.setPreviewVisible(false);
            BufferedImage square = render(grid);
            assertEquals(0, totalFramePixels(square), "no frame when preview off");
            assertFalse(grid.previewVisible());
            grid.setPreviewVisible(true);
            assertTrue(totalFramePixels(render(grid)) > 0, "frame returns when preview on");
        });
    }

    @Test
    void noFrameOnTrailingEmptyCellOrOffscreenSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Width 4, size 3 -> trailing padding cell (0,3) at index -1.
            HexGrid grid = grid(new byte[] { 0x41, 0x42, 0x43 }, 4);
            grid.simulateFocus(true);
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);

            grid.changeSelection(0, 3, false, false);
            assertEquals(-1, grid.navigation().getSelectedIndex(), "trailing empty cell not editable");
            BufferedImage padded = render(grid);
            assertEquals(0, totalFramePixels(padded), "no frame on padding cell");
            // padding is not framed even on a selected cell
            Rectangle pad = grid.getCellRect(0, 3, true);
            assertEquals(0, framePixelsInCell(padded, pad));

            // Selected logical cell scrolled offscreen -> nothing rendered, no frame.
            HexGrid big = grid(ascii(256), 8);
            big.simulateFocus(true);
            JComponent scroll = new javax.swing.JScrollPane(big);
            scroll.setSize(200, 60);
            scroll.doLayout();
            big.navigation().reveal(0);
            // slide far down so the selection leaves the visible window
            for (int i = 0; i < 4; i++)
                press(big, KeyStroke.getKeyStroke("PAGE_DOWN"));
            BufferedImage scrolled = render(big);
            // any frame that is drawn must sit on a rendered cell whose index == selectedIndex
            assertFramedCellOnly(scrolled, big, null, null);
        });
    }

    @Test
    void frameIsSeparateFromBackgroundColorPriority() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EditSession session = new EditSession(ByteSource.of(new byte[] { 0x41, 0x42, 0x43, 0x44 }),
                    new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);
            session.overwrite(0, (byte) 0x42); // changed byte on selected cell
            Rectangle cell = grid.getCellRect(0, 0, true);

            BufferedImage without = render(grid); // no focus -> no frame
            grid.simulateFocus(true);
            BufferedImage with = render(grid); // frame added

            // Frame is a separate layer: every non-frame pixel is byte-identical, so existing
            // selection / input / search / changed / FF background priority is untouched.
            assertTrue(framePixelsInCell(with, cell) > 0, "frame added");
            for (int y = cell.y; y < cell.y + cell.height; y++) {
                for (int x = cell.x; x < cell.x + cell.width; x++) {
                    int after = with.getRGB(x, y) & 0xffffff;
                    if (after == FRAME) continue;
                    assertEquals(without.getRGB(x, y) & 0xffffff, after, "pixel changed at " + x + "," + y);
                }
            }
        });
    }

    private static int selectionPixels(BufferedImage img, Rectangle cell) {
        int count = 0;
        int x1 = Math.min(img.getWidth(), cell.x + cell.width);
        int y1 = Math.min(img.getHeight(), cell.y + cell.height);
        for (int y = Math.max(0, cell.y); y < y1; y++) {
            for (int x = Math.max(0, cell.x); x < x1; x++) {
                if ((img.getRGB(x, y) & 0xffffff) == SELECT) count++;
            }
        }
        return count;
    }

    @Test
    void frameDoesNotCoverTextOrGridLines() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Build same grid; render with and without frame; assert no ink pixel is lost and grid lines intact.
            EditSession session = new EditSession(
                    ByteSource.of(new byte[] { 0x41, 0x67, (byte) 0xC4, 0x20, (byte) 0xFF, 0x00, 0x42, 0x43 }),
                    new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 8, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.navigation().reveal(0);
            Rectangle cell = grid.getCellRect(0, 0, true);

            BufferedImage without = render(grid);
            grid.simulateFocus(true);
            BufferedImage with = render(grid);

            int ink = GridPalette.LIGHT.INK().getRGB() & 0xffffff;
            int gridLine = grid.getGridColor().getRGB() & 0xffffff;
            // every ink pixel present without frame remains when framed
            for (int y = cell.y; y < cell.y + cell.height; y++) {
                for (int x = cell.x; x < cell.x + cell.width; x++) {
                    if ((without.getRGB(x, y) & 0xffffff) == ink) {
                        assertEquals(ink, with.getRGB(x, y) & 0xffffff,
                                "text pixel not covered by frame at " + x + "," + y);
                    }
                }
            }
            // grid line at cell right edge and bottom edge intact
            assertEquals(gridLine, with.getRGB(cell.x + cell.width - 1, cell.y + cell.height / 2) & 0xffffff);
            assertEquals(gridLine, with.getRGB(cell.x + cell.width / 2, cell.y + cell.height - 1) & 0xffffff);
            // frame pixels are inside the cell, not on existing grid lines
            assertTrue(framePixelsInCell(with, cell) > 0);
        });
    }

    @Test
    void previewFitsDifferentFontsAndKeepsTextInBothInputBands() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HexGrid grid = grid(new byte[] { 0x5F, 0x42 }, 2);
            grid.simulateFocus(true);
            for (Font font : new Font[] {
                    new Font(Font.DIALOG, Font.PLAIN, 12),
                    new Font(Font.SERIF, Font.BOLD, 30)
            }) {
                grid.setFont(font);
                grid.setSize(grid.getPreferredSize());
                grid.doLayout();
                Rectangle cell = grid.getCellRect(0, 0, false);
                assertTrue(cell.height / 2 >= grid.getFontMetrics(font).getHeight() + 6, font.toString());

                grid.simulateFocus(false);
                BufferedImage unfocused = render(grid);
                grid.simulateFocus(true);
                for (Half half : Half.values()) {
                    click(grid, cell, half);
                    BufferedImage framed = render(grid);
                    assertTrue(framePixels(framed, cell, half) > 0);
                    assertTextPreserved(unfocused, framed, cell, Half.TOP, font);
                    assertTextPreserved(unfocused, framed, cell, Half.BOTTOM, font);
                }
                grid.setPreviewVisible(false);
                assertEquals(grid.getColumnModel().getColumn(0).getWidth(), grid.getRowHeight());
                grid.setPreviewVisible(true);
            }
        });
    }

    @Test
    void nativeFocusBorderCannotPaintOverPreview() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String key = "Table.focusCellHighlightBorder";
            // A conspicuously thick Look and Feel border would cover the Hex band.
            var old = UIManager.put(key, BorderFactory.createMatteBorder(0, 0, 12, 0, Color.MAGENTA));
            try {
                HexGrid grid = grid(ascii(2), 2);
                var renderer = grid.getCellRenderer(0, 0);
                var cell = (JComponent) renderer.getTableCellRendererComponent(
                        grid, grid.getValueAt(0, 0), false, true, 0, 0);
                assertNull(cell.getBorder(), "preview draws its own input frame");
                grid.setPreviewVisible(false);
                renderer.getTableCellRendererComponent(grid, grid.getValueAt(0, 0), false, true, 0, 0);
                assertSame(UIManager.getBorder(key), cell.getBorder(), "Hex-only focus uses the Look and Feel");
            } finally {
                UIManager.put(key, old);
            }
        });
    }

    private static void assertTextPreserved(BufferedImage before, BufferedImage after, Rectangle cell,
            Half half, Font font) {
        int mid = cell.y + cell.height / 2;
        int y0 = half == Half.TOP ? cell.y : mid;
        int y1 = half == Half.TOP ? mid : cell.y + cell.height;
        int frameBottom = y1 - (half == Half.TOP ? 1 : 2);
        int x1 = cell.x + cell.width;
        int count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = cell.x; x < x1; x++) {
                int pixel = before.getRGB(x, y);
                // Antialiased glyphs may contain only blends of the text and selection colors.
                if ((pixel & 0xffffff) == SELECT) continue;
                assertTrue(x > cell.x + 1 && x < x1 - 2 && y > y0 + 1 && y < frameBottom,
                        "text extends outside the frame at " + x + ", " + y + " in " + half + " for " + font);
                assertEquals(pixel, after.getRGB(x, y), "frame covers ink at " + x + ", " + y);
                count++;
            }
        }
        assertTrue(count > 0, "expected visible text in " + half + " for " + font);
    }

    @Test
    void topHalfBoundaryIsSharedByClickAndFrame() throws Exception {
        // pure boundary: cell split at vertical middle, renderer-relative and table-relative agree
        assertTrue(GridEventWiring.topHalf(new Rectangle(10, 20, 28, 38), 20 + 18));
        assertFalse(GridEventWiring.topHalf(new Rectangle(10, 20, 28, 38), 20 + 19));
        assertEquals(19, GridMetrics.bandBoundary(38));
        assertEquals(18, GridMetrics.bandBoundary(37));
        // clicking exactly at boundary goes to bottom half (matches renderer bottom-half start)
        Rectangle cell = new Rectangle(0, 0, 28, 38);
        assertTrue(GridEventWiring.topHalf(cell, GridMetrics.bandBoundary(cell.height) - 1));
        assertFalse(GridEventWiring.topHalf(cell, GridMetrics.bandBoundary(cell.height)));
    }

    @Test
    void emptyHalfStillShowsFrame() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // MS932 2-byte char: continuation cell has empty top half; and 0x20 space has space shown...
            // Use UTF-8 multibyte where continuation byte has blank character line.
            EditSession session = new EditSession(ByteSource.of(new byte[] { (byte) 0x82, (byte) 0xA0, 0x41, 0x42 }),
                    new MemoryClipboard());
            HexGrid grid = new HexGrid(session, 4, () -> {
            });
            grid.setSize(grid.getPreferredSize());
            grid.doLayout();
            grid.simulateFocus(true);
            grid.navigation().reveal(1); // continuation byte cell, empty top half
            Rectangle cell = grid.getCellRect(0, 1, true);
            // top half frame in character mode
            Rectangle rendererCell = grid.getCellRect(0, 1, false);
            click(grid, rendererCell, Half.TOP);
            BufferedImage img = render(grid);
            assertTrue(framePixels(img, cell, Half.TOP) > 0, "frame shown even when top half text is empty");
        });
    }

    // ---- helpers ----

    private enum Half {
        TOP, BOTTOM
    }

    private static HexGrid grid(byte[] data, int width) {
        EditSession session = new EditSession(ByteSource.of(data), new MemoryClipboard());
        HexGrid grid = new HexGrid(session, width, () -> {
        });
        grid.setSize(grid.getPreferredSize());
        grid.doLayout();
        grid.navigation().reveal(0);
        return grid;
    }

    private static byte[] ascii(int n) {
        byte[] data = new byte[n];
        Arrays.fill(data, (byte) 0x41);
        return data;
    }

    private static void click(HexGrid grid, Rectangle cell, Half half) {
        int x = cell.x + Math.max(1, cell.width / 2);
        int y = half == Half.TOP ? cell.y + Math.max(1, cell.height / 4) : cell.y + cell.height * 3 / 4;
        GridEventWiring.applyMousePress(grid, grid.input(),
                new MouseEvent(grid, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                        0, x, y, 1, false, MouseEvent.BUTTON1));
    }

    private static void type(HexGrid grid, char c) {
        grid.processKeyEvent(new KeyEvent(grid, KeyEvent.KEY_TYPED, System.currentTimeMillis(),
                0, KeyEvent.VK_UNDEFINED, c));
    }

    private static void press(HexGrid grid, KeyStroke key) {
        for (int condition : new int[] { JComponent.WHEN_FOCUSED, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT }) {
            Object binding = grid.getInputMap(condition).get(key);
            if (binding != null) {
                var action = grid.getActionMap().get(binding);
                assertNotNull(action, binding.toString());
                action.actionPerformed(new java.awt.event.ActionEvent(grid, 0, ""));
                return;
            }
        }
        fail("unbound " + key);
    }

    private static BufferedImage render(HexGrid grid) {
        int w = Math.max(1, grid.getWidth());
        int h = Math.max(1, grid.getHeight());
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        try {
            grid.paint(g);
        } finally {
            g.dispose();
        }
        return img;
    }

    /** Count frame-colored pixels inside the given half of {@code cell}. */
    private static int framePixels(BufferedImage img, Rectangle cell, Half half) {
        int count = 0;
        int mid = cell.y + cell.height / 2;
        int y0 = half == Half.TOP ? cell.y : mid;
        int y1 = half == Half.TOP ? mid : cell.y + cell.height;
        int x1 = Math.min(img.getWidth(), cell.x + cell.width);
        int yEnd = Math.min(img.getHeight(), y1);
        for (int y = Math.max(0, y0); y < yEnd; y++) {
            for (int x = Math.max(0, cell.x); x < x1; x++) {
                if ((img.getRGB(x, y) & 0xffffff) == FRAME) count++;
            }
        }
        return count;
    }

    private static int framePixelsInCell(BufferedImage img, Rectangle cell) {
        return framePixels(img, cell, Half.TOP) + framePixels(img, cell, Half.BOTTOM);
    }

    private static int totalFramePixels(BufferedImage img) {
        int count = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if ((img.getRGB(x, y) & 0xffffff) == FRAME) count++;
            }
        }
        return count;
    }

    /** Any frame drawn must be inside a rendered cell whose index equals selectedIndex. */
    private static void assertFramedCellOnly(BufferedImage img, HexGrid grid, Rectangle expectedCell,
            Half expectedHalf) {
        long target = grid.navigation().getSelectedIndex();
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if ((img.getRGB(x, y) & 0xffffff) != FRAME) continue;
                int row = grid.rowAtPoint(new java.awt.Point(x, y));
                int col = grid.columnAtPoint(new java.awt.Point(x, y));
                assertTrue(row >= 0 && col >= 0, "frame pixel outside any cell at " + x + "," + y);
                assertEquals(target, grid.navigation().indexAt(row, col), "frame only on input target cell");
                if (expectedCell != null) {
                    assertTrue(expectedCell.contains(x, y), "frame inside expected cell");
                }
            }
        }
        if (expectedHalf != null) {
            Rectangle cell = grid.getCellRect(grid.getSelectedRow(), grid.getSelectedColumn(), true);
            assertTrue(framePixels(img, cell, expectedHalf) > 0);
        }
    }
}
