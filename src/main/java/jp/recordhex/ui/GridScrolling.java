package jp.recordhex.ui;

import java.awt.Point;
import java.awt.event.MouseWheelEvent;
import javax.swing.BoundedRangeModel;
import javax.swing.DefaultBoundedRangeModel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import jp.recordhex.core.RowWindow;

/** Moves between the Swing pixel view and the current logical row window on the EDT. */
final class GridScrolling {
    interface Host {
        RowWindow window();

        JViewport viewport();

        JScrollPane scrollPane();

        int rowHeight();

        int height();

        int preferredHeight();

        boolean updatingTheme();

        /** Slides the window, restores the logical caret and refreshes the table and row header. */
        void slide(long rows);
    }

    private final Host host;
    private boolean scrolling;

    GridScrolling(Host host) {
        this.host = host;
    }

    /**
     * Suspends boundary scrolling for a geometry update or deferred restore run by GridViewState.
     * GridScrolling owns this guard and restores its previous value even on failure.
     */
    void withoutBoundaryScroll(Runnable update) {
        boolean wasScrolling = scrolling;
        scrolling = true;
        try {
            update.run();
        } finally {
            scrolling = wasScrolling;
        }
    }

    /** Wheel and scrollbar requests past the int-sized view slide the logical origin by whole rows. */
    void scrollWheel(MouseWheelEvent event) {
        if (event.isShiftDown()) {
            forwardWheel(event);
            return;
        }
        int rows = event.getScrollType() == MouseWheelEvent.WHEEL_BLOCK_SCROLL
                ? event.getWheelRotation() * pageRows()
                : event.getUnitsToScroll();
        scrollRows(rows);
        event.consume();
    }

    private void forwardWheel(MouseWheelEvent event) {
        JScrollPane pane = host.scrollPane();
        if (pane == null) return;
        pane.dispatchEvent(new MouseWheelEvent(pane, event.getID(), event.getWhen(), event.getModifiersEx(),
                event.getX(), event.getY(), event.getXOnScreen(), event.getYOnScreen(), event.getClickCount(),
                event.isPopupTrigger(), event.getScrollType(), event.getScrollAmount(),
                event.getWheelRotation(), event.getPreciseWheelRotation()));
    }

    private void scrollRows(int rows) {
        if (scrolling || rows == 0 || emptyWindow()) return;
        scrolling = true;
        try {
            installBoundaryScroll();
            int stride = Math.max(1, host.rowHeight());
            int leftover = rows - scrollViewportRows(host.viewport(), rows, stride);
            if (leftover != 0) host.slide(leftover);
        } finally {
            scrolling = false;
        }
    }

    /** The viewport takes whole rows first. Only the leftover rows move the logical window. */
    private int scrollViewportRows(JViewport viewport, int rows, int stride) {
        if (viewport == null) return 0;
        int y = viewport.getViewPosition().y;
        int maxY = maxViewY(viewport);
        int room = rows > 0 ? Math.max(0, maxY - y) : Math.max(0, y);
        int absorbed = rows > 0 ? Math.min(rows, room / stride) : -Math.min(-rows, room / stride);
        if (absorbed != 0) {
            Point pos = viewport.getViewPosition();
            pos.y = y + absorbed * stride;
            viewport.setViewPosition(pos);
        }
        return absorbed;
    }

    private int maxViewY(JViewport viewport) {
        return Math.max(0, host.preferredHeight() - viewport.getExtentSize().height);
    }

    private boolean emptyWindow() {
        RowWindow window = host.window();
        return window == null || window.size() == 0;
    }

    int pageRows() {
        JViewport viewport = host.viewport();
        int height = viewport == null ? host.height() : viewport.getExtentSize().height;
        int stride = Math.max(1, host.rowHeight());
        return height <= 0 ? 1 : Math.max(1, height / stride);
    }

    // The grid calls these hooks at the existing Swing attachment points.
    void installBoundaryScroll() {
        JScrollPane pane = host.scrollPane();
        if (pane == null) return;
        JScrollBar bar = pane.getVerticalScrollBar();
        if (!(bar.getModel() instanceof BoundaryModel)) bar.setModel(new BoundaryModel(bar.getModel()));
    }

    void uninstallBoundaryScroll() {
        JScrollPane pane = host.scrollPane();
        if (pane != null && pane.getVerticalScrollBar().getModel() instanceof BoundaryModel model) {
            // Swing disconnects the old model listener when the model is replaced.
            pane.getVerticalScrollBar().setModel(new DefaultBoundedRangeModel(
                    model.getValue(), model.getExtent(), model.getMinimum(), model.getMaximum()));
        }
    }

