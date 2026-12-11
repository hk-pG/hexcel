package jp.recordhex.ui;

import jp.recordhex.ui.GridViewState.Selection;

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
    public Selection selection() { return grid.selection(); }

    @Override
    public int recordWidth() { return grid.wrapLayout().width(); }

    @Override
    public void cancelInput() { grid.cancelInput(); }

    @Override
    public void invalidatePreview() { preview.invalidate(); }

    @Override
    public void resetSearchMatches() { search.resetMatches(); }

    @Override
    public void adoptSize() { grid.adoptSize(); }

    @Override
    public void clearLogicalSelection() { grid.clearLogicalSelection(); }

    @Override
    public void reveal(long index) { grid.reveal(index); }

    @Override
    public void repaint() { grid.repaint(); }
}
