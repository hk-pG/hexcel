package jp.hexcel.ui;

import jp.hexcel.ui.grid.HexGrid;

import java.awt.FlowLayout;
import java.awt.Insets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;

/** Owns the pane, document order, tab headers, and selection transitions on the EDT. */
final class DocumentTabs {
    private final JTabbedPane pane = new JTabbedPane();
    private final List<OpenDocument> documents = new ArrayList<>();
    private final List<OpenDocument> documentView = Collections.unmodifiableList(documents);
    private final Runnable selectionChanged;
    private final Consumer<OpenDocument> closeRequested;
    private OpenDocument current;
    private boolean adjusting;

    DocumentTabs(Runnable selectionChanged, Consumer<OpenDocument> closeRequested) {
        this.selectionChanged = selectionChanged;
        this.closeRequested = closeRequested;
        pane.addChangeListener(e -> {
            if (!adjusting) applySelection();
        });
    }

    JTabbedPane getPane() { return pane; }

    List<OpenDocument> documents() { return documentView; }

    HexGrid getGrid() { return current == null ? null : current.grid; }

    Runnable onGrid(Consumer<HexGrid> action) {
        return () -> {
            HexGrid grid = getGrid();
            if (grid != null) action.accept(grid);
        };
    }

    OpenDocument getCurrent() { return current; }

    int getSelectedIndex() { return pane.getSelectedIndex(); }

    void select(int index) { pane.setSelectedIndex(index); }

    void add(OpenDocument doc) {
        documents.add(doc);
        int index = documents.size() - 1;
        adjusting = true;
        try {
            pane.addTab(doc.caption(), doc.scroll);
            pane.setTabComponentAt(index, new TabHeader(doc.caption(), () -> {
                if (documents.contains(doc)) closeRequested.accept(doc);
            }));
            pane.setToolTipTextAt(index, tooltip(doc));
            select(index);
        } finally {
            adjusting = false;
        }
        applySelection();
    }

    /** Release the removed document after Swing detaches it and before publishing the next selection. */
    void remove(OpenDocument doc, Consumer<OpenDocument> release) {
        int index = documents.indexOf(doc);
        if (index < 0) return;
        OpenDocument stay = doc == current ? null : current;
        documents.remove(index);
        adjusting = true;
        try {
            pane.remove(index);
        } finally {
            adjusting = false;
        }
        release.accept(doc);
        if (current == doc) current = null;
        int next = stay == null ? Math.min(index, documents.size() - 1) : documents.indexOf(stay);
        if (getSelectedIndex() != next)
            select(next);
        else
            applySelection();
    }

    /** Right is positive. Cycling with one tab leaves its pending input intact. */
    void cycle(int direction) {
        int count = documents.size();
        if (count < 2) return;
        int index = Math.max(0, getSelectedIndex());
        int step = direction < 0 ? -1 : 1;
        select(Math.floorMod(index + step, count));
    }

    private void applySelection() {
        int index = getSelectedIndex();
        OpenDocument next = index < 0 || index >= documents.size() ? null : documents.get(index);
        if (current != null && current != next) current.grid.controls().cancelInput();
        current = next;
        selectionChanged.run();
    }

    void refresh(int index) {
        OpenDocument doc = documents.get(index);
        String caption = doc.caption();
        if (pane.getTabComponentAt(index) instanceof TabHeader header) header.label.setText(caption);
        pane.setTitleAt(index, caption);
        pane.setToolTipTextAt(index, tooltip(doc));
    }

    String getTabTitle(int index) {
        return ((TabHeader) pane.getTabComponentAt(index)).label.getText();
    }

    JButton getCloseButton(int index) {
        return ((TabHeader) pane.getTabComponentAt(index)).close;
    }

    private static String tooltip(OpenDocument doc) {
        Path path = doc.session.file();
        return path == null ? doc.name : path.toString();
    }

    private static final class TabHeader extends JPanel {
        private final JLabel label;
        private final JButton close = new JButton("\u00d7");

        TabHeader(String caption, Runnable requestClose) {
            super(new FlowLayout(FlowLayout.LEADING, 2, 0));
            label = new JLabel(caption);
            close.setFocusable(false);
            close.setMargin(new Insets(0, 2, 0, 2));
            close.setToolTipText("閉じる");
            close.addActionListener(e -> requestClose.run());
            setOpaque(false);
            add(label);
            add(close);
        }
    }
}
