package jp.hexcel.ui.grid;

/** Connects the Swing column header to the grid's display geometry and tab-local names. */
final class GridColumnHeaderAccess implements GridColumnHeader.Access {
    private final HexGrid grid;

    GridColumnHeaderAccess(HexGrid grid) {
        this.grid = grid;
    }

    @Override
    public GridMetrics metrics() {
        // JTable creates the header before the HexGrid constructor initializes its geometry.
        return grid.geometry() == null ? null : grid.geometry().getMetrics();
    }

    @Override
    public GridPalette palette() { return grid.palette(); }

    @Override
    public String columnName(int column) { return grid.columnNames().get(column); }

    @Override
    public GridNamedRanges ranges() { return grid.columnNames().ranges(); }

    @Override
    public boolean canEditName(int column) {
        return column >= 0 && column < GridGeometry.getRecordWidth(grid.geometry());
    }

    @Override
    public void setColumnName(int column, String name) { grid.columnNames().updateHeader(column, name); }
}
