package jp.recordhex.ui;

import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.Rectangle;
import javax.swing.JComponent;

/** Paints only the row numbers in the scroll pane's visible range. */
final class GridRowHeader extends JComponent {
    private static final int PADDING = 6;
    private final HexGrid grid;

    GridRowHeader(HexGrid grid) { this.grid = grid; }

    void refresh() {
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        var font = grid.getTableHeader().getFont();
        int digits = Long.toString(Math.max(1, grid.recordCount())).length();
        int digitWidth = "0123456789".chars().map(getFontMetrics(font)::charWidth).max().orElseThrow();
        return new Dimension(digits * digitWidth + 2 * PADDING, grid.getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Rectangle clip = g.getClipBounds();
        g.setColor(grid.getTableHeader().getBackground());
        g.fillRect(clip.x, clip.y, clip.width, clip.height);
        int first = grid.rowAtPoint(new Point(0, clip.y));
        if (first < 0) return;
        g.setFont(grid.getTableHeader().getFont());
        var metrics = g.getFontMetrics();
        for (int row = first; row < grid.getRowCount(); row++) {
            Rectangle cell = grid.getCellRect(row, 0, true);
            if ((long) cell.y >= (long) clip.y + clip.height) break;
            String number = Long.toString(grid.rowNumber(row));
            g.setColor(grid.getGridColor());
            g.drawLine(0, cell.y + cell.height - 1, getWidth() - 1, cell.y + cell.height - 1);
            g.setColor(grid.getTableHeader().getForeground());
            g.drawString(number, getWidth() - PADDING - metrics.stringWidth(number),
                    cell.y + (cell.height - metrics.getHeight()) / 2 + metrics.getAscent());
        }
    }
}
