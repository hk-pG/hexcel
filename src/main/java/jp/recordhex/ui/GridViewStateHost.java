package jp.recordhex.ui;

import jp.recordhex.core.RowWindow;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;

final class GridViewStateHost implements GridViewState.Host {
    private final HexGrid grid;

    GridViewStateHost(HexGrid grid) {
        this.grid = grid;
    }

    @Override
    public RowWindow window() { return grid.geometry() == null ? null : grid.geometry().getWindow(); }

    @Override
    public ListSelectionModel getRowSelection() { return grid.getSelectionModel(); }

    @Override
    public ListSelectionModel getColumnSelection() { return grid.getColumnModel().getSelectionModel(); }

    @Override
    public JViewport viewport() { return GridScrollingHost.enclosingViewport(grid); }

    @Override
    public JScrollPane scrollPane() { return GridScrollingHost.enclosingScrollPane(grid); }

    @Override
    public Dimension getPreferredSize() { return grid.getPreferredSize(); }

    @Override
    public int getRowHeight() { return grid.getRowHeight(); }

    @Override
    public int getColumnCount() { return grid.getColumnCount(); }

    @Override
    public int rowAt(Point point) { return grid.rowAtPoint(point); }

    @Override
    public int columnAt(Point point) { return grid.columnAtPoint(point); }

    @Override
    public Rectangle cellBounds(int row, int column) { return grid.getCellRect(row, column, true); }

    @Override
    public void scrollWindowForRestore(long rows) {
        if (grid.geometry().getWindow().scrollBy(rows) != 0)
            ((AbstractTableModel) grid.getModel()).fireTableDataChanged();
    }
}
