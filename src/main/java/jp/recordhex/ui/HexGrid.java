package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;
import jp.recordhex.core.RecordText;
import jp.recordhex.core.RowWindow;
import jp.recordhex.core.TextCommit;
import jp.recordhex.core.WrapLayout;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.font.TextHitInfo;
import java.awt.im.InputContext;
import java.awt.im.InputMethodRequests;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.text.AttributedCharacterIterator;
import java.text.CharacterIterator;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.*;

final class HexGrid extends JTable {
    private final EditSession session;
    private final Runnable onChange;
    private WrapLayout layout;
    private RowWindow window;
    private long laidOutBytes = -1;
    private long pendingIndex = -1;
    private int high;
    private Charset charset = charset("MS932");
    private String composition = "";
    private long compositionIndex = -1;
    private boolean suppressCommit;
    private long cachedRow = Long.MIN_VALUE;
    private String[] cachedPreview = new String[0];
    private Consumer<PasteResult> notice = result -> {};
    private final InputMethodRequests inputMethodRequests = new CharacterInput();
    private boolean rebuilding;
    private boolean scrolling;
    private long offscreenRow = -1;
    private int offscreenColumn;

    HexGrid(EditSession session, int width, Runnable onChange) {
        this(session, width, charset("MS932"), onChange);
    }

