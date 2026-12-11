package jp.hexcel.ui.grid;

import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.AbstractAction;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

/** Registers Swing listeners and actions once the grid has its initial geometry. */
final class GridEventWiring {
    private GridEventWiring() {
    }

    static void registerTableListeners(JTable table, Runnable dataFontChanged, Runnable headingFontChanged,
            Runnable selectionChanged, Consumer<Boolean> focusChanged) {
        table.addPropertyChangeListener("font", event -> dataFontChanged.run());
        table.getTableHeader().addPropertyChangeListener("font", event -> headingFontChanged.run());
        table.getSelectionModel().addListSelectionListener(e -> selectionChanged.run());
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> selectionChanged.run());
        table.addFocusListener(new FocusAdapter() {
            public void focusGained(FocusEvent e) { focusChanged.accept(true); }

            public void focusLost(FocusEvent e) { focusChanged.accept(false); }
        });
    }

    static void bindKeys(JTable table, IntConsumer input, Runnable escape, Runnable findNext, Runnable findPrevious,
            IntConsumer moveRow, GridScrolling scrolling, GridEdits edits) {
        for (char digit : "0123456789abcdefABCDEF".toCharArray()) {
            bind(table, KeyStroke.getKeyStroke(digit), "hex-" + digit, () -> input.accept(Character.digit(digit, 16)));
        }
        bind(table, KeyStroke.getKeyStroke("ESCAPE"), "cancel-hex", escape);
        bind(table, KeyStroke.getKeyStroke("ENTER"), "find-next-enter", findNext);
        bind(table, KeyStroke.getKeyStroke("F3"), "find-next", findNext);
        bind(table, KeyStroke.getKeyStroke("shift F3"), "find-previous", findPrevious);
        bind(table, KeyStroke.getKeyStroke("DOWN"), "next-record", () -> moveRow.accept(1));
        bind(table, KeyStroke.getKeyStroke("UP"), "previous-record", () -> moveRow.accept(-1));
        bind(table, KeyStroke.getKeyStroke("PAGE_DOWN"), "page-next", () -> moveRow.accept(scrolling.pageRows()));
        bind(table, KeyStroke.getKeyStroke("PAGE_UP"), "page-previous", () -> moveRow.accept(-scrolling.pageRows()));
        bind(table, KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), "copy-region", edits::copy);
        bind(table, KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK), "paste-region", edits::paste);
        bind(table, KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.META_DOWN_MASK), "copy-region-meta", edits::copy);
        bind(table, KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.META_DOWN_MASK), "paste-region-meta",
                edits::paste);
    }

    private static void bind(JTable table, KeyStroke key, String name, Runnable action) {
        table.getInputMap().put(key, name);
        table.getActionMap().put(name, new AbstractAction() {
            public void actionPerformed(java.awt.event.ActionEvent e) { action.run(); }
        });
    }

    static void registerScrollListeners(JTable table, GridScrolling scrolling, Runnable trackViewport,
            Runnable queueViewRestore) {
        // These listeners live with the table. GridViewState detaches its listener on viewport changes.
        table.addMouseWheelListener(scrolling::scrollWheel);
        table.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0) {
                trackViewport.run();
                scrolling.installBoundaryScroll();
            }
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) queueViewRestore.run();
        });
    }

    static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Grid requires EDT");
    }

    static void applyMousePress(HexGrid grid, GridInput input, MouseEvent e) {
        int row = grid.rowAtPoint(e.getPoint());
        int col = grid.columnAtPoint(e.getPoint());
        boolean top = false;
        if (grid.previewVisible() && row >= 0 && col >= 0) top = topHalf(grid.getCellRect(row, col, false), e.getY());
        input.selectBand(top);
        grid.enableInputMethods(top);
        grid.repaint();
    }

    /** Cell is split at its vertical middle; top half takes character input, bottom half hex. */
    static boolean topHalf(Rectangle cell, int y) {
        return y - cell.y < GridMetrics.bandBoundary(cell.height);
    }

    static void applyInputMethodEvent(GridInput input, boolean previewVisible, InputMethodEvent event) {
        if (previewVisible && event.getID() == InputMethodEvent.INPUT_METHOD_TEXT_CHANGED)
            input.getCharacterInput().applyInputMethodText(event);
        event.consume();
    }

    static void selectionChanged(GridViewState viewState, Runnable cancelIfMoved) {
        if (viewState.isGeometryChanging()) return;
        viewState.getSelectionState().selectionChanged();
        cancelIfMoved.run();
    }
}
