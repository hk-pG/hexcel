package jp.recordhex.ui;

import jp.recordhex.core.WrapLayout;

import java.awt.Point;
import java.awt.Rectangle;
import java.awt.im.InputContext;
import java.nio.charset.Charset;

final class GridInputHost implements GridInput.Host {
    private final HexGrid grid;
    private final GridPreview preview;
    private final Runnable onChange;

    GridInputHost(HexGrid grid, GridPreview preview, Runnable onChange) {
        this.grid = grid;
        this.preview = preview;
        this.onChange = onChange;
    }

    @Override
    public long selectedIndex() { return grid.navigation().getSelectedIndex(); }

    @Override
    public int recordWidth() { return grid.geometry().getLayout().width(); }

    @Override
    public Charset charset() { return grid.charset(); }

    @Override
    public GridInput.CaretGeometry caretGeometry(long index) {
        WrapLayout layout = grid.geometry().getLayout();
        int row = grid.geometry().getWindow().view(layout.row(index));
        if (row < 0) return null;
        Rectangle cell = grid.getCellRect(row, layout.column(index), false);
        GridMetrics metrics = grid.geometry().getMetrics();
        return new GridInput.CaretGeometry(metrics, metrics.previewBand(cell, true));
    }

    @Override
    public Point screenOrigin() { return grid.isShowing() ? grid.getLocationOnScreen() : null; }

    @Override
    public void endComposition() {
        InputContext context = grid.getInputContext();
        if (context != null) context.endComposition();
    }

    @Override
    public void reveal(long index) { grid.navigation().reveal(index); }

    @Override
    public void repaint() { grid.repaint(); }

    @Override
    public void invalidatePreview() { preview.invalidate(); }

    @Override
    public void dataChanged() { onChange.run(); }
}
