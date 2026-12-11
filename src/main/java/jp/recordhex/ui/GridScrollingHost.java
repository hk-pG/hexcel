package jp.recordhex.ui;

import jp.recordhex.core.RowWindow;

import java.awt.Container;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.JViewport;

final class GridScrollingHost implements GridScrolling.Host {
    private final HexGrid grid;

    GridScrollingHost(HexGrid grid) {
        this.grid = grid;
    }

    @Override
    public RowWindow window() { return grid.geometry() == null ? null : grid.geometry().getWindow(); }

    @Override
    public JViewport viewport() { return enclosingViewport(grid); }

    @Override
    public JScrollPane scrollPane() { return enclosingScrollPane(grid); }

    @Override
    public int rowHeight() { return grid.getRowHeight(); }

    @Override
    public int height() { return grid.getHeight(); }

    @Override
    public int preferredHeight() { return grid.getPreferredSize().height; }

    @Override
    public boolean updatingTheme() { return grid.viewState().isUpdatingTheme(); }

    @Override
    public void slide(long rows) { grid.navigation().slide(rows); }

    static JScrollPane enclosingScrollPane(JTable table) {
        Container parent = SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
        return parent instanceof JScrollPane pane ? pane : null;
    }

    static JViewport enclosingViewport(JTable table) {
        Container parent = table.getParent();
        return parent instanceof JViewport viewport ? viewport : null;
    }
}
