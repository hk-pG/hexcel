package jp.recordhex.ui;

import jp.recordhex.core.RowWindow;

import javax.swing.JScrollPane;
import javax.swing.JViewport;

final class GridScrollingHost implements GridScrolling.Host {
    private final HexGrid grid;

    GridScrollingHost(HexGrid grid) {
        this.grid = grid;
    }

    @Override
    public RowWindow window() { return grid.rowWindow(); }

    @Override
    public JViewport viewport() { return grid.enclosingViewport(); }

    @Override
    public JScrollPane scrollPane() { return grid.enclosingScrollPane(); }

    @Override
    public int rowHeight() { return grid.getRowHeight(); }

    @Override
    public int height() { return grid.getHeight(); }

    @Override
    public int preferredHeight() { return grid.getPreferredSize().height; }

    @Override
    public boolean updatingTheme() { return grid.isUpdatingTheme(); }

    @Override
    public void slide(long rows) { grid.slide(rows); }
}
