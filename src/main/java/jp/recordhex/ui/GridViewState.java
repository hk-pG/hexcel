package jp.recordhex.ui;

import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import javax.swing.DefaultListSelectionModel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.ChangeListener;
import jp.recordhex.core.RowWindow;
import jp.recordhex.core.WrapLayout;

/** Captures and restores logical selection and viewport position on the EDT. */
final class GridViewState {
    interface Host {
        RowWindow window();

        ListSelectionModel getRowSelection();

        ListSelectionModel getColumnSelection();

        JViewport viewport();

        JScrollPane scrollPane();

        Dimension getPreferredSize();

        int getRowHeight();

        int getColumnCount();

        int rowAt(Point point);

        int columnAt(Point point);

        Rectangle cellBounds(int row, int column);

        /** Moves the current window and notifies the table model if its origin changed. */
        void scrollWindowForRestore(long rows);
    }

    private final Host host;
    private final GridScrolling scrolling;
    private final SelectionState selection;
    private boolean rebuilding;
    private boolean updatingTheme;
    private ViewPosition pendingView;
    private Selection themeSelection;
    private JViewport trackedViewport;
    private boolean viewRestoreQueued;
    private final ChangeListener viewportChange = event -> queueRestore();

    GridViewState(Host host, GridScrolling scrolling) {
        this.host = host;
        this.scrolling = scrolling;
        selection = new SelectionState(host);
    }

    boolean isUpdatingTheme() { return updatingTheme; }

    boolean isGeometryChanging() { return rebuilding || updatingTheme; }

    /** Captures logical geometry before Swing installs the new UI delegates. */
    void beginThemeUpdate() {
        if (updatingTheme) return;
        if (pendingView == null) pendingView = ViewPosition.capture(host);
        themeSelection = selection.capture();
        updatingTheme = true;
    }

    void finishThemeUpdate(Runnable refreshMetrics) {
        updatingTheme = false;
        try {
            refreshMetrics.run();
        } finally {
            themeSelection = null;
        }
    }

    void resize(Runnable update, Runnable repaint) {
        if (pendingView == null) pendingView = ViewPosition.capture(host);
        Selection saved = themeSelection == null ? selection.capture() : themeSelection;
        duringGeometryUpdate(() -> {
            update.run();
            applyPendingView();
            selection.restore(saved);
            repaint.run();
        });
        queueRestore();
    }

    void rewrap(Runnable update, Runnable reveal, Runnable repaint) {
        discardPendingView();
        duringGeometryUpdate(() -> {
            update.run();
            reveal.run();
            repaint.run();
        });
        queueRestore();
    }

    /** Ignore selection notifications during geometry updates. GridScrolling owns the nested boundary guard. */
    private void duringGeometryUpdate(Runnable update) {
        rebuilding = true;
        try {
            scrolling.withoutBoundaryScroll(update);
        } finally {
            rebuilding = false;
        }
    }

    void discardPendingView() { pendingView = null; }

    SelectionState getSelectionState() { return selection; }

    record Axis(long first, long last, long anchor, long lead) {
        static Axis capture(ListSelectionModel model, long origin) {
            return new Axis(at(model.getMinSelectionIndex(), origin), at(model.getMaxSelectionIndex(), origin),
                    at(model.getAnchorSelectionIndex(), origin), at(model.getLeadSelectionIndex(), origin));
        }

        static Axis single(long index) { return new Axis(index, index, index, index); }

        private static long at(int index, long origin) { return index < 0 ? -1 : origin + index; }

        void restore(DefaultListSelectionModel model, long origin, int size) {
            // This axis owns the adjusting flag while restoring its selection, anchor and lead.
            model.setValueIsAdjusting(true);
            try {
                long from = Math.max(0, first - origin);
                long to = Math.min(size - 1L, last - origin);
                if (first >= 0 && from <= to)
                    model.setSelectionInterval((int) from, (int) to);
                else
                    model.clearSelection();
                model.setAnchorSelectionIndex(view(anchor, origin, size));
                model.moveLeadSelectionIndex(view(lead, origin, size));
            } finally {
                model.setValueIsAdjusting(false);
            }
        }

        private static int view(long position, long origin, int size) {
            return position < 0 || size == 0 ? -1
                    : (int) Math.max(0, Math.min(size - 1L, position - origin));
        }
    }

    record Selection(Axis rows, Axis columns) {
    }

    private JViewport layoutViewport() {
        JScrollPane pane = host.scrollPane();
        JViewport viewport = host.viewport();
        if (pane == null || viewport == null || !pane.isVisible() || pane.getWidth() <= 0 || pane.getHeight() <= 0)
            return null;
        pane.doLayout();
        viewport.doLayout();
        return viewport;
    }

    private void applyPendingView() {
        if (pendingView == null) return;
        JViewport viewport = layoutViewport();
        if (viewport == null) return;
        Dimension extent = viewport.getExtentSize();
        if (extent.width <= 0 || extent.height <= 0) return;
        ViewPosition position = pendingView;
        pendingView = null;
        position.restore(host, viewport, extent);
    }

