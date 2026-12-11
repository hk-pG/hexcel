package jp.hexcel.ui.grid;

import jp.hexcel.ui.grid.GridViewState.Selection;

final class GridEditsHost implements GridEdits.Host {
    private final HexGrid grid;
    private final GridPreview preview;
    private final GridSearch search;

    GridEditsHost(HexGrid grid, GridPreview preview, GridSearch search) {
        this.grid = grid;
        this.preview = preview;
        this.search = search;
    }

    @Override
    public Selection selection() { return grid.navigation().selection(); }

    @Override
    public int recordWidth() { return grid.geometry().getLayout().width(); }

    @Override
    public void cancelInput() { grid.input().cancelInput(); }

    @Override
    public void invalidatePreview() { preview.invalidate(); }

    @Override
    public void resetSearchMatches() { search.resetMatches(); }

    @Override
    public void adoptSize() { grid.geometry().adoptSize(); }

    @Override
    public void clearLogicalSelection() { grid.navigation().clearLogicalSelection(); }

    @Override
    public void reveal(long index) { grid.navigation().reveal(index); }

    @Override
    public void repaint() { grid.repaint(); }
}