    /**
     * The scroll pane's model is pixel based and capped by the int view height.
     * A request past either end continues by that many pixels, sliding whole rows only as the
     * viewport wraps. A shortfall smaller than a row is not rounded up to a row.
     */
    private final class BoundaryModel extends DefaultBoundedRangeModel {
        BoundaryModel(BoundedRangeModel source) {
            super(source.getValue(), source.getExtent(), source.getMinimum(), source.getMaximum());
        }

        @Override
        public void setValue(int value) {
            if (scrolling || host.updatingTheme()) {
                super.setValue(value);
                return;
            }
            int limit = Math.max(getMinimum(), getMaximum() - getExtent());
            int current = getValue();
            if (value > limit && current >= limit) {
                moveByPixels(value - current);
                return;
            }
            if (value < getMinimum() && current <= getMinimum()) {
                moveByPixels(value - current);
                return;
            }
            super.setValue(value);
        }

        /** Applies a pixel delta that does not fit in the current view, wrapping rows into the viewport. */
        private void moveByPixels(int delta) {
            if (delta == 0 || emptyWindow()) return;
            JViewport viewport = host.viewport();
            int viewY = viewport == null ? 0 : viewport.getViewPosition().y;
            int maxY = viewport == null ? 0 : maxViewY(viewport);
            reflectScroll(viewport, PixelScroll.plan(delta, viewY, maxY, host.rowHeight()), maxY);
        }

        /** Slides the logical window, then shows the y chosen for the distance that actually moved. */
        private void reflectScroll(JViewport viewport, PixelScroll planned, int maxY) {
            scrolling = true;
            try {
                long before = host.window().first();
                if (planned.rows() != 0) host.slide(planned.rows());
                long appliedRows = host.window().first() - before;
                int nextY = PixelScroll.reflectedViewY(planned.rows(), appliedRows, planned.viewY(), maxY);
                if (nextY < 0 || viewport == null || nextY == viewport.getViewPosition().y) return;
                Point pos = viewport.getViewPosition();
                pos.y = nextY;
                viewport.setViewPosition(pos);
            } finally {
                scrolling = false;
            }
        }
    }

    /**
     * Rows to slide and the viewport y when that slide is applied in full.
     * A remainder shorter than one row stays inside the viewport; it is not rounded up to a row.
     */
    record PixelScroll(long rows, int viewY) {
        /**
         * Decides how a pixel delta past the current view wraps into whole rows.
         * Does not move the logical window or the viewport.
         */
        static PixelScroll plan(int delta, int viewY, int maxY, int rowHeight) {
            int stride = Math.max(1, rowHeight);
            if (delta > 0) return scrollDown(delta, viewY, maxY, stride);
            if (delta < 0) return scrollUp(delta, viewY, maxY, stride);
            return new PixelScroll(0, clampView(viewY, maxY));
        }

        private static PixelScroll scrollDown(int delta, int viewY, int maxY, int stride) {
            long target = (long) viewY + delta;
            if (target <= maxY) return new PixelScroll(0, clampView((int) target, maxY));
            long excess = target - maxY;
            long rows = excess / stride;
            long rem = excess % stride;
            if (rem == 0) return new PixelScroll(rows, clampView(maxY, maxY));
            return new PixelScroll(rows + 1, clampView(maxY - (int) (stride - rem), maxY));
        }

        private static PixelScroll scrollUp(int delta, int viewY, int maxY, int stride) {
            long target = (long) viewY + delta;
            if (target >= 0) return new PixelScroll(0, clampView((int) target, maxY));
            long excess = -target;
            long rows = -(excess / stride);
            long rem = excess % stride;
            if (rem == 0) return new PixelScroll(rows, clampView(0, maxY));
            return new PixelScroll(rows - 1, clampView((int) (stride - rem), maxY));
        }

        private static int clampView(int viewY, int maxY) {
            return Math.max(0, Math.min(maxY, viewY));
        }

        /**
         * Viewport y after the window reports how far it actually slid.
         * {@code -1} means the viewport stays where it is, which is what happens at the start or end of the file.
         */
        static int reflectedViewY(long requestedRows, long appliedRows, int plannedY, int maxY) {
            if (appliedRows == 0) return -1;
            if (appliedRows == requestedRows) return plannedY;
            return appliedRows > 0 ? maxY : 0;
        }
    }
}
