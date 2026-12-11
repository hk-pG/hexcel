package jp.recordhex.ui;

import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.AbstractAction;
import javax.swing.JTable;
import javax.swing.KeyStroke;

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
}
