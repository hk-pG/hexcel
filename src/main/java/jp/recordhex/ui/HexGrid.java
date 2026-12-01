package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;
import jp.recordhex.core.RecordText;
import jp.recordhex.core.RowWindow;
import jp.recordhex.core.TextCommit;
import jp.recordhex.core.WrapLayout;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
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
