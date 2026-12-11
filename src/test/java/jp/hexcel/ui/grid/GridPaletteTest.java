package jp.hexcel.ui.grid;

import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Color;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GridPaletteTest {
    @Test
    void contrastAndEveryBackgroundPriorityInBothPalettes() {
        for (GridPalette p : List.of(GridPalette.LIGHT, GridPalette.DARK)) {
            Color[] backgrounds = { p.INPUT_BG(), p.SELECT_BG(), p.EMPTY_BG(), p.CURRENT_HIT_BG(),
                    p.HIT_BG(), p.CHANGED_BG(), p.FF_BG(), p.BACKGROUND() };
            for (Color bg : backgrounds) {
                if (p == GridPalette.DARK) {
                    assertTrue(contrast(p.INK(), bg) >= 4.5, "text on " + bg);
                    assertTrue(contrast(p.ZERO_INK(), bg) >= 4.5, "00 on " + bg);
                }
                assertTrue(contrast(p.INPUT_FRAME(), bg) >= 3, "frame on " + bg);
            }
            assertTrue(contrast(p.HEADER_INK(), p.HEADER_BG()) >= 4.5);
            for (int mask = 0; mask < 128; mask++) {
                boolean[] flags = new boolean[7];
                Color expected = p.BACKGROUND();
                for (int i = 6; i >= 0; i--) {
                    flags[i] = (mask & (1 << i)) != 0;
                    if (flags[i]) expected = backgrounds[i];
                }
                assertEquals(expected, p.background(p.BACKGROUND(), flags[0], flags[1], flags[2],
                        flags[3], flags[4], flags[5], flags[6]));
            }
        }
    }

    @Test
    void actualGridPaintingAndHeaderUseBothPalettes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (GridPalette p : List.of(GridPalette.LIGHT, GridPalette.DARK)) {
                try (EditSession session = new EditSession(ByteSource.of(new byte[] { 0, -1, 1 }),
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    grid.applyPalette(p);
                    grid.setSize(grid.getPreferredSize());
                    grid.clearSelection();
                    assertEquals(p.BACKGROUND(), cellColor(grid, 0));
                    assertEquals(p.FF_BG(), cellColor(grid, 1));
                    assertEquals(p.EMPTY_BG(), cellColor(grid, 3));
                    session.overwrite(1, (byte) 2);
                    assertEquals(p.CHANGED_BG(), cellColor(grid, 1));
                    grid.setSearch("02", true);
                    grid.findNext();
                    drainEvents();
                    grid.clearSelection();
                    assertEquals(p.CURRENT_HIT_BG(), cellColor(grid, 1));
                    grid.changeSelection(0, 1, false, false);
                    assertEquals(p.SELECT_BG(), cellColor(grid, 1));
                    var key = KeyStroke.getKeyStroke('4');
                    grid.getActionMap().get(grid.getInputMap().get(key)).actionPerformed(
                            new java.awt.event.ActionEvent(grid, 0, "hex"));
                    assertEquals(p.INPUT_BG(), cellColor(grid, 1));
                    grid.input().cancelInput();
                    grid.clearSelection();
                    grid.setSearch("", true);
                    session.undo();
                    assertEquals(p.FF_BG(), cellColor(grid, 1));
                    var image = new java.awt.image.BufferedImage(grid.getWidth(), grid.getHeight(),
                            java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var graphics = image.createGraphics();
                    grid.paint(graphics);
                    graphics.dispose();
                    var rect = grid.getCellRect(0, 0, true);
                    assertEquals(p.GRID().getRGB(), image.getRGB(rect.width - 1, rect.height - 1));
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    @Test
    void inputFrameStaysInTheReceivingHalfInBothThemes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (GridPalette palette : List.of(GridPalette.LIGHT, GridPalette.DARK)) {
                try (EditSession session = new EditSession(ByteSource.of(new byte[] { 65, 66 }),
                        new MemoryClipboard())) {
                    HexGrid grid = new HexGrid(session, 2, () -> {
                    });
                    grid.applyPalette(palette);
                    grid.setSize(grid.getPreferredSize());
                    grid.doLayout();
                    grid.navigation().reveal(0);
                    grid.simulateFocus(true);
                    var image = new java.awt.image.BufferedImage(grid.getWidth(), grid.getHeight(),
                            java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var g = image.createGraphics();
                    grid.paint(g);
                    g.dispose();
                    var cell = grid.getCellRect(0, 0, false);
                    int top = 0, bottom = 0;
                    for (int y = 0; y < cell.height; y++) {
                        for (int x = 0; x < cell.width; x++) {
                            if (image.getRGB(cell.x + x, cell.y + y) == palette.INPUT_FRAME().getRGB()) {
                                if (y < cell.height / 2)
                                    top++;
                                else
                                    bottom++;
                            }
                        }
                    }
                    assertEquals(0, top);
                    assertTrue(bottom > 0);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    private static void drainEvents() {
        var loop = java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
        SwingUtilities.invokeLater(loop::exit);
        assertTrue(loop.enter());
    }

    private static Color cellColor(HexGrid grid, int column) {
        var renderer = grid.prepareRenderer(grid.getCellRenderer(0, column), 0, column);
        if (grid.palette() == GridPalette.DARK) assertEquals(grid.palette().INK(), renderer.getForeground());
        return renderer.getBackground();
    }

    private static double contrast(Color a, Color b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }

    private static double luminance(Color c) {
        return .2126 * channel(c.getRed()) + .7152 * channel(c.getGreen()) + .0722 * channel(c.getBlue());
    }

    private static double channel(int value) {
        double v = value / 255.0;
        return v <= .04045 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4);
    }
}
