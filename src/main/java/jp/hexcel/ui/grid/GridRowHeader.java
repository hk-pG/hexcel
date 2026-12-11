package jp.hexcel.ui.grid;

import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Point;
import java.awt.Rectangle;
import javax.swing.JComponent;

/** Paints only the row numbers in the scroll pane's visible range. */
final class GridRowHeader extends JComponent {
    private final HexGrid grid;

    GridRowHeader(HexGrid grid) { this.grid = grid; }

    void refresh() {
        revalidate();
        repaint();
    }

    long rowNumber(int viewRow) { return grid.geometry().getWindow().logical(viewRow) + 1; }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(grid.geometry().getMetrics().rowHeaderWidth(), grid.getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Rectangle clip = g.getClipBounds();
        g.setColor(grid.getTableHeader().getBackground());
        g.fillRect(clip.x, clip.y, clip.width, clip.height);
        int first = grid.rowAtPoint(new Point(0, clip.y));
        if (first < 0) return;
        GridMetrics metrics = grid.geometry().getMetrics();
        g.setFont(metrics.headingFont());
        for (int row = first; row < grid.getRowCount(); row++) {
            Rectangle cell = grid.getCellRect(row, 0, true);
            if ((long) cell.y >= (long) clip.y + clip.height) break;
            String number = Long.toString(rowNumber(row));
            g.setColor(grid.getGridColor());
            g.drawLine(0, cell.y + cell.height - 1, getWidth() - 1, cell.y + cell.height - 1);
            g.setColor(grid.getTableHeader().getForeground());
            g.drawString(number, getWidth() - GridMetrics.ROW_HEADER_PADDING - metrics.headings().stringWidth(number),
                    cell.y + metrics.rowNumberBaseline(cell.height));
        }
    }
}
