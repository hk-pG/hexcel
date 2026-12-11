package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.ui.GridCellRenderer.CellState;
import jp.recordhex.ui.GridSearch.PaintHit;

/** Reads the edit, preview, and search state needed to render one cell. */
final class GridCellValues {
    private final HexGrid grid;
    private final EditSession session;
    private final GridInput input;
    private final GridSearch search;

    GridCellValues(HexGrid grid, EditSession session, GridInput input, GridSearch search) {
        this.grid = grid;
        this.session = session;
        this.input = input;
        this.search = search;
    }

    CellState cellState(int row, int column, boolean tableFocused) {
        long index = grid.navigation().indexAt(row, column);
        PaintHit hit = search.paintHit(index, grid.geometry().getLayout());
        boolean editing = input.inputAt(index);
        boolean changed = index >= 0 && session.changed(index);
        String text = input.compositionAt(index);
        if (text.isEmpty() && grid.previewVisible() && index >= 0) text = grid.previewAt(row, column);
        return new CellState(grid.geometry().getMetrics(), grid.palette(), grid.previewVisible(), text, editing,
                index < 0, hit,
                changed,
                input.inputFrame(index, grid.previewVisible(), tableFocused));
    }
}