    HexGrid(EditSession session, int width, Charset charset, Runnable onChange) {
        this.session = session;
        this.charset = Objects.requireNonNull(charset);
        this.onChange = onChange;
        enableInputMethods(true);
        enableEvents(java.awt.AWTEvent.INPUT_METHOD_EVENT_MASK);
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
        getSelectionModel().addListSelectionListener(e -> {
            if (getSelectedRow() >= 0 && getSelectedColumn() >= 0) offscreenRow = -1;
            cancelIfMoved();
        });
        getColumnModel().getSelectionModel().addListSelectionListener(e -> {
            if (getSelectedRow() >= 0 && getSelectedColumn() >= 0) offscreenRow = -1;
            cancelIfMoved();
        });
        addFocusListener(new FocusAdapter() {
            public void focusLost(FocusEvent e) { cancelInput(); }
        });
        for (char digit : "0123456789abcdefABCDEF".toCharArray()) {
            bind(KeyStroke.getKeyStroke(digit), "hex-" + digit, () -> input(Character.digit(digit, 16)));
        }
        bind(KeyStroke.getKeyStroke("ESCAPE"), "cancel-hex", this::cancelInput);
        bind(KeyStroke.getKeyStroke("DOWN"), "next-record", () -> moveRow(1));
        bind(KeyStroke.getKeyStroke("UP"), "previous-record", () -> moveRow(-1));
        bind(KeyStroke.getKeyStroke("PAGE_DOWN"), "page-next", () -> moveRow(pageRows()));
        bind(KeyStroke.getKeyStroke("PAGE_UP"), "page-previous", () -> moveRow(-pageRows()));
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), "copy-region", this::copy);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK), "paste-region", this::paste);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.META_DOWN_MASK), "copy-region-meta", this::copy);
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.META_DOWN_MASK), "paste-region-meta", this::paste);
        addMouseWheelListener(this::scrollWheel);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0) installBoundaryScroll();
        });
    }

    @Override public void setRowHeight(int rowHeight) {
        super.setRowHeight(rowHeight);
        if (rebuilding || window == null || layout == null) return;
        long anchor = selectedIndex();
        long origin = window.first();
        window = new RowWindow(layout.rows(session.size()), getRowHeight());
        if (origin > 0) window.scrollBy(origin);
        ((AbstractTableModel) getModel()).fireTableDataChanged();
        if (anchor >= 0) reveal(anchor);
    }

    @Override protected void configureEnclosingScrollPane() {
        super.configureEnclosingScrollPane();
        installBoundaryScroll();
    }

    @Override protected void unconfigureEnclosingScrollPane() {
        JScrollPane pane = enclosingScrollPane();
        if (pane != null && pane.getVerticalScrollBar().getModel() instanceof BoundaryModel model) {
            pane.getVerticalScrollBar().setModel(new DefaultBoundedRangeModel(
                    model.getValue(), model.getExtent(), model.getMinimum(), model.getMaximum()));
        }
        super.unconfigureEnclosingScrollPane();
    }

    void setNotice(Consumer<PasteResult> notice) {
        this.notice = notice;
    }

    Charset charset() { return charset; }

    void setCharset(Charset charset) {
        this.charset = Objects.requireNonNull(charset);
        clearComposition();
        invalidatePreview();
        repaint();
    }

    /** Character row for one cell. Blank when the byte continues a character or the cell is padding. */
    String previewAt(int row, int col) {
        long index = indexAt(row, col);
        if (index < 0) return "";
        long logical = window.logical(row);
        if (cachedRow != logical) {
            cachedPreview = decodeRow(logical);
            cachedRow = logical;
        }
        return col < cachedPreview.length ? cachedPreview[col] : "";
    }

    String composition() { return composition; }

    /** Top band of the selected cell, where the candidate window should anchor. */
    Rectangle characterCaret() {
        int row = getSelectedRow();
        int col = getSelectedColumn();
        if (row < 0 || col < 0) return new Rectangle();
        Rectangle cell = getCellRect(row, col, false);
        int x = cell.x;
        if (!composition.isEmpty()) {
            x += Math.min(Math.max(cell.width - 1, 0), getFontMetrics(getFont()).stringWidth(composition));
        }
        int band = Math.max(1, cell.height / 2);
        return new Rectangle(x, cell.y, 1, band);
    }

    @Override public InputMethodRequests getInputMethodRequests() { return inputMethodRequests; }

    @Override protected void processInputMethodEvent(InputMethodEvent event) {
        if (event.getID() == InputMethodEvent.INPUT_METHOD_TEXT_CHANGED) applyInputMethodText(event);
        event.consume();
        super.processInputMethodEvent(event);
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
        offscreenRow = -1;
        rebuilding = true;
        try {
            layout = new WrapLayout(width);
            FontMetrics metrics = getFontMetrics(getFont());
            int digitWidth = "0123456789ABCDEF_".chars().map(metrics::charWidth).max().orElseThrow();
            JTableHeader header = getTableHeader();
            int headingWidth = header.getFontMetrics(header.getFont()).stringWidth(Integer.toString(width));
            int side = Math.max(Math.max(2 * digitWidth, metrics.getHeight()), headingWidth) + 10;
            setRowHeight(metrics.getHeight() * 2 + 8);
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
            invalidatePreview();
            laidOutBytes = session.size();
            if (session.size() > 0) reveal(anchor);
        } finally {
            rebuilding = false;
        }
    }

    long indexAt(int row, int col) {
        if (row < 0 || col < 0) return -1;
        return layout.index(window.logical(row), col, session.size());
    }

    long selectedIndex() {
        int row = getSelectedRow();
        int col = getSelectedColumn();
        if (row >= 0 && col >= 0) return indexAt(row, col);
        if (offscreenRow < 0 || layout == null) return -1;
        return layout.index(offscreenRow, offscreenColumn, session.size());
    }

    void reveal(long index) {
        if (index < 0 || index >= session.size()) return;
        long first = window.first();
        int row = window.reveal(layout.row(index));
        if (window.first() != first) {
            cancelInput();
            ((AbstractTableModel) getModel()).fireTableDataChanged();
        }
        int col = layout.column(index);
        offscreenRow = -1;
        changeSelection(row, col, false, false);
        scrollRectToVisible(getCellRect(row, col, true));
    }

    private void moveRow(int direction) {
        long logicalRow;
        int column;
        if (getSelectedRow() >= 0) {
            logicalRow = window.logical(getSelectedRow());
            column = Math.max(0, getSelectedColumn());
        } else if (offscreenRow >= 0) {
            logicalRow = offscreenRow;
            column = offscreenColumn;
        } else {
            return;
        }
        if (session.size() == 0) return;
        long lastRow = layout.row(session.size() - 1);
        long nextRow = Math.max(0, Math.min(lastRow, logicalRow + direction));
        long firstByte = layout.index(nextRow, 0, session.size());
        if (firstByte >= 0) reveal(firstByte + Math.min(column, session.size() - firstByte - 1));
    }

    /** Wheel and scrollbar requests past the int-sized view slide the logical origin by whole rows. */
    private void scrollWheel(MouseWheelEvent event) {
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
        JScrollPane pane = enclosingScrollPane();
        if (pane == null) return;
        pane.dispatchEvent(new MouseWheelEvent(pane, event.getID(), event.getWhen(), event.getModifiersEx(),
                event.getX(), event.getY(), event.getXOnScreen(), event.getYOnScreen(), event.getClickCount(),
                event.isPopupTrigger(), event.getScrollType(), event.getScrollAmount(),
                event.getWheelRotation(), event.getPreciseWheelRotation()));
    }

    private void scrollRows(int rows) {
        if (scrolling || rows == 0 || window == null || window.size() == 0) return;
        scrolling = true;
        try {
            installBoundaryScroll();
            int stride = Math.max(1, getRowHeight());
            JViewport viewport = enclosingViewport();
            int leftover = rows;
            if (viewport != null) {
                int y = viewport.getViewPosition().y;
                int maxY = Math.max(0, getPreferredSize().height - viewport.getExtentSize().height);
                int room = rows > 0 ? Math.max(0, maxY - y) : Math.max(0, y);
                int absorbed = rows > 0
                        ? Math.min(rows, room / stride)
                        : -Math.min(-rows, room / stride);
                if (absorbed != 0) {
                    Point pos = viewport.getViewPosition();
                    pos.y = y + absorbed * stride;
                    viewport.setViewPosition(pos);
                }
                leftover = rows - absorbed;
            }
            if (leftover != 0) slide(leftover);
        } finally {
            scrolling = false;
        }
    }

    /** Keeps the caret on the same logical byte while the display range moves by {@code rows}. */
    private void slide(long rows) {
        long logicalRow;
        int column;
        if (getSelectedRow() >= 0) {
            logicalRow = window.logical(getSelectedRow());
            column = Math.max(0, getSelectedColumn());
        } else if (offscreenRow >= 0) {
            logicalRow = offscreenRow;
            column = offscreenColumn;
        } else {
            logicalRow = -1;
            column = 0;
        }
        if (window.scrollBy(rows) == 0) return;
        boolean auto = getAutoscrolls();
        setAutoscrolls(false);
        try {
            if (logicalRow >= 0) placeCaret(logicalRow, column);
            repaint();
        } finally {
            setAutoscrolls(auto);
        }
    }

    private void placeCaret(long logicalRow, int column) {
        column = Math.min(Math.max(0, column), layout.width() - 1);
        if (logicalRow < window.first() || logicalRow >= window.first() + window.size()) {
            offscreenRow = logicalRow;
            offscreenColumn = column;
            clearSelection();
            return;
        }
        offscreenRow = -1;
        changeSelection((int) (logicalRow - window.first()), column, false, false);
    }

    private int pageRows() {
        JViewport viewport = enclosingViewport();
        int height = viewport == null ? getHeight() : viewport.getExtentSize().height;
        int stride = Math.max(1, getRowHeight());
        return height <= 0 ? 1 : Math.max(1, height / stride);
    }

    private void installBoundaryScroll() {
        JScrollPane pane = enclosingScrollPane();
        if (pane == null) return;
        JScrollBar bar = pane.getVerticalScrollBar();
        if (!(bar.getModel() instanceof BoundaryModel)) bar.setModel(new BoundaryModel(bar.getModel()));
    }

    private JScrollPane enclosingScrollPane() {
        Container parent = SwingUtilities.getAncestorOfClass(JScrollPane.class, this);
        return parent instanceof JScrollPane pane ? pane : null;
    }

    private JViewport enclosingViewport() {
        Container parent = getParent();
        return parent instanceof JViewport viewport ? viewport : null;
    }

    /**
     * At the top of the pixel view there is no previous row, so Swing reports a zero unit increment
     * and never asks to scroll. One row remains available when the logical window starts later in the file.
     */
    @Override public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
        int increment = super.getScrollableUnitIncrement(visibleRect, orientation, direction);
        if (orientation == SwingConstants.VERTICAL && direction < 0 && increment <= 0
                && visibleRect != null && visibleRect.y <= 0 && window != null && window.first() > 0) {
            return Math.max(1, getRowHeight());
        }
        return increment;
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

        @Override public void setValue(int value) {
            if (scrolling) {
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
    }

    /** Applies a pixel delta that does not fit in the current view, wrapping rows into the viewport. */
    private void moveByPixels(int delta) {
        if (delta == 0 || window == null || window.size() == 0) return;
        int stride = Math.max(1, getRowHeight());
        JViewport viewport = enclosingViewport();
        int y = viewport == null ? 0 : viewport.getViewPosition().y;
        int maxY = viewport == null ? 0 : Math.max(0, getPreferredSize().height - viewport.getExtentSize().height);
        long rows;
        int newY;
        if (delta > 0) {
            long target = (long) y + delta;
            if (target <= maxY) {
                rows = 0;
                newY = (int) target;
            } else {
                long excess = target - maxY;
                rows = excess / stride;
                long rem = excess % stride;
                if (rem != 0) {
                    rows++;
                    newY = maxY - (int) (stride - rem);
                } else {
                    newY = maxY;
                }
            }
        } else {
            long target = (long) y + delta;
            if (target >= 0) {
                rows = 0;
                newY = (int) target;
            } else {
                long excess = -target;
                rows = -(excess / stride);
                long rem = excess % stride;
                if (rem != 0) {
                    rows--;
                    newY = (int) (stride - rem);
                } else {
                    newY = 0;
                }
            }
        }
        newY = Math.max(0, Math.min(maxY, newY));
        scrolling = true;
        try {
            long before = window.first();
            if (rows != 0) slide(rows);
            long applied = window.first() - before;
            if (applied == 0) return;
            int wrapped = applied == rows ? newY : (applied > 0 ? maxY : 0);
            if (viewport != null && wrapped != viewport.getViewPosition().y) {
                Point pos = viewport.getViewPosition();
                pos.y = wrapped;
                viewport.setViewPosition(pos);
            }
        } finally {
            scrolling = false;
        }
    }

    private void cancelIfMoved() {
        long selected = selectedIndex();
        if (pendingIndex >= 0 && selected != pendingIndex) cancelInput();
        else if (compositionIndex >= 0 && selected != compositionIndex) cancelInput();
    }

    void cancelInput() {
        pendingIndex = -1;
        clearComposition();
        repaint();
    }

    /** Drops an uncommitted hex digit and IME composition before a save writes the session. */
    void prepareSave() {
        cancelInput();
    }

    /** Synthesizes a focus loss. Headless tests cannot deliver a real {@code FocusEvent}. */
    void lostFocus() {
        processFocusEvent(new FocusEvent(this, FocusEvent.FOCUS_LOST));
    }

    void input(int digit) {
        long index = selectedIndex();
        if (index < 0) return;
        if (!composition.isEmpty()) clearComposition();
        if (pendingIndex != index) {
            pendingIndex = index;
            high = digit;
        } else {
            cancelInput();
            session.overwrite(index, (byte) ((high << 4) | digit));
            invalidatePreview();
            if (index < session.size() - 1) reveal(index + 1);
            onChange.run();
        }
        repaint();
    }

    void history(boolean forward) {
        cancelInput();
        invalidatePreview();
        long index = forward ? session.redo() : session.undo();
        adoptSize();
        reveal(index);
        repaint();
        onChange.run();
    }

    void copy() {
        int[] rows = getSelectedRows();
        int[] cols = getSelectedColumns();
        if (rows.length == 0 || cols.length == 0) {
            if (offscreenRow < 0) return;
            session.copyRegion(offscreenRow, offscreenColumn, 1, 1, layout.width());
            return;
        }
        session.copyRegion(window.logical(rows[0]), cols[0],
                rows[rows.length - 1] - rows[0] + 1,
                cols[cols.length - 1] - cols[0] + 1,
                layout.width());
    }

    /** Pastes once at the top-left of the selection. Discards an uncommitted nibble first. */
    void paste() {
        int[] rows = getSelectedRows();
        int[] cols = getSelectedColumns();
        long originRow;
        int originColumn;
        if (rows.length == 0 || cols.length == 0) {
            if (offscreenRow < 0) return;
            originRow = offscreenRow;
            originColumn = offscreenColumn;
        } else {
            originRow = window.logical(rows[0]);
            originColumn = cols[0];
        }
        cancelInput();
        PasteResult result = session.paste(originRow, originColumn, layout.width());
        invalidatePreview();
        repaint();
        onChange.run();
        if (result.message() != null) notice.accept(result);
    }

    /**
     * Inserts one record of the current width below the cursor row.
     * The cursor row is the row of the cell hex input would edit, which is the top of a
     * rectangular selection. An empty file gains its first row. An uncommitted nibble or IME
     * composition is discarded first. A non-empty file with no selected cell is left unchanged.
     */
    void insertRecord() {
        cancelInput();
        long afterRow = -1;
        if (session.size() > 0) {
            int row = getSelectedRow();
            if (row < 0) return;
            afterRow = window.logical(row);
        }
        long caret = session.insertRecord(afterRow, layout.width());
        adoptSize();
        reveal(caret);
        onChange.run();
    }

    /** Rebuilds the row window after a splice. Byte positions stay with WrapLayout. */
    private void adoptSize() {
        if (session.size() == laidOutBytes) return;
        window = new RowWindow(layout.rows(session.size()), getRowHeight());
        laidOutBytes = session.size();
        invalidatePreview();
        ((AbstractTableModel) getModel()).fireTableDataChanged();
    }

    private final class CellRenderer extends DefaultTableCellRenderer {
        private String characterText = "";
        private String hexText = "";
        private boolean grayHex;

        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int col) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, col);
            setHorizontalAlignment(CENTER);
            long index = indexAt(row, col);
            boolean composing = index >= 0 && index == compositionIndex && !composition.isEmpty();
            Color background = table.getBackground();
            if (index >= 0 && (index == pendingIndex || composing)) background = new Color(255, 227, 151);
            else if (selected) background = new Color(181, 215, 247);
            else if (index < 0) background = new Color(230, 232, 235);
            else if (session.changed(index)) background = new Color(198, 237, 212);
            else if ("FF".equals(value)) background = new Color(246, 218, 231);
            setBackground(background);
            setForeground(background.equals(table.getBackground()) ? table.getForeground() : new Color(27, 34, 40));
            setToolTipText("!".equals(value) ? "ファイルを読み取れません" : null);
            hexText = value == null ? "" : value.toString();
            grayHex = "00".equals(hexText);
            characterText = "";
            if (index >= 0 && index == selectedIndex() && !composition.isEmpty()) characterText = composition;
            else if (index >= 0) characterText = previewAt(row, col);
            setText("");
            return this;
        }

        @Override protected void paintComponent(java.awt.Graphics g) {
            super.paintComponent(g);
            FontMetrics fm = g.getFontMetrics();
            int pad = 3;
            drawCentered(g, characterText, pad + fm.getAscent(), getForeground());
            drawCentered(g, hexText, pad + fm.getHeight() + fm.getAscent(),
                    grayHex ? new Color(112, 118, 125) : getForeground());
        }

        private void drawCentered(java.awt.Graphics g, String text, int baseline, Color color) {
            if (text == null || text.isEmpty()) return;
            g.setColor(color);
            FontMetrics fm = g.getFontMetrics();
            int x = Math.max(0, (getWidth() - fm.stringWidth(text)) / 2);
            g.drawString(text, x, baseline);
        }
    }

    private String[] decodeRow(long logical) {
        long start = layout.index(logical, 0, session.size());
        if (start < 0) return new String[0];
        int length = (int) Math.min(layout.width(), session.size() - start);
        byte[] bytes = new byte[length];
        boolean[] readable = new boolean[length];
        for (int i = 0; i < length; i++) {
            try {
                bytes[i] = session.get(start + i);
                readable[i] = true;
            } catch (UncheckedIOException e) {
                readable[i] = false;
            }
        }
        String[] cells = new String[length];
        Arrays.fill(cells, "");
        int i = 0;
        while (i < length) {
            if (!readable[i]) {
                i++;
                continue;
            }
            int end = i + 1;
            while (end < length && readable[end]) end++;
            String[] part = RecordText.preview(Arrays.copyOfRange(bytes, i, end), charset);
            System.arraycopy(part, 0, cells, i, part.length);
            i = end;
        }
        return cells;
    }

    private void invalidatePreview() { cachedRow = Long.MIN_VALUE; }

    private void clearComposition() {
        boolean active = !composition.isEmpty() || compositionIndex >= 0;
        composition = "";
        compositionIndex = -1;
        if (!active || suppressCommit) return;
        suppressCommit = true;
        try {
            InputContext context = getInputContext();
            if (context != null) context.endComposition();
        } finally {
            suppressCommit = false;
        }
    }

    private void applyInputMethodText(InputMethodEvent event) {
        if (suppressCommit) return;
        String committed = "";
        String composed = "";
        AttributedCharacterIterator text = event.getText();
        if (text != null) {
            var buffer = new StringBuilder();
            for (char c = text.first(); c != CharacterIterator.DONE; c = text.next()) buffer.append(c);
            int count = Math.max(0, Math.min(event.getCommittedCharacterCount(), buffer.length()));
            committed = buffer.substring(0, count);
            composed = buffer.substring(count);
        }
        if (!committed.isEmpty()) {
            pendingIndex = -1;
            commitCharacters(committed);
        }
        if (selectedIndex() < 0) {
            composition = "";
            compositionIndex = -1;
        } else {
            composition = composed;
            compositionIndex = composed.isEmpty() ? -1 : selectedIndex();
            if (!composed.isEmpty()) pendingIndex = -1;
        }
        repaint();
    }

    /** One IME confirmation overwrites its encoded bytes, then the caret moves by that length. */
    private void commitCharacters(String text) {
        long index = selectedIndex();
        if (index < 0) return;
        TextCommit result = session.commitText(index, layout.width(), charset, text);
        invalidatePreview();
        if (result.status() == TextCommit.Status.REJECTED) return;
        if (result.byteLength() > 0) {
            long next = index + result.byteLength();
            if (next < session.size()) reveal(next);
            else reveal(session.size() - 1);
        }
        onChange.run();
    }

    private static Charset charset(String name) { return Charset.forName(name); }

    private final class CharacterInput implements InputMethodRequests {
        public Rectangle getTextLocation(TextHitInfo offset) {
            Rectangle caret = characterCaret();
            if (isShowing()) {
                java.awt.Point origin = getLocationOnScreen();
                caret.translate(origin.x, origin.y);
            }
            return caret;
        }

        public TextHitInfo getLocationOffset(int x, int y) { return null; }
        public int getInsertPositionOffset() { return 0; }
        public AttributedCharacterIterator getCommittedText(int begin, int end, AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }
        public int getCommittedTextLength() { return 0; }
        public AttributedCharacterIterator getSelectedText(AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }
        public AttributedCharacterIterator cancelLatestCommittedText(AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }
    }
}
