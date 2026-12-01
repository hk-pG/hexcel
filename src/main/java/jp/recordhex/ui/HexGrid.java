package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;
import jp.recordhex.core.RowWindow;
import jp.recordhex.core.WrapLayout;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.UncheckedIOException;
import java.util.HexFormat;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.*;

final class HexGrid extends JTable {
    private final EditSession session;
    private final Runnable onChange;
    private WrapLayout layout;
    private RowWindow window;
    private long pendingIndex = -1;
    private int high;
    private Consumer<PasteResult> notice = result -> {};

    HexGrid(EditSession session, int width, Runnable onChange) {
        this.session = session;
        this.onChange = onChange;
        setAutoResizeMode(AUTO_RESIZE_OFF);
        setCellSelectionEnabled(true);
        setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
        setShowGrid(true);
        setIntercellSpacing(new Dimension(1, 1));
        setGridColor(new Color(139, 144, 150));
        getTableHeader().setResizingAllowed(false);
        getTableHeader().setReorderingAllowed(false);
        setDefaultRenderer(Object.class, new CellRenderer());
        rewrap(width);
        getSelectionModel().addListSelectionListener(e -> cancelIfMoved());
        getColumnModel().getSelectionModel().addListSelectionListener(e -> cancelIfMoved());
        addFocusListener(new FocusAdapter() {
            public void focusLost(FocusEvent e) { cancelInput(); }
        });
        for (char digit : "0123456789abcdefABCDEF".toCharArray()) {
            bind(KeyStroke.getKeyStroke(digit), "hex-" + digit, () -> input(Character.digit(digit, 16)));
        }
        bind(KeyStroke.getKeyStroke("ESCAPE"), "cancel-hex", this::cancelInput);
        bind(KeyStroke.getKeyStroke("DOWN"), "next-record", () -> moveRow(1));
        bind(KeyStroke.getKeyStroke("UP"), "previous-record", () -> moveRow(-1));
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), "copy-region", this::copy);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK), "paste-region", this::paste);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.META_DOWN_MASK), "copy-region-meta", this::copy);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.META_DOWN_MASK), "paste-region-meta", this::paste);
    }

    void setNotice(Consumer<PasteResult> notice) {
        this.notice = notice;
    }

    private void bind(KeyStroke key, String name, Runnable action) {
        getInputMap().put(key, name);
        getActionMap().put(name, new AbstractAction() {
            public void actionPerformed(java.awt.event.ActionEvent e) { action.run(); }
        });
    }

    void rewrap(int width) {
        long anchor = layout == null ? 0 : Math.max(0, selectedIndex());
        cancelInput();
        layout = new WrapLayout(width);
        FontMetrics metrics = getFontMetrics(getFont());
        int digitWidth = "0123456789ABCDEF_".chars().map(metrics::charWidth).max().orElseThrow();
        JTableHeader header = getTableHeader();
        int headingWidth = header.getFontMetrics(header.getFont()).stringWidth(Integer.toString(width));
        int side = Math.max(Math.max(2 * digitWidth, metrics.getHeight()), headingWidth) + 10;
        setRowHeight(side);
        window = new RowWindow(layout.rows(session.size()), getRowHeight());
        setModel(new AbstractTableModel() {
            public int getRowCount() { return window.size(); }
            public int getColumnCount() { return layout.width(); }
            public String getColumnName(int col) { return Integer.toString(col + 1); }
            public Object getValueAt(int row, int col) {
                long index = indexAt(row, col);
                if (index < 0) return "";
                if (index == pendingIndex) return Integer.toHexString(high).toUpperCase(java.util.Locale.ROOT) + "_";
                try {
                    return HexFormat.of().withUpperCase().toHexDigits(session.get(index));
                } catch (UncheckedIOException e) {
                    return "!";
                }
            }
        });
        for (int i = 0; i < width; i++) {
            TableColumn column = getColumnModel().getColumn(i);
            column.setMinWidth(side);
            column.setMaxWidth(side);
            column.setPreferredWidth(side);
            column.setWidth(side);
        }
        setCellSelectionEnabled(true);
        setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
        if (session.size() > 0) reveal(anchor);
    }

    long indexAt(int row, int col) {
        if (row < 0 || col < 0) return -1;
        return layout.index(window.logical(row), col, session.size());
    }

    long selectedIndex() { return indexAt(getSelectedRow(), getSelectedColumn()); }

    void reveal(long index) {
        if (index < 0 || index >= session.size()) return;
        long first = window.first();
        int row = window.reveal(layout.row(index));
        if (window.first() != first) {
            cancelInput();
            ((AbstractTableModel) getModel()).fireTableDataChanged();
        }
        int col = layout.column(index);
        changeSelection(row, col, false, false);
        scrollRectToVisible(getCellRect(row, col, true));
    }

    private void moveRow(int direction) {
        int row = getSelectedRow();
        if (row < 0) return;
        long nextRow = window.logical(row) + direction;
        long firstByte = layout.index(nextRow, 0, session.size());
        if (firstByte >= 0) reveal(firstByte + Math.min(getSelectedColumn(), session.size() - firstByte - 1));
    }

    private void cancelIfMoved() {
        if (pendingIndex >= 0 && selectedIndex() != pendingIndex) cancelInput();
    }

    void cancelInput() {
        pendingIndex = -1;
        repaint();
    }

    void input(int digit) {
        long index = selectedIndex();
        if (index < 0) return;
        if (pendingIndex != index) {
            pendingIndex = index;
            high = digit;
        } else {
            cancelInput();
            session.overwrite(index, (byte) ((high << 4) | digit));
            if (index < session.size() - 1) reveal(index + 1);
            onChange.run();
        }
        repaint();
    }

    void history(boolean forward) {
        cancelInput();
        reveal(forward ? session.redo() : session.undo());
        repaint();
        onChange.run();
    }

    void copy() {
        int[] rows = getSelectedRows();
        int[] cols = getSelectedColumns();
        if (rows.length == 0 || cols.length == 0) return;
        session.copyRegion(window.logical(rows[0]), cols[0],
                rows[rows.length - 1] - rows[0] + 1,
                cols[cols.length - 1] - cols[0] + 1,
                layout.width());
    }

    /** Pastes once at the top-left of the selection. Discards an uncommitted nibble first. */
    void paste() {
        int[] rows = getSelectedRows();
        int[] cols = getSelectedColumns();
        if (rows.length == 0 || cols.length == 0) return;
        cancelInput();
        PasteResult result = session.paste(window.logical(rows[0]), cols[0], layout.width());
        repaint();
        onChange.run();
        if (result.message() != null) notice.accept(result);
    }

    private final class CellRenderer extends DefaultTableCellRenderer {
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int col) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, col);
            setHorizontalAlignment(CENTER);
            long index = indexAt(row, col);
            Color background = table.getBackground();
            if (index >= 0 && index == pendingIndex) background = new Color(255, 227, 151);
            else if (selected) background = new Color(181, 215, 247);
            else if (index < 0) background = new Color(230, 232, 235);
            else if (session.changed(index)) background = new Color(198, 237, 212);
            else if ("FF".equals(value)) background = new Color(246, 218, 231);
            setBackground(background);
            setForeground("00".equals(value) ? new Color(112, 118, 125) :
                    background.equals(table.getBackground()) ? table.getForeground() : new Color(27, 34, 40));
            setToolTipText("!".equals(value) ? "ファイルを読み取れません" : null);
            return this;
        }
    }
}