    // Owns the reservation. Recheck the saved position and read the current viewport on the EDT.
    void queueRestore() {
        if (pendingView == null || viewRestoreQueued || isGeometryChanging()) return;
        viewRestoreQueued = true;
        SwingUtilities.invokeLater(() -> {
            viewRestoreQueued = false;
            if (pendingView == null) return;
            Selection saved = selection.capture();
            duringGeometryUpdate(() -> {
                applyPendingView();
                if (pendingView == null) selection.restore(saved);
            });
        });
    }

    // HexGrid signals parent changes. This object owns the listener on the current viewport.
    void trackViewport() {
        JViewport viewport = host.viewport();
        if (viewport == trackedViewport) return;
        if (trackedViewport != null) trackedViewport.removeChangeListener(viewportChange);
        trackedViewport = viewport;
        if (viewport != null) viewport.addChangeListener(viewportChange);
    }

    /** Owns the logical counterpart of Swing's row and column selections. */
    static final class SelectionState {
        private final Host host;
        private Selection retainedSelection;
        private Cell offscreenCaret;

        SelectionState(Host host) {
            this.host = host;
        }

        void discardRetainedSelection() { retainedSelection = null; }

        void setOffscreenCaret(long row, int column) { offscreenCaret = new Cell(row, column); }

        void clearOffscreenCaret() { offscreenCaret = null; }

        void selectionChanged() {
            discardRetainedSelection();
            if (host.getRowSelection().getMinSelectionIndex() >= 0
                    && host.getColumnSelection().getMinSelectionIndex() >= 0)
                clearOffscreenCaret();
        }

        private record Cell(long row, int column) {
        }

        long selectedIndex(WrapLayout layout, long size) {
            if (retainedSelection != null && retainedSelection.columns().first() >= 0)
                return layout.index(retainedSelection.rows().first(), (int) retainedSelection.columns().first(), size);
            int row = host.getRowSelection().getMinSelectionIndex();
            int column = host.getColumnSelection().getMinSelectionIndex();
            if (row >= 0 && column >= 0) {
                RowWindow window = host.window();
                return row < window.size() ? layout.index(window.logical(row), column, size) : -1;
            }
            if (offscreenCaret == null || layout == null) return -1;
            return layout.index(offscreenCaret.row(), offscreenCaret.column(), size);
        }

        Selection capture() {
            if (retainedSelection != null) return retainedSelection;
            if (offscreenCaret != null) {
                return new Selection(Axis.single(offscreenCaret.row()), Axis.single(offscreenCaret.column()));
            }
            return new Selection(Axis.capture(host.getRowSelection(), host.window().first()),
                    Axis.capture(host.getColumnSelection(), 0));
        }

        void restore(Selection selection) {
            RowWindow window = host.window();
            Axis rows = selection.rows();
            Axis columns = selection.columns();
            rows.restore((DefaultListSelectionModel) host.getRowSelection(), window.first(), window.size());
            columns.restore((DefaultListSelectionModel) host.getColumnSelection(), 0, host.getColumnCount());
            window = host.window();
            boolean caretOutside = rows.first() >= 0 && window.view(rows.first()) < 0 && columns.first() >= 0;
            offscreenCaret = caretOutside ? new Cell(rows.first(), (int) columns.first()) : null;
            retainedSelection = outsideWindow(window, rows.first()) || outsideWindow(window, rows.last())
                    || outsideWindow(window, rows.anchor()) || outsideWindow(window, rows.lead()) ? selection : null;
        }

        private static boolean outsideWindow(RowWindow window, long row) { return row >= 0 && window.view(row) < 0; }
    }

    /** The logical top-left cell and its pixel offsets before a change of dimensions. */
    private record ViewPosition(long row, int column, int dx, int dy) {
        static ViewPosition capture(Host host) {
            JViewport viewport = host.viewport();
            if (viewport == null) return null;
            Point point = viewport.getViewPosition();
            int row = host.rowAt(point);
            int column = host.columnAt(point);
            if (column < 0) column = 0;
            Rectangle cell = host.cellBounds(Math.max(0, row), column);
            RowWindow window = host.window();
            return new ViewPosition(row < 0 ? window.first() : window.logical(row), column,
                    point.x - cell.x, row < 0 ? 0 : point.y - cell.y);
        }

        void restore(Host host, JViewport viewport, Dimension extent) {
            int visibleColumn = Math.min(column, host.getColumnCount() - 1);
            Rectangle cell = host.cellBounds(0, visibleColumn);
            int x = cell.x + clampView(dx, cell.width - 1);
            int stride = host.getRowHeight();
            Dimension preferred = host.getPreferredSize();
            int maxY = Math.max(0, preferred.height - extent.height);
            int offset = clampView(dy, stride - 1);
            long lastTopRow = Math.max(0, (maxY - offset) / stride);
            RowWindow window = host.window();
            long targetOrigin = Math.clamp(window.first(), Math.max(0, row - lastTopRow), row);
            host.scrollWindowForRestore(targetOrigin - window.first());
            int visibleRow = Math.max(0, host.window().view(row));
            int y = host.cellBounds(visibleRow, visibleColumn).y + offset;
            viewport.setViewPosition(new Point(clampView(x, Math.max(0, preferred.width - extent.width)),
                    clampView(y, maxY)));
        }

        private static int clampView(int viewY, int maxY) {
            return Math.max(0, Math.min(maxY, viewY));
        }
    }
}
