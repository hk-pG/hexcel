package jp.hexcel.ui.grid;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.RowWindow;
import jp.hexcel.core.WrapLayout;
import jp.hexcel.ui.grid.GridViewState.Selection;
import jp.hexcel.ui.grid.GridViewState.SelectionState;

import java.awt.Rectangle;
import javax.swing.SwingConstants;
import javax.swing.table.AbstractTableModel;

/** Moves the logical caret and keeps Swing selection in sync with the visible row window. */
final class GridNavigation {
    private final HexGrid grid;
    private final EditSession session;
    private final GridViewState viewState;
    private final SelectionState selection;

    GridNavigation(HexGrid grid, EditSession session, GridViewState viewState) {
        this.grid = grid;
        this.session = session;
        this.viewState = viewState;
        selection = viewState.getSelectionState();
    }

    void reveal(long index) {
        if (index < 0 || index >= session.size()) return;
        viewState.discardPendingView();
        selection.discardRetainedSelection();
        long first = grid.geometry().getWindow().first();
        int row = grid.geometry().getWindow().reveal(grid.geometry().getLayout().row(index));
        if (grid.geometry().getWindow().first() != first) {
            grid.input().cancelInput();
            ((AbstractTableModel) grid.getModel()).fireTableDataChanged();
            grid.rowHeader().refresh();
        }
        int col = grid.geometry().getLayout().column(index);
        selection.clearOffscreenCaret();
        grid.changeSelection(row, col, false, false);
        grid.scrollRectToVisible(grid.getCellRect(row, col, true));
    }

    void moveRow(int direction) {
        Selection selected = selection.capture();
        long logicalRow = selected.rows().first();
        if (logicalRow < 0) return;
        int column = (int) Math.max(0, selected.columns().first());
        if (session.size() == 0) return;
        WrapLayout layout = grid.geometry().getLayout();
        long lastRow = layout.row(session.size() - 1);
        long nextRow = Math.max(0, Math.min(lastRow, logicalRow + direction));
        long firstByte = layout.index(nextRow, 0, session.size());
        if (firstByte >= 0) reveal(firstByte + Math.min(column, session.size() - firstByte - 1));
    }

    /** Keeps the caret on the same logical byte while the display range moves by {@code rows}. */
    void slide(long rows) {
        Selection selected = selection.capture();
        long logicalRow = selected.rows().first();
        int column = (int) Math.max(0, selected.columns().first());
        if (grid.geometry().getWindow().scrollBy(rows) == 0) return;
        selection.discardRetainedSelection();
        // Caret placement may scroll Swing's view. Restore this table setting even if it fails.
        boolean auto = grid.getAutoscrolls();
        grid.setAutoscrolls(false);
        try {
            if (logicalRow >= 0) placeCaret(logicalRow, column);
            grid.rowHeader().repaint();
            grid.repaint();
        } finally {
            grid.setAutoscrolls(auto);
        }
    }

    Selection selection() { return selection.capture(); }

    long getSelectedIndex() { return selection.selectedIndex(grid.geometry().getLayout(), session.size()); }

    String positionSummary() {
        return GridPositionSummary.format(grid.geometry().getLayout(), session.size(), getSelectedIndex(), selection());
    }

    boolean hasLogicalSelection() {
        return session.size() > 0 && getSelectedIndex() >= 0;
    }

    void clearLogicalSelection() {
        selection.clearOffscreenCaret();
        grid.clearSelection();
    }

    private void placeCaret(long logicalRow, int column) {
        column = Math.min(Math.max(0, column), grid.geometry().getLayout().width() - 1);
        int row = grid.geometry().getWindow().view(logicalRow);
        if (row < 0) {
            selection.setOffscreenCaret(logicalRow, column);
            grid.clearSelection();
            return;
        }
        selection.clearOffscreenCaret();
        grid.changeSelection(row, column, false, false);
    }

    static int unitIncrement(HexGrid grid, int increment, Rectangle visibleRect, int orientation, int direction) {
        RowWindow window = grid.geometry() == null ? null : grid.geometry().getWindow();
        if (orientation == SwingConstants.VERTICAL && direction < 0 && increment <= 0
                && visibleRect != null && visibleRect.y <= 0 && window != null && window.first() > 0) {
            return Math.max(1, grid.getRowHeight());
        }
        return increment;
    }

    long indexAt(int row, int col) {
        RowWindow window = grid.geometry().getWindow();
        if (row < 0 || row >= window.size() || col < 0) return -1;
        return grid.geometry().getLayout().index(window.logical(row), col, session.size());
    }
}
