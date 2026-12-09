package jp.recordhex.ui;

import jp.recordhex.ui.GridSearch.PaintHit;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Rectangle;
import javax.swing.JTable;
import javax.swing.table.DefaultTableCellRenderer;

/** Paints the data cell using the current display and edit state supplied by the grid. */
final class GridCellRenderer extends DefaultTableCellRenderer {
    static final String UNREADABLE = "!";

    enum Frame {
        NONE, CHARACTER, HEX
    }

    record CellState(GridMetrics metrics, GridPalette palette, boolean previewVisible, String characterText,
            boolean input, boolean empty, PaintHit hit, boolean changed, Frame frame) {
    }

    @FunctionalInterface
    interface CellStateProvider {
        CellState forCell(int row, int column, boolean tableFocused);
    }

    private final CellStateProvider states;
    private CellState cellState;
    private String hexText = "";

    GridCellRenderer(CellStateProvider states) {
        this.states = states;
    }

    @Override
    public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
            int row, int column) {
        super.getTableCellRendererComponent(table, value, selected, focus, row, column);
        if (table.getFont() != null) setFont(table.getFont());
        cellState = states.forCell(row, column, table.hasFocus());
        // The native border paints after paintComponent and could cover the input frame.
        if (cellState.previewVisible()) setBorder(null);
        setHorizontalAlignment(CENTER);
        hexText = value == null ? "" : value.toString();
        GridPalette palette = cellState.palette();
        Color background = palette.background(table.getBackground(), cellState.input(), selected, cellState.empty(),
                cellState.hit() == PaintHit.CURRENT, cellState.hit() == PaintHit.OTHER, cellState.changed(),
                "FF".equals(hexText));
        setBackground(background);
        setForeground(palette == GridPalette.LIGHT && background.equals(table.getBackground())
                ? table.getForeground()
                : palette.INK());
        setToolTipText(UNREADABLE.equals(value) ? "ファイルを読み取れません" : null);
        setText("");
        return this;
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (cellState == null) return;
        GridMetrics metrics = cellState.metrics();
        Color hexInk = cellState.palette().hexInk(hexText, getForeground());
        Rectangle cell = new Rectangle(0, 0, getWidth(), getHeight());
        if (!cellState.previewVisible()) {
            metrics.paintData(g, hexText, cell, hexInk, false);
            return;
        }
        Rectangle top = metrics.previewBand(cell, true);
        Rectangle bottom = metrics.previewBand(cell, false);
        metrics.paintData(g, cellState.characterText(), top, getForeground(), true);
        metrics.paintData(g, hexText, bottom, hexInk, true);
        if (cellState.frame() != Frame.NONE) {
            boolean frameTop = cellState.frame() == Frame.CHARACTER;
            drawFrame(g, frameTop ? top : bottom, frameTop);
        }
    }

    /** One-pixel ring inside the input-receiving band, clear of text and grid lines. */
    private void drawFrame(Graphics g, Rectangle band, boolean top) {
        int inset = GridMetrics.FRAME_INSET;
        g.setColor(cellState.palette().INPUT_FRAME());
        int bottomInset = top ? 0 : inset;
        g.drawRect(band.x + inset, band.y + inset, band.width - 2 * inset - 1,
                band.height - inset - bottomInset - 1);
    }
}
