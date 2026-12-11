package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.RowWindow;
import jp.recordhex.core.WrapLayout;

import java.awt.Dimension;
import java.awt.Font;
import java.util.Objects;
import java.util.function.IntConsumer;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;

/** Owns the record layout, virtual row window and Swing dimensions for a grid. */
final class GridGeometry {
    private final HexGrid grid;
    private final EditSession session;
    private final GridViewState viewState;
    private final GridPreview preview;
    private final GridSearch search;
    private final IntConsumer setTableRowHeight;

    private WrapLayout layout;
    private RowWindow window;
    private long laidOutBytes = -1;
    private GridMetrics metrics;
    private GridDisplay display = GridDisplay.SYSTEM;
    private GridFonts fonts = GridFonts.system();

    GridGeometry(HexGrid grid, EditSession session, GridViewState viewState, GridPreview preview, GridSearch search,
            IntConsumer setTableRowHeight) {
        this.grid = grid;
        this.session = session;
        this.viewState = viewState;
        this.preview = preview;
        this.search = search;
        this.setTableRowHeight = setTableRowHeight;
    }

    GridDisplay getDisplay() { return display; }

    GridMetrics getMetrics() { return metrics; }

    WrapLayout getLayout() { return layout; }

    RowWindow getWindow() { return window; }

    /** Font catalog used to resolve the configured family; injected in tests. */
    void setFonts(GridFonts fonts) {
        GridEventWiring.requireEdt();
        this.fonts = Objects.requireNonNull(fonts);
        refreshMetrics(null, null);
    }

    void applyDisplay(GridDisplay next) {
        GridEventWiring.requireEdt();
        if (display.equals(Objects.requireNonNull(next))) return;
        grid.input().cancelInput();
        display = next;
        refreshMetrics(null, null);
    }

    void refreshMetrics() {
        refreshMetrics(metrics.dataFont(), metrics.headingFont());
    }

    void refreshMetrics(Font dataOverride, Font headingOverride) {
        GridEventWiring.requireEdt();
        if (viewState.isGeometryChanging()) return;
        GridMetrics next = resolveMetrics(dataOverride, headingOverride);
        viewState.resize(() -> installDimensions(next, false), grid::repaint);
    }

    void resizeRows(int rowHeight) {
        GridEventWiring.requireEdt();
        GridMetrics next = metrics.withRowHeight(rowHeight);
        viewState.resize(() -> installDimensions(next, false), grid::repaint);
    }

    static int getRecordWidth(GridGeometry geometry) {
        return geometry == null || geometry.layout == null ? 0 : geometry.layout.width();
    }

    long getRecordCount() { return layout.rows(session.size()); }

    private GridMetrics resolveMetrics(Font dataOverride, Font headingOverride) {
        return GridMetrics.resolve(grid, display, fonts, dataOverride, headingOverride,
                layout.width(), getRecordCount(), grid.previewVisible(),
                grid.columnNames().hasVisibleNames(layout.width()));
    }

    private void installDimensions(GridMetrics next, boolean rewrap) {
        metrics = next;
        grid.setFont(metrics.dataFont());
        grid.getTableHeader().setFont(metrics.headingFont());
        grid.setIntercellSpacing(new Dimension(GridMetrics.GRID_LINE, GridMetrics.GRID_LINE));
        if (rewrap || grid.getRowHeight() != metrics.rowHeight()) setTableRowHeight.accept(metrics.rowHeight());
        if (rewrap) {
            window = new RowWindow(getRecordCount(), grid.getRowHeight());
            grid.setModel(new GridTableModel(grid, session, grid.input()));
            grid.setCellSelectionEnabled(true);
            grid.setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
        } else {
            resizeWindow();
        }
        if (rewrap || grid.getColumnModel().getColumn(0).getWidth() != metrics.columnWidth())
            GridAppearance.resizeColumns(grid, metrics.columnWidth());
        grid.getTableHeader().revalidate();
        grid.getTableHeader().repaint();
        grid.rowHeader().refresh();
        grid.revalidate();
        JScrollPane pane = GridScrollingHost.enclosingScrollPane(grid);
        if (pane != null) pane.revalidate();
    }

    private void resizeWindow() {
        RowWindow resized = new RowWindow(getRecordCount(), grid.getRowHeight());
        resized.scrollBy(window.first());
        boolean changed = resized.first() != window.first() || resized.size() != window.size();
        window = resized;
        if (changed) ((AbstractTableModel) grid.getModel()).fireTableDataChanged();
    }

    void rewrap(int width) {
        GridEventWiring.requireEdt();
        WrapLayout next = new WrapLayout(width);
        search.widthChanged();
        long anchor = layout == null ? 0 : Math.max(0, grid.navigation().getSelectedIndex());
        grid.input().cancelInput();
        viewState.getSelectionState().clearOffscreenCaret();
        viewState.getSelectionState().discardRetainedSelection();
        layout = next;
        Font dataFont = metrics == null ? null : metrics.dataFont();
        Font headingFont = metrics == null ? null : metrics.headingFont();
        GridMetrics nextMetrics = resolveMetrics(dataFont, headingFont);
        viewState.rewrap(() -> installDimensions(nextMetrics, true), () -> grid.navigation().reveal(anchor),
                grid::repaint);
        preview.invalidate();
        laidOutBytes = session.size();
    }

    /** Rebuilds the row window after a splice. Byte positions stay with WrapLayout. */
    void adoptSize() {
        if (session.size() == laidOutBytes) return;
        window = new RowWindow(getRecordCount(), metrics.rowHeight());
        // Clear JTable's per-row size cache after changes to the model's row count.
        setTableRowHeight.accept(metrics.rowHeight());
        laidOutBytes = session.size();
        preview.invalidate();
        viewState.getSelectionState().discardRetainedSelection();
        ((AbstractTableModel) grid.getModel()).fireTableDataChanged();
        GridMetrics next = metrics.withRecordCount(getRecordCount());
        viewState.resize(() -> installDimensions(next, false), grid::repaint);
    }
}
