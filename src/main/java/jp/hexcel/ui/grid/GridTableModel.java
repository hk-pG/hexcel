package jp.hexcel.ui.grid;

import jp.hexcel.core.edit.EditSession;

import java.io.UncheckedIOException;
import java.util.HexFormat;
import javax.swing.table.AbstractTableModel;

/** Exposes the current row window as hexadecimal cells, including uncommitted input. */
final class GridTableModel extends AbstractTableModel {
    private final HexGrid grid;
    private final EditSession session;
    private final GridInput input;

    GridTableModel(HexGrid grid, EditSession session, GridInput input) {
        this.grid = grid;
        this.session = session;
        this.input = input;
    }

    @Override
    public int getRowCount() { return grid.geometry().getWindow().size(); }

    @Override
    public int getColumnCount() { return grid.geometry().getLayout().width(); }

    @Override
    public String getColumnName(int column) {
        return GridColumnNames.headerText(column, grid.columnNames().get(column));
    }

    @Override
    public Object getValueAt(int row, int column) {
        long index = grid.navigation().indexAt(row, column);
        if (index < 0) return "";
        String pending = input.pendingHex(index);
        if (pending != null) return pending;
        try {
            return HexFormat.of().withUpperCase().toHexDigits(session.get(index));
        } catch (UncheckedIOException e) {
            return GridCellRenderer.UNREADABLE;
        }
    }
}
