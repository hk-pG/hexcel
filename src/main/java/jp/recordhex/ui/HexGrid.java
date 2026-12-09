package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;
import jp.recordhex.core.RecordSearch;
import jp.recordhex.core.RecordText;
import jp.recordhex.core.RowWindow;
import jp.recordhex.core.TextCommit;
import jp.recordhex.core.WrapLayout;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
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
    private final GridRowHeader rowHeader = new GridRowHeader(this);
    private WrapLayout layout;
    private RowWindow window;
    private long laidOutBytes = -1;
    private long pendingIndex = -1;
    private int high;
    private boolean previewVisible = true;
    private boolean characterEntry;
    private boolean focused;
    private Charset charset = charset("MS932");
    private String composition = "";
    private long compositionIndex = -1;
    private boolean suppressCommit;
    private long cachedRow = Long.MIN_VALUE;
    private String[] cachedPreview = new String[0];
    private Consumer<PasteResult> notice = result -> {
    };
    private final InputMethodRequests inputMethodRequests = new CharacterInput();
    private boolean rebuilding;
    private boolean updatingTheme;
    private GridMetrics metrics;
    private ViewPosition pendingView;
    private Selection retainedSelection;
    private Selection themeSelection;
    private JViewport trackedViewport;
    private boolean viewRestoreQueued;
    private final javax.swing.event.ChangeListener viewportChange = e -> queueViewRestore();
    private boolean scrolling;
    private long offscreenRow = -1;
    private int offscreenColumn;
    private String query = "";
    private boolean textMode = true;
    private byte[] needle;
    private long currentHit = -1;
    private long runId;
    private boolean searching;
    private int budget = 32 * 1024;
    private Runnable chunkHook = () -> {
    };
    private Runnable beforeFound = () -> {
    };
    private RuntimeException searchFailure;
    private long hitRow = Long.MIN_VALUE;
    private long hitRevision = -1;
    private byte[] hitNeedle;
    private int hitWidth;
    private boolean[] hitCovered = new boolean[0];
    /**
     * Per-tab column names keyed by zero-based column inside the record. Never written to the data
     * session; entries outside the current width are kept so shrinking then regrowing W restores them.
     */
    private final java.util.TreeMap<Integer, String> columnNames = new java.util.TreeMap<>();
    private ColumnNamePrompter columnNamePrompter = (column, current) -> null;

    private GridPalette palette = GridPalette.LIGHT;
    private GridDisplay display = GridDisplay.SYSTEM;
    private GridFonts fonts = GridFonts.system();

    GridPalette palette() { return palette; }

    GridDisplay display() { return display; }

    GridMetrics metrics() { return metrics; }

    /** Font catalog used to resolve the configured family; injected in tests. */
    void setFonts(GridFonts fonts) {
        requireEdt();
        this.fonts = Objects.requireNonNull(fonts);
        refreshMetrics(null, null);
    }

    int minBandHeight() { return metrics.minBandHeight(); }

    int bandHeight() { return metrics.bandHeight(); }

    void applyDisplay(GridDisplay next) {
        requireEdt();
        if (display.equals(Objects.requireNonNull(next))) return;
        cancelInput();
        display = next;
        refreshMetrics(null, null);
    }

    private static void requireEdt() {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Grid requires EDT");
    }

    private record ViewPosition(long row, int column, int dx, int dy) {
    }

    private record Axis(long first, long last, long anchor, long lead) {
        static Axis capture(ListSelectionModel model, long origin) {
            return new Axis(at(model.getMinSelectionIndex(), origin), at(model.getMaxSelectionIndex(), origin),
                    at(model.getAnchorSelectionIndex(), origin), at(model.getLeadSelectionIndex(), origin));
        }

        private static long at(int index, long origin) { return index < 0 ? -1 : origin + index; }

        void restore(DefaultListSelectionModel model, long origin, int size) {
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

    private record Selection(Axis rows, Axis columns) {
    }

    private Selection selection() {
        if (retainedSelection != null) return retainedSelection;
        if (offscreenRow >= 0) {
            return new Selection(new Axis(offscreenRow, offscreenRow, offscreenRow, offscreenRow),
                    new Axis(offscreenColumn, offscreenColumn, offscreenColumn, offscreenColumn));
        }
        return new Selection(Axis.capture(getSelectionModel(), window.first()),
                Axis.capture(getColumnModel().getSelectionModel(), 0));
    }

    private void restoreSelection(Selection selection) {
        Axis rows = selection.rows();
        Axis columns = selection.columns();
        rows.restore((DefaultListSelectionModel) getSelectionModel(), window.first(), window.size());
        columns.restore((DefaultListSelectionModel) getColumnModel().getSelectionModel(), 0, getColumnCount());
        boolean caretOutside = rows.first() >= 0 && window.view(rows.first()) < 0 && columns.first() >= 0;
        offscreenRow = caretOutside ? rows.first() : -1;
        offscreenColumn = caretOutside ? (int) columns.first() : 0;
        retainedSelection = outsideWindow(rows.first()) || outsideWindow(rows.last())
                || outsideWindow(rows.anchor()) || outsideWindow(rows.lead()) ? selection : null;
    }

    private boolean outsideWindow(long row) { return row >= 0 && window.view(row) < 0; }

    private ViewPosition viewPosition() {
        if (pendingView != null) return pendingView;
        JViewport viewport = enclosingViewport();
        if (viewport == null) return null;
        Point point = viewport.getViewPosition();
        int row = rowAtPoint(point);
        int column = columnAtPoint(point);
        if (column < 0) column = 0;
        Rectangle cell = getCellRect(Math.max(0, row), column, true);
        return new ViewPosition(row < 0 ? window.first() : window.logical(row), column,
                point.x - cell.x, row < 0 ? 0 : point.y - cell.y);
    }

    /** Captures logical geometry before Swing installs the new UI delegates. */
    void beginThemeUpdate() {
        if (updatingTheme) return;
        pendingView = viewPosition();
        themeSelection = selection();
        updatingTheme = true;
    }

    void finishThemeUpdate() {
        updatingTheme = false;
        try {
            refreshMetrics(null, null);
        } finally {
            themeSelection = null;
        }
    }

    private void refreshMetrics() {
        refreshMetrics(metrics.dataFont(), metrics.headingFont());
    }

    private void refreshMetrics(Font dataOverride, Font headingOverride) {
        requireEdt();
        if (rebuilding || updatingTheme) return;
        updateGeometry(resolveMetrics(dataOverride, headingOverride), false, -1);
    }

    private GridMetrics resolveMetrics(Font dataOverride, Font headingOverride) {
        return GridMetrics.resolve(this, display, fonts, dataOverride, headingOverride,
                layout.width(), recordCount(), previewVisible, hasVisibleColumnNames());
    }

    private void updateGeometry(GridMetrics next, boolean rewrap, long anchor) {
        Selection saved = null;
        if (rewrap) {
            pendingView = null;
        } else {
            pendingView = viewPosition();
            saved = themeSelection == null ? selection() : themeSelection;
        }
        boolean wasScrolling = scrolling;
        rebuilding = true;
        scrolling = true;
        try {
            installDimensions(next, rewrap);
            if (rewrap) {
                reveal(anchor);
            } else {
                applyPendingView();
                restoreSelection(saved);
            }
            repaint();
        } finally {
            rebuilding = false;
            scrolling = wasScrolling;
        }
        queueViewRestore();
    }

    private void installDimensions(GridMetrics next, boolean rewrap) {
        metrics = next;
        setFont(metrics.dataFont());
        getTableHeader().setFont(metrics.headingFont());
        setIntercellSpacing(new Dimension(GridMetrics.GRID_LINE, GridMetrics.GRID_LINE));
        if (rewrap || getRowHeight() != metrics.rowHeight()) super.setRowHeight(metrics.rowHeight());
        if (rewrap) {
            window = new RowWindow(recordCount(), getRowHeight());
            installGridModel();
        } else {
            resizeWindow();
        }
        if (rewrap || getColumnModel().getColumn(0).getWidth() != metrics.columnWidth())
            resizeColumns(metrics.columnWidth());
        getTableHeader().revalidate();
        getTableHeader().repaint();
        rowHeader.refresh();
        revalidate();
        JScrollPane pane = enclosingScrollPane();
        if (pane != null) pane.revalidate();
    }

    private void resizeWindow() {
        RowWindow resized = new RowWindow(recordCount(), getRowHeight());
        resized.scrollBy(window.first());
        boolean changed = resized.first() != window.first() || resized.size() != window.size();
        window = resized;
        if (changed) ((AbstractTableModel) getModel()).fireTableDataChanged();
    }

    private JViewport layoutViewport() {
        JScrollPane pane = enclosingScrollPane();
        JViewport viewport = enclosingViewport();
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
        int column = Math.min(position.column(), getColumnCount() - 1);
        Rectangle cell = getCellRect(0, column, true);
        int x = cell.x + clampView(position.dx(), cell.width - 1);
        int stride = getRowHeight();
        Dimension preferred = getPreferredSize();
        int maxY = Math.max(0, preferred.height - extent.height);
        int offset = clampView(position.dy(), stride - 1);
        long lastTopRow = Math.max(0, (maxY - offset) / stride);
        long targetOrigin = Math.clamp(window.first(), Math.max(0, position.row() - lastTopRow), position.row());
        if (window.scrollBy(targetOrigin - window.first()) != 0)
            ((AbstractTableModel) getModel()).fireTableDataChanged();
        int row = Math.max(0, window.view(position.row()));
        int y = getCellRect(row, column, true).y + offset;
        viewport.setViewPosition(new Point(clampView(x, Math.max(0, preferred.width - extent.width)),
                clampView(y, maxY)));
    }

    void queueViewRestore() {
        if (pendingView == null || viewRestoreQueued || rebuilding || updatingTheme) return;
        viewRestoreQueued = true;
        SwingUtilities.invokeLater(() -> {
            viewRestoreQueued = false;
            if (pendingView == null) return;
            Selection saved = selection();
            rebuilding = true;
            boolean wasScrolling = scrolling;
            scrolling = true;
            try {
                applyPendingView();
                if (pendingView == null) restoreSelection(saved);
            } finally {
                scrolling = wasScrolling;
                rebuilding = false;
            }
        });
    }

    private void trackViewport() {
        JViewport viewport = enclosingViewport();
        if (viewport == trackedViewport) return;
        if (trackedViewport != null) trackedViewport.removeChangeListener(viewportChange);
        trackedViewport = viewport;
        if (viewport != null) viewport.addChangeListener(viewportChange);
    }

    private void selectionChanged() {
        if (rebuilding || updatingTheme) return;
        retainedSelection = null;
        if (getSelectedRow() >= 0 && getSelectedColumn() >= 0) offscreenRow = -1;
        cancelIfMoved();
    }

    void applyPalette(GridPalette colors) {
        palette = Objects.requireNonNull(colors);
        if (colors == GridPalette.LIGHT)
            applySystemColors();
        else
            applyDarkColors(colors);
        setGridColor(colors.GRID());
        if (headerMenu != null) SwingUtilities.updateComponentTreeUI(headerMenu);
        if (getDefaultRenderer(Object.class) instanceof JComponent renderer) renderer.updateUI();
        if (getTableHeader().getDefaultRenderer() instanceof JComponent renderer) renderer.updateUI();
        if (rowHeader != null) rowHeader.refresh();
        revalidate();
        repaint();
    }

    /** Preserve the original light appearance, including platform-specific header colors. */
    private void applySystemColors() {
        setBackground(UIManager.getColor("Table.background"));
        setForeground(UIManager.getColor("Table.foreground"));
        setSelectionBackground(UIManager.getColor("Table.selectionBackground"));
        setSelectionForeground(UIManager.getColor("Table.selectionForeground"));
        getTableHeader().setBackground(UIManager.getColor("TableHeader.background"));
        getTableHeader().setForeground(UIManager.getColor("TableHeader.foreground"));
    }

    private void applyDarkColors(GridPalette colors) {
        setBackground(colors.BACKGROUND());
        setForeground(colors.INK());
        setSelectionBackground(colors.SELECT_BG());
        setSelectionForeground(colors.INK());
        getTableHeader().setBackground(colors.HEADER_BG());
        getTableHeader().setForeground(colors.HEADER_INK());
    }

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
        applyPalette(palette);
        getTableHeader().setResizingAllowed(false);
        getTableHeader().setReorderingAllowed(false);
        setDefaultRenderer(Object.class, new CellRenderer());
        installHeaderMenu();
        rewrap(width);
        addPropertyChangeListener("font", event -> refreshMetrics(getFont(), metrics.headingFont()));
        getTableHeader().addPropertyChangeListener("font",
                event -> refreshMetrics(metrics.dataFont(), getTableHeader().getFont()));
        getSelectionModel().addListSelectionListener(e -> selectionChanged());
        getColumnModel().getSelectionModel().addListSelectionListener(e -> selectionChanged());
        addFocusListener(new FocusAdapter() {
            public void focusGained(FocusEvent e) { focused = true; repaint(); }

            public void focusLost(FocusEvent e) { focused = false; cancelInput(); }
        });
        for (char digit : "0123456789abcdefABCDEF".toCharArray()) {
            bind(KeyStroke.getKeyStroke(digit), "hex-" + digit, () -> input(Character.digit(digit, 16)));
        }
        bind(KeyStroke.getKeyStroke("ESCAPE"), "cancel-hex", this::escape);
        bind(KeyStroke.getKeyStroke("ENTER"), "find-next-enter", this::findNext);
        bind(KeyStroke.getKeyStroke("F3"), "find-next", this::findNext);
        bind(KeyStroke.getKeyStroke("shift F3"), "find-previous", this::findPrevious);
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
            if ((event.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) != 0) {
                trackViewport();
                installBoundaryScroll();
            }
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) queueViewRestore();
        });
    }

    boolean previewVisible() { return previewVisible; }

    void setPreviewVisible(boolean visible) {
        requireEdt();
        if (previewVisible == visible) return;
        cancelInput();
        characterEntry = false;
        previewVisible = visible;
        enableInputMethods(visible);
        refreshMetrics();
    }

    private void resizeColumns(int side) {
        for (int i = 0; i < getColumnCount(); i++) {
            TableColumn column = getColumnModel().getColumn(i);
            column.setMinWidth(side);
            column.setMaxWidth(side);
            column.setPreferredWidth(side);
            column.setWidth(side);
        }
    }

    @Override
    protected void processMouseEvent(MouseEvent e) {
        boolean press = e.getID() == MouseEvent.MOUSE_PRESSED && SwingUtilities.isLeftMouseButton(e);
        if (press) applyMousePress(e);
        super.processMouseEvent(e);
        if (press) repaint();
    }

    /**
     * Left-button press half decision shared with frame rendering; no frame-only mode.
     * Clicking top vs bottom of a cell switches character vs hex input before any key.
     */
    void applyMousePress(MouseEvent e) {
        int row = rowAtPoint(e.getPoint());
        int col = columnAtPoint(e.getPoint());
        boolean top = false;
        if (previewVisible && row >= 0 && col >= 0) top = topHalf(getCellRect(row, col, false), e.getY());
        if (top != characterEntry) cancelInput();
        characterEntry = top;
        enableInputMethods(top);
        repaint();
    }

    /** Cell is split at its vertical middle; top half takes character input, bottom half hex. */
    static boolean topHalf(Rectangle cell, int y) {
        return y - cell.y < GridMetrics.bandBoundary(cell.height);
    }

    @Override
    protected void processKeyEvent(KeyEvent e) {
        char c = e.getKeyChar();
        if (characterEntry && e.getID() == KeyEvent.KEY_TYPED && !e.isControlDown()
                && !e.isMetaDown() && !e.isAltDown() && c != KeyEvent.CHAR_UNDEFINED
                && !Character.isISOControl(c)) {
            commitCharacters(String.valueOf(c));
            e.consume();
            return;
        }
        super.processKeyEvent(e);
    }

    @Override
    public void setRowHeight(int rowHeight) {
        if (window == null || rebuilding || updatingTheme) {
            super.setRowHeight(rowHeight);
            return;
        }
        requireEdt();
        updateGeometry(metrics.withRowHeight(rowHeight), false, -1);
    }

    @Override
    protected void configureEnclosingScrollPane() {
        super.configureEnclosingScrollPane();
        installBoundaryScroll();
    }

    @Override
    protected void unconfigureEnclosingScrollPane() {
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
        if (textMode) setSearch(query, false);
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
        return characterCaret(composition.length());
    }

    private Rectangle characterCaret(int insertion) {
        long index = selectedIndex();
        if (index < 0) return new Rectangle();
        int row = window.view(layout.row(index));
        if (row < 0) return new Rectangle();
        Rectangle cell = getCellRect(row, layout.column(index), false);
        Rectangle band = metrics.previewBand(cell, true);
        return new Rectangle(metrics.compositionCaret(band, composition, insertion), band.y, 1, band.height);
    }

    @Override
    public InputMethodRequests getInputMethodRequests() { return inputMethodRequests; }

    @Override
    protected void processInputMethodEvent(InputMethodEvent event) {
        if (previewVisible && event.getID() == InputMethodEvent.INPUT_METHOD_TEXT_CHANGED) applyInputMethodText(event);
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
        requireEdt();
        WrapLayout next = new WrapLayout(width);
        abortSearch();
        currentHit = -1;
        long anchor = layout == null ? 0 : Math.max(0, selectedIndex());
        cancelInput();
        offscreenRow = -1;
        retainedSelection = null;
        layout = next;
        Font dataFont = metrics == null ? null : metrics.dataFont();
        Font headingFont = metrics == null ? null : metrics.headingFont();
        updateGeometry(resolveMetrics(dataFont, headingFont), true, anchor);
        invalidatePreview();
        laidOutBytes = session.size();
    }

    private void installGridModel() {
        setModel(new AbstractTableModel() {
            public int getRowCount() { return window.size(); }

            public int getColumnCount() { return layout.width(); }

            public String getColumnName(int col) { return headerText(col); }

            public Object getValueAt(int row, int col) {
                long index = indexAt(row, col);
                if (index < 0) return "";
                if (index == pendingIndex)
                    return Integer.toHexString(high).toUpperCase(java.util.Locale.ROOT) + "_";
                try {
                    return HexFormat.of().withUpperCase().toHexDigits(session.get(index));
                } catch (UncheckedIOException e) {
                    return "!";
                }
            }
        });
        setCellSelectionEnabled(true);
        setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
    }

    // ---- per-tab column names (view only; never touches data, unsaved state, or history) ----

    /** Name for zero-based {@code column} inside the record, or "" when it uses the default number. */
    String columnName(int column) {
        return columnNames.getOrDefault(column, "");
    }

    /**
     * Sets or clears (empty/blank/null) the name for {@code column}. Same name may repeat across
     * columns. Does not change bytes, the unsaved flag, undo/redo, selection, or cell width. A name
     * on a column outside the current width is retained for this tab and reappears when W grows.
     */
    void setColumnName(int column, String name) {
        requireEdt();
        if (column < 0) return;
        boolean hadNames = hasVisibleColumnNames();
        if (name == null || name.isBlank())
            columnNames.remove(column);
        else
            columnNames.put(column, name);
        if (column < getColumnCount()) {
            getColumnModel().getColumn(column).setHeaderValue(headerText(column));
        }
        if (hasVisibleColumnNames() != hadNames)
            refreshMetrics();
        else
            getTableHeader().repaint();
    }

    /** Column names for saving: only names inside the current width, keyed by zero-based column. */
    java.util.SortedMap<Integer, String> columnNamesSnapshot() {
        java.util.SortedMap<Integer, String> out = new java.util.TreeMap<>();
        int width = layout == null ? Integer.MAX_VALUE : layout.width();
        for (var entry : columnNames.entrySet()) {
            if (entry.getKey() >= 0 && entry.getKey() < width) out.put(entry.getKey(), entry.getValue());
        }
        return out;
    }

    /** Applies a saved layout: switches record length and column names together via {@link #rewrap}. */
    void applyLayout(int width, java.util.Map<Integer, String> names) {
        // Validate width + build the replacement map BEFORE mutating anything, so a bad input
        // leaves the current layout untouched. Apply atomically, then rewrap.
        if (width < 1 || width > jp.recordhex.core.SavedLayout.MAX_WIDTH) {
            throw new IllegalArgumentException("レコード長は1〜" + jp.recordhex.core.SavedLayout.MAX_WIDTH + "です: " + width);
        }
        java.util.TreeMap<Integer, String> next = new java.util.TreeMap<>();
        if (names != null) {
            for (var entry : names.entrySet()) {
                Integer column = entry.getKey();
                String name = entry.getValue();
                if (column != null && column >= 0 && name != null && !name.isBlank()) {
                    next.put(column, name); // a Map cannot carry duplicate normalized keys
                }
            }
        }
        columnNames.clear();
        columnNames.putAll(next);
        rewrap(width);
        JTableHeader header = getTableHeader();
        if (header != null) header.repaint();
    }

    /** Opens the column-name editing flow for {@code column} (zero-based). */
    void editColumnNameAt(int column) {
        if (layout == null || column < 0 || column >= layout.width()) return;
        String next = columnNamePrompter.prompt(column, columnName(column));
        if (next != null) setColumnName(column, next);
    }

    void setColumnNamePrompter(ColumnNamePrompter prompter) {
        this.columnNamePrompter = prompter == null ? (column, current) -> null : prompter;
    }

    /** Asks the user for a column name. Returns null to cancel, "" to clear, else the new name. */
    @FunctionalInterface
    interface ColumnNamePrompter {
        String prompt(int column, String currentName);
    }

    /** Full header text: one-based column number, plus name when set. */
    private String headerText(int column) {
        String name = columnName(column);
        int number = column + 1;
        return name.isEmpty() ? Integer.toString(number) : number + " " + name;
    }

    private JPopupMenu headerMenu;

    /** Column-header popup, containing 列名を編集. */
    JPopupMenu columnNameMenu() { return headerMenu; }

    private void installHeaderMenu() {
        JTableHeader header = getTableHeader();
        header.setDefaultRenderer(new HeaderRenderer());
        JPopupMenu menu = new JPopupMenu();
        headerMenu = menu;
        JMenuItem editName = new JMenuItem("列名を編集");
        editName.addActionListener(e -> {
            if (headerPopupColumn >= 0) editColumnNameAt(headerPopupColumn);
        });
        menu.add(editName);
        java.awt.event.MouseAdapter trigger = new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) { maybePopup(e); }

            @Override
            public void mouseReleased(MouseEvent e) { maybePopup(e); }

            private void maybePopup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int column = header.columnAtPoint(e.getPoint());
                if (column < 0) return;
                headerPopupColumn = column;
                menu.show(header, e.getX(), e.getY());
            }
        };
        header.addMouseListener(trigger);
    }

    private int headerPopupColumn = -1;

    @Override
    protected JTableHeader createDefaultTableHeader() {
        return new JTableHeader(columnModel) {
            @Override
            public Dimension getPreferredSize() {
                if (metrics == null) return super.getPreferredSize();
                return new Dimension(getColumnModel().getTotalColumnWidth(), metrics.headerHeight());
            }
        };
    }

    private boolean hasVisibleColumnNames() {
        return !columnNames.isEmpty() && columnNames.firstKey() < layout.width();
    }

    /** Paints fixed baselines with the same theme font used to size the whole header. */
    private final class HeaderRenderer extends DefaultTableCellRenderer {
        private String number;
        private String name;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            setBackground(palette == GridPalette.LIGHT ? table.getBackground() : getTableHeader().getBackground());
            setForeground(palette == GridPalette.LIGHT ? table.getForeground() : getTableHeader().getForeground());
            setToolTipText(headerText(column));
            setFont(metrics.headingFont());
            setBorder(null);
            setText("");
            number = Integer.toString(column + 1);
            name = metrics.visibleColumnName(columnName(column), getColumnModel().getColumn(column).getWidth());
            getAccessibleContext().setAccessibleName(headerText(column));
            return this;
        }

        @Override
        protected void paintComponent(java.awt.Graphics graphics) {
            super.paintComponent(graphics);
            graphics.setFont(metrics.headingFont());
            graphics.setColor(getForeground());
            drawLine(graphics, number, 0);
            if (!name.isEmpty()) drawLine(graphics, name, 1);
        }

        private void drawLine(java.awt.Graphics graphics, String text, int line) {
            int x = (getWidth() - metrics.headings().stringWidth(text)) / 2;
            graphics.drawString(text, x, metrics.headerBaseline(line));
        }
    }

    GridRowHeader rowHeader() { return rowHeader; }

    long recordCount() { return layout.rows(session.size()); }

    /** Logical row at the top of the sliding window; used to verify dimension changes keep position. */
    long firstLogicalRow() {
        return window == null ? -1 : window.first();
    }

    long rowNumber(int viewRow) { return window.logical(viewRow) + 1; }

    String positionSummary() {
        long size = session.size();
        long cursor = selectedIndex();
        String position = cursor < 0 ? "カーソル —"
                : String.format("行 %,d  列 %,d  オフセット 0x%X",
                        layout.row(cursor) + 1, layout.column(cursor) + 1, cursor);
        return position + "   |   " + selectionSummary(size, cursor) + String.format("   |   ファイル %,d バイト", size);
    }

    private String selectionSummary(long size, long cursor) {
        Selection selected = selection();
        long firstRow = selected.rows().first();
        long lastRow = selected.rows().last();
        long firstColumn = selected.columns().first();
        long lastColumn = selected.columns().last();
        if (firstRow < 0 || firstColumn < 0) return cursor < 0 ? "選択 —" : "選択 1 バイト";
        long count = (lastRow - firstRow + 1) * (lastColumn - firstColumn + 1);
        if (lastRow == layout.rows(size) - 1) {
            int lastByteColumn = layout.column(size - 1);
            count -= Math.max(0, lastColumn - Math.max(lastByteColumn, firstColumn - 1));
        }
        if (firstRow == lastRow && firstColumn == lastColumn) return String.format("選択 %,d バイト", count);
        return String.format("選択 行 %,d–%,d / 列 %,d–%,d（%,d バイト）",
                firstRow + 1, lastRow + 1, firstColumn + 1, lastColumn + 1, count);
    }

    long indexAt(int row, int col) {
        if (row < 0 || row >= window.size() || col < 0) return -1;
        return layout.index(window.logical(row), col, session.size());
    }

    long selectedIndex() {
        if (retainedSelection != null && retainedSelection.columns().first() >= 0)
            return layout.index(retainedSelection.rows().first(), (int) retainedSelection.columns().first(),
                    session.size());
        int row = getSelectedRow();
        int col = getSelectedColumn();
        if (row >= 0 && col >= 0) return indexAt(row, col);
        if (offscreenRow < 0 || layout == null) return -1;
        return layout.index(offscreenRow, offscreenColumn, session.size());
    }

    void reveal(long index) {
        if (index < 0 || index >= session.size()) return;
        pendingView = null;
        retainedSelection = null;
        long first = window.first();
        int row = window.reveal(layout.row(index));
        if (window.first() != first) {
            cancelInput();
            ((AbstractTableModel) getModel()).fireTableDataChanged();
            rowHeader.refresh();
        }
        int col = layout.column(index);
        offscreenRow = -1;
        changeSelection(row, col, false, false);
        scrollRectToVisible(getCellRect(row, col, true));
    }

    private void moveRow(int direction) {
        Selection selected = selection();
        long logicalRow = selected.rows().first();
        if (logicalRow < 0) return;
        int column = (int) Math.max(0, selected.columns().first());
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
        Selection selected = selection();
        long logicalRow = selected.rows().first();
        int column = (int) Math.max(0, selected.columns().first());
        if (window.scrollBy(rows) == 0) return;
        retainedSelection = null;
        boolean auto = getAutoscrolls();
        setAutoscrolls(false);
        try {
            if (logicalRow >= 0) placeCaret(logicalRow, column);
            rowHeader.repaint();
            repaint();
        } finally {
            setAutoscrolls(auto);
        }
    }

    private void placeCaret(long logicalRow, int column) {
        column = Math.min(Math.max(0, column), layout.width() - 1);
        int row = window.view(logicalRow);
        if (row < 0) {
            offscreenRow = logicalRow;
            offscreenColumn = column;
            clearSelection();
            return;
        }
        offscreenRow = -1;
        changeSelection(row, column, false, false);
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
    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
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

        @Override
        public void setValue(int value) {
            if (scrolling || updatingTheme) {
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

    /**
     * Rows to slide and the viewport y when that slide is applied in full.
     * A remainder shorter than one row stays inside the viewport; it is not rounded up to a row.
     */
    record PixelScroll(long rows, int viewY) {
    }

    /**
     * Decides how a pixel delta past the current view wraps into whole rows.
     * Does not move the logical window or the viewport.
     */
    static PixelScroll pixelScroll(int delta, int viewY, int maxY, int rowHeight) {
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

    /** Applies a pixel delta that does not fit in the current view, wrapping rows into the viewport. */
    private void moveByPixels(int delta) {
        if (delta == 0 || window == null || window.size() == 0) return;
        JViewport viewport = enclosingViewport();
        int viewY = viewport == null ? 0 : viewport.getViewPosition().y;
        int maxY = viewport == null ? 0 : Math.max(0, getPreferredSize().height - viewport.getExtentSize().height);
        reflectScroll(viewport, pixelScroll(delta, viewY, maxY, getRowHeight()), maxY);
    }

    /** Slides the logical window, then shows the y chosen for the distance that actually moved. */
    private void reflectScroll(JViewport viewport, PixelScroll planned, int maxY) {
        scrolling = true;
        try {
            long before = window.first();
            if (planned.rows() != 0) slide(planned.rows());
            int nextY = reflectedViewY(planned.rows(), window.first() - before, planned.viewY(), maxY);
            if (nextY < 0 || viewport == null || nextY == viewport.getViewPosition().y) return;
            Point pos = viewport.getViewPosition();
            pos.y = nextY;
            viewport.setViewPosition(pos);
        } finally {
            scrolling = false;
        }
    }

    private void cancelIfMoved() {
        long selected = selectedIndex();
        if (pendingIndex >= 0 && selected != pendingIndex)
            cancelInput();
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

    /** Synthesizes a focus gain. Headless tests cannot deliver a real {@code FocusEvent}. */
    void gainedFocus() {
        processFocusEvent(new FocusEvent(this, FocusEvent.FOCUS_GAINED));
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
        if (session.size() == 0) {
            offscreenRow = -1;
            clearSelection();
        } else {
            reveal(index);
        }
        repaint();
        onChange.run();
    }

    void copy() {
        Selection selected = selection();
        Axis rows = selected.rows();
        Axis columns = selected.columns();
        if (rows.first() < 0 || columns.first() < 0) return;
        session.copyRegion(rows.first(), (int) columns.first(), (int) (rows.last() - rows.first() + 1),
                (int) (columns.last() - columns.first() + 1), layout.width());
    }

    /** Pastes once at the top-left of the selection. Discards an uncommitted nibble first. */
    void paste() {
        Selection selected = selection();
        long originRow = selected.rows().first();
        int originColumn = (int) selected.columns().first();
        if (originRow < 0 || originColumn < 0) return;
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
            afterRow = selection().rows().first();
            if (afterRow < 0) return;
        }
        long caret = session.insertRecord(afterRow, layout.width());
        currentHit = -1;
        hitRow = Long.MIN_VALUE;
        abortSearch();
        adoptSize();
        reveal(caret);
        onChange.run();
    }

    /** True when a cell or logical row is selected on a non-empty file. */
    boolean hasLogicalSelection() {
        return session.size() > 0 && selectedIndex() >= 0;
    }

    /**
     * Deletes whole rows covered by the current selection at the current width, as one undo step.
     * 1 cell -> its row; rectangular -> all rows from top to bottom edge, regardless of columns.
     * An uncommitted nibble or IME composition is cancelled first. Rectangle selection is cleared.
     * Afterwards the caret moves to column 0 of the original first removed row if a following
     * record remains, else column 0 of the last remaining row; an empty file clears selection.
     */
    void deleteRecord() {
        cancelInput();
        if (session.size() == 0) return;
        Axis rows = selection().rows();
        if (rows.first() < 0) return;
        long target = session.deleteRecords(rows.first(), rows.last(), layout.width());
        currentHit = -1;
        hitRow = Long.MIN_VALUE;
        abortSearch();
        adoptSize();
        if (target < 0) {
            offscreenRow = -1;
            clearSelection();
        } else {
            reveal(target);
        }
        invalidatePreview();
        repaint();
        onChange.run();
    }

    /** Rebuilds the row window after a splice. Byte positions stay with WrapLayout. */
    private void adoptSize() {
        if (session.size() == laidOutBytes) return;
        window = new RowWindow(recordCount(), metrics.rowHeight());
        // Clear JTable's per-row size cache after changes to the model's row count.
        super.setRowHeight(metrics.rowHeight());
        laidOutBytes = session.size();
        invalidatePreview();
        retainedSelection = null;
        ((AbstractTableModel) getModel()).fireTableDataChanged();
        updateGeometry(metrics.withRecordCount(recordCount()), false, -1);
    }

    /**
     * Installs the needle and drops an in-flight search when the bytes or the mode change.
     * Equal bytes keep the current hit. An empty or rejected query clears it.
     */
    String searchQuery() { return query; }

    boolean hexSearch() { return !textMode; }

    void setSearch(String text, boolean hex) {
        String nextQuery = text == null ? "" : text;
        boolean nextText = !hex;
        byte[] next = compile(nextQuery, hex);
        if (nextText == textMode && java.util.Arrays.equals(next, needle)) {
            query = nextQuery;
            return;
        }
        query = nextQuery;
        textMode = nextText;
        needle = next;
        currentHit = -1;
        hitRow = Long.MIN_VALUE;
        abortSearch();
        repaint();
    }

    void findNext() { find(true); }

    void findPrevious() { find(false); }

    void searchBudget(int budget) { this.budget = Math.max(1, budget); }

    void onSearchChunk(Runnable hook) {
        chunkHook = hook == null ? () -> {
        } : hook;
    }

    void beforeSearchMatch(Runnable hook) {
        beforeFound = hook == null ? () -> {
        } : hook;
    }

    boolean searchRunning() { return searching; }

    RuntimeException searchFailure() { return searchFailure; }

    long currentHit() { return currentHit; }

    /** One current hit, never a file-sized list. The paint cache is a single visible row. */
    int retainedHitCount() {
        return currentHit < 0 ? 0 : 1;
    }

    int searchPaintSpan() { return hitCovered.length; }

    private byte[] compile(String text, boolean hex) {
        if (hex) return RecordSearch.parseHex(text);
        if (text.isEmpty()) return null;
        byte[] encoded = RecordText.encode(text, charset);
        return encoded == null || encoded.length == 0 ? null : encoded;
    }

    /**
     * Drops an uncommitted nibble and any search still walking this grid.
     * A confirmed hit, its highlight, and the query stay, so Esc only interrupts the walk.
     */
    void escape() {
        cancelInput();
        abortSearch();
    }

    private void abortSearch() {
        runId++;
        searching = false;
    }

    private void find(boolean forward) {
        if (needle == null || needle.length == 0 || layout == null || session.size() == 0) return;
        cancelInput();
        searchFailure = null;
        long origin = forward ? forwardOrigin() : backwardOrigin();
        Run run = new Run(forward, origin);
        searching = true;
        SwingUtilities.invokeLater(() -> step(run));
    }

    /** Forward includes the caret unless it is already the active hit, which then starts on the next byte. */
    private long forwardOrigin() {
        long anchor = selectedIndex();
        if (anchor < 0) return 0;
        if (anchor != currentHit) return anchor;
        return anchor == Long.MAX_VALUE ? anchor : anchor + 1;
    }

    /** Backward includes the caret unless it is already the active hit. No caret starts at the last byte. */
    private long backwardOrigin() {
        long anchor = selectedIndex();
        if (anchor < 0) return session.size() - 1;
        if (anchor == currentHit) return anchor - 1;
        return anchor;
    }

    private boolean same(Run run) {
        return run.id == runId
                && run.revision == session.revision()
                && run.width == layout.width()
                && run.needle == needle
                && run.text == textMode;
    }

    private void step(Run run) {
        try {
            if (!same(run)) {
                retire(run);
                return;
            }
            chunkHook.run();
            if (!same(run)) {
                retire(run);
                return;
            }
            if (run.forward)
                stepForward(run);
            else
                stepBackward(run);
        } catch (RuntimeException e) {
            retire(run);
            searchFailure = e;
            throw e;
        }
    }

    private void stepForward(Run run) {
        long size = session.size();
        long end = run.wrapping ? Math.min(Math.max(run.origin, 0), size) : size;
        if (!walkForward(run, end)) return;
        if (!run.wrapping && run.origin > 0) {
            run.wrapping = true;
            run.cursor = 0;
            SwingUtilities.invokeLater(() -> step(run));
            return;
        }
        miss(run);
    }

    private void stepBackward(Run run) {
        long size = session.size();
        if (!run.wrapping) {
            if (!walkBackward(run, 0)) return;
            if (size > 0 && run.origin < size - 1) {
                run.wrapping = true;
                run.cursor = size - 1;
                SwingUtilities.invokeLater(() -> step(run));
                return;
            }
            miss(run);
            return;
        }
        if (!walkBackward(run, run.origin + 1)) return;
        miss(run);
    }

    /** One budgeted forward segment. False when it found, queued more, or was interrupted. */
    private boolean walkForward(Run run, long end) {
        if (run.cursor >= end) return true;
        var scanned = RecordSearch.forward(session, run.width, run.needle, run.cursor, end, budget,
                beforeFound, () -> !same(run));
        return advance(run, scanned);
    }

    /** One budgeted backward segment. False when it found, queued more, or was interrupted. */
    private boolean walkBackward(Run run, long low) {
        if (run.cursor < low) return true;
        var scanned = RecordSearch.backward(session, run.width, run.needle, run.cursor, low, budget,
                beforeFound, () -> !same(run));
        return advance(run, scanned);
    }

    /** Applies a segment result. True only when the walk should continue at the next boundary. */
    private boolean advance(Run run, RecordSearch.Step scanned) {
        if (stop(run, scanned)) return false;
        if (scanned.status() == RecordSearch.Status.FOUND) {
            apply(run, scanned.match());
            return false;
        }
        if (scanned.status() == RecordSearch.Status.MORE) {
            run.cursor = scanned.resume();
            SwingUtilities.invokeLater(() -> step(run));
            return false;
        }
        return true;
    }

    private boolean stop(Run run, RecordSearch.Step step) {
        if (same(run) && step.status() != RecordSearch.Status.CANCELLED) return false;
        retire(run);
        return true;
    }

    private void apply(Run run, long match) {
        if (!same(run)) {
            retire(run);
            return;
        }
        currentHit = match;
        retire(run);
        reveal(match);
        repaint();
    }

    private void miss(Run run) {
        if (!same(run)) {
            retire(run);
            return;
        }
        currentHit = -1;
        retire(run);
        repaint();
    }

    private void retire(Run run) {
        if (run.id == runId) searching = false;
    }

    private boolean coversCurrent(long index) {
        if (index < 0 || currentHit < 0 || needle == null || needle.length == 0) return false;
        if (index < currentHit || index >= currentHit + needle.length) return false;
        if (layout.row(index) != layout.row(currentHit)) return false;
        try {
            return RecordSearch.startsAt(session, layout.width(), needle, currentHit);
        } catch (UncheckedIOException e) {
            return false;
        }
    }

    private boolean coversAny(long index) {
        if (index < 0 || needle == null || needle.length == 0) return false;
        long row = layout.row(index);
        if (hitRow != row || hitRevision != session.revision() || hitNeedle != needle || hitWidth != layout.width()) {
            fillHits(row);
        }
        int column = layout.column(index);
        return column < hitCovered.length && hitCovered[column];
    }

    private void fillHits(long row) {
        hitRow = row;
        hitRevision = session.revision();
        hitNeedle = needle;
        hitWidth = layout.width();
        long start = layout.index(row, 0, session.size());
        if (start < 0 || needle == null || needle.length == 0) {
            hitCovered = new boolean[0];
            return;
        }
        int length = (int) Math.min(layout.width(), session.size() - start);
        boolean[] covered = new boolean[length];
        int n = needle.length;
        if (n <= length) {
            for (int column = 0; column <= length - n; column++) {
                boolean same;
                try {
                    same = RecordSearch.startsAt(session, layout.width(), needle, start + column);
                } catch (UncheckedIOException e) {
                    same = false;
                }
                if (!same) continue;
                for (int i = 0; i < n; i++)
                    covered[column + i] = true;
            }
        }
        hitCovered = covered;
    }

    private final class Run {
        final long id = ++runId;
        final byte[] needle = HexGrid.this.needle;
        final int width = layout.width();
        final long revision = session.revision();
        final boolean text = textMode;
        final boolean forward;
        final long origin;
        long cursor;
        boolean wrapping;

        Run(boolean forward, long origin) {
            this.forward = forward;
            this.origin = origin;
            this.cursor = origin;
        }
    }

    private Color cellBackground(JTable table, boolean selected, long index, String shown) {
        boolean current = coversCurrent(index);
        return palette.background(table.getBackground(), inputAt(index), selected, index < 0, current,
                otherHit(index, current), changedAt(index), "FF".equals(shown));
    }

    /** Input, including an uncommitted nibble or an IME composition, outranks every other color. */
    private boolean inputAt(long index) {
        return index >= 0 && (index == pendingIndex || composingAt(index));
    }

    private boolean composingAt(long index) {
        return index == compositionIndex && !composition.isEmpty();
    }

    private boolean otherHit(long index, boolean current) {
        return !current && coversAny(index);
    }

    private boolean changedAt(long index) {
        return index >= 0 && session.changed(index);
    }

    /**
     * Thin frame around the half of {@code index} that receives input. Same input detection as typing
     * ({@link #characterEntry}) and same edit target as {@link #selectedIndex()}; only when the grid
     * has input focus, preview is on, and the target cell is actually shown.
     */
    boolean frameOn(JTable table, long index) {
        return previewVisible && (table.hasFocus() || focused)
                && index >= 0 && index == selectedIndex();
    }

    private String characterLine(long index, int row, int col) {
        if (showsComposition(index)) return composition;
        if (previewVisible && index >= 0) return previewAt(row, col);
        return "";
    }

    private boolean showsComposition(long index) {
        return index >= 0 && index == selectedIndex() && !composition.isEmpty();
    }

    private static String shownText(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String unreadableTip(Object value) {
        return "!".equals(value) ? "ファイルを読み取れません" : null;
    }

    private final class CellRenderer extends DefaultTableCellRenderer {
        private String characterText = "";
        private String hexText = "";
        private boolean frameShown;
        private boolean frameTop;

        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                boolean focus, int row, int col) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, col);
            if (table.getFont() != null) setFont(table.getFont());
            // The native renderer border paints after paintComponent. In preview mode the input
            // frame is the only focus border, so a Look and Feel cannot paint over either line.
            if (previewVisible) setBorder(null);
            setHorizontalAlignment(CENTER);
            long index = indexAt(row, col);
            String shown = shownText(value);
            Color background = cellBackground(table, selected, index, shown);
            setBackground(background);
            setForeground(palette == GridPalette.LIGHT && background.equals(table.getBackground())
                    ? table.getForeground()
                    : palette.INK());
            setToolTipText(unreadableTip(value));
            hexText = shown;
            characterText = characterLine(index, row, col);
            frameShown = frameOn(table, index);
            frameTop = characterEntry;
            setText("");
            return this;
        }

        @Override
        protected void paintComponent(java.awt.Graphics g) {
            super.paintComponent(g);
            Rectangle cell = new Rectangle(0, 0, getWidth(), getHeight());
            if (!previewVisible) {
                metrics.paintData(g, hexText, cell, palette.hexInk(hexText, getForeground()), false);
                return;
            }
            Rectangle top = metrics.previewBand(cell, true);
            Rectangle bottom = metrics.previewBand(cell, false);
            metrics.paintData(g, characterText, top, getForeground(), true);
            metrics.paintData(g, hexText, bottom, palette.hexInk(hexText, getForeground()), true);
            if (frameShown) drawFrame(g, frameTop ? top : bottom);
        }

        /** One-pixel ring inside the input-receiving band, clear of text and grid lines. */
        private void drawFrame(java.awt.Graphics g, Rectangle band) {
            int inset = GridMetrics.FRAME_INSET;
            g.setColor(palette.INPUT_FRAME());
            int bottomInset = frameTop ? 0 : inset;
            g.drawRect(band.x + inset, band.y + inset, band.width - 2 * inset - 1,
                    band.height - inset - bottomInset - 1);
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
            while (end < length && readable[end])
                end++;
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
            for (char c = text.first(); c != CharacterIterator.DONE; c = text.next())
                buffer.append(c);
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
            if (next < session.size())
                reveal(next);
            else
                reveal(session.size() - 1);
        }
        onChange.run();
    }

    private static Charset charset(String name) { return Charset.forName(name); }

    private final class CharacterInput implements InputMethodRequests {
        public Rectangle getTextLocation(TextHitInfo offset) {
            int insertion = offset == null ? composition.length()
                    : Math.clamp(offset.getInsertionIndex(), 0, composition.length());
            if (insertion > 0 && insertion < composition.length()
                    && Character.isLowSurrogate(composition.charAt(insertion)))
                insertion--;
            Rectangle caret = characterCaret(insertion);
            if (isShowing()) {
                java.awt.Point origin = getLocationOnScreen();
                caret.translate(origin.x, origin.y);
            }
            return caret;
        }

        public TextHitInfo getLocationOffset(int x, int y) { return null; }

        public int getInsertPositionOffset() { return 0; }

        public AttributedCharacterIterator getCommittedText(int begin, int end,
                AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }

        public int getCommittedTextLength() { return 0; }

        public AttributedCharacterIterator getSelectedText(AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }

        public AttributedCharacterIterator cancelLatestCommittedText(
                AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }
    }
}
