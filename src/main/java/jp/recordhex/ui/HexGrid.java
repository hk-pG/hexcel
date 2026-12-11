package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.RowWindow;
import jp.recordhex.core.WrapLayout;
import jp.recordhex.ui.GridViewState.Selection;

import java.awt.Rectangle;
import java.awt.event.FocusEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.im.InputMethodRequests;
import java.nio.charset.Charset;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import javax.swing.*;
import javax.swing.table.JTableHeader;

final class HexGrid extends JTable {
    private final EditSession session;
    private final GridRowHeader rowHeader = new GridRowHeader(this);
    private boolean previewVisible = true;
    private Charset charset = Charset.forName("MS932");
    private final GridPreview preview;
    private final GridInput input;
    private final GridEdits edits;
    private final GridScrolling scrolling = new GridScrolling(new GridScrollingHost(this));
    private final GridViewState viewState = new GridViewState(new GridViewStateHost(this), scrolling);
    private final GridNavigation navigation;
    private final GridGeometry geometry;
    private final GridSearch search;
    private final GridColumnNames columnNames = new GridColumnNames();
    private final GridColumnHeader defaultColumnHeader;

    private GridPalette palette = GridPalette.LIGHT;

    GridPalette palette() { return palette; }

    GridDisplay display() { return geometry.getDisplay(); }

    GridMetrics metrics() { return geometry.getMetrics(); }

    WrapLayout wrapLayout() { return geometry == null ? null : geometry.getLayout(); }

    RowWindow rowWindow() { return geometry == null ? null : geometry.getWindow(); }

    /** Font catalog used to resolve the configured family; injected in tests. */
    void setFonts(GridFonts fonts) {
        geometry.setFonts(fonts);
    }

    void applyDisplay(GridDisplay next) { geometry.applyDisplay(next); }

    boolean isUpdatingTheme() { return viewState.isUpdatingTheme(); }

    void beginThemeUpdate() { viewState.beginThemeUpdate(); }

    void finishThemeUpdate() { viewState.finishThemeUpdate(() -> geometry.refreshMetrics(null, null)); }

    void queueViewRestore() { viewState.queueRestore(); }

    void applyPalette(GridPalette colors) {
        palette = Objects.requireNonNull(colors);
        GridAppearance.apply(this, defaultColumnHeader, rowHeader, colors);
    }

    HexGrid(EditSession session, int width, Runnable onChange) {
        this(session, width, Charset.forName("MS932"), onChange);
    }

    HexGrid(EditSession session, int width, Charset charset, Runnable onChange) {
        // JTable installed the header returned by createDefaultTableHeader during construction.
        defaultColumnHeader = (GridColumnHeader) getTableHeader();
        this.session = session;
        navigation = new GridNavigation(this, session, viewState);
        preview = new GridPreview(session);
        search = new GridSearch(session, () -> GridGeometry.getRecordWidth(this), this::reveal, this::repaint);
        geometry = new GridGeometry(this, session, viewState, preview, search, super::setRowHeight);
        this.charset = Objects.requireNonNull(charset);
        input = new GridInput(session, new GridInputHost(this, preview, onChange));
        edits = new GridEdits(session, new GridEditsHost(this, preview, search), onChange);
        enableInputMethods(true);
        enableEvents(java.awt.AWTEvent.INPUT_METHOD_EVENT_MASK);
        setAutoResizeMode(AUTO_RESIZE_OFF);
        setCellSelectionEnabled(true);
        setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
        setShowGrid(true);
        applyPalette(palette);
        getTableHeader().setResizingAllowed(false);
        getTableHeader().setReorderingAllowed(false);
        setDefaultRenderer(Object.class,
                new GridCellRenderer(new GridCellValues(this, session, input, search)::cellState));
        defaultColumnHeader.installMenu();
        rewrap(width);
        GridEventWiring.registerTableListeners(this, () -> geometry.refreshMetrics(getFont(), metrics().headingFont()),
                () -> geometry.refreshMetrics(metrics().dataFont(), getTableHeader().getFont()),
                () -> GridEventWiring.selectionChanged(viewState, input::cancelIfMoved), input::focusChanged);
        GridEventWiring.bindKeys(this, this::input, this::escape, this::findNext, this::findPrevious,
                navigation::moveRow, scrolling, edits);
        GridEventWiring.registerScrollListeners(this, scrolling, viewState::trackViewport, this::queueViewRestore);
    }

    boolean previewVisible() { return previewVisible; }

    void setPreviewVisible(boolean visible) {
        GridEventWiring.requireEdt();
        if (previewVisible == visible) return;
        input.resetBand();
        previewVisible = visible;
        enableInputMethods(visible);
        geometry.refreshMetrics();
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
    void applyMousePress(MouseEvent e) { GridEventWiring.applyMousePress(this, input, e); }

    @Override
    protected void processKeyEvent(KeyEvent e) {
        if (input.getCharacterInput().typeCharacter(e)) {
            e.consume();
            return;
        }
        super.processKeyEvent(e);
    }

    @Override
    public void setRowHeight(int rowHeight) {
        if (rowWindow() == null || viewState.isGeometryChanging()) {
            super.setRowHeight(rowHeight);
            return;
        }
        geometry.resizeRows(rowHeight);
    }

    @Override
    protected void configureEnclosingScrollPane() {
        super.configureEnclosingScrollPane();
        scrolling.installBoundaryScroll();
    }

    @Override
    protected void unconfigureEnclosingScrollPane() {
        scrolling.uninstallBoundaryScroll();
        super.unconfigureEnclosingScrollPane();
    }

    GridEdits edits() { return edits; }

    Charset charset() { return charset; }

    void setCharset(Charset charset) {
        this.charset = Objects.requireNonNull(charset);
        input.getCharacterInput().clearComposition();
        preview.invalidate();
        if (!hexSearch()) setSearch(searchQuery(), false);
        repaint();
    }

    /** Character row for one cell. Blank when the byte continues a character or the cell is padding. */
    String previewAt(int row, int col) {
        long index = indexAt(row, col);
        if (index < 0) return "";
        return preview.at(rowWindow().logical(row), col, wrapLayout(), charset);
    }

    @Override
    public InputMethodRequests getInputMethodRequests() { return input == null ? null : input.getCharacterInput(); }

    @Override
    protected void processInputMethodEvent(InputMethodEvent event) {
        GridEventWiring.applyInputMethodEvent(input, previewVisible, event);
        super.processInputMethodEvent(event);
    }

    void rewrap(int width) { geometry.rewrap(width); }

    void installGridModel() {
        setModel(new GridTableModel(this, session, input));
        setCellSelectionEnabled(true);
        setSelectionMode(ListSelectionModel.SINGLE_INTERVAL_SELECTION);
    }

    // ---- per-tab column names (view only; never touches data, unsaved state, or history) ----

    /** Name for zero-based {@code column} inside the record, or "" when it uses the default number. */
    String columnName(int column) {
        return columnNames.get(column);
    }

    /**
     * Sets or clears (empty/blank/null) the name for {@code column}. Same name may repeat across
     * columns. Does not change bytes, the unsaved flag, undo/redo, selection, or cell width. A name
     * on a column outside the current width is retained for this tab and reappears when W grows.
     */
    void setColumnName(int column, String name) {
        columnNames.updateHeader(this, column, name, geometry::refreshMetrics);
    }

    boolean hasVisibleColumnNames() { return columnNames.hasVisibleNames(wrapLayout().width()); }

    SortedMap<Integer, String> columnNamesSnapshot() { return columnNames.snapshot(this); }

    void applyLayout(int width, Map<Integer, String> names) { columnNames.applyLayout(this, width, names); }

    GridColumnHeader columnHeader() { return defaultColumnHeader; }

    void setColumnNamePrompter(GridColumnHeader.ColumnNamePrompter prompter) {
        defaultColumnHeader.setColumnNamePrompter(prompter);
    }

    @Override
    protected JTableHeader createDefaultTableHeader() {
        return new GridColumnHeader(columnModel, new GridColumnHeader.Access() {
            @Override
            public GridMetrics metrics() { return geometry == null ? null : HexGrid.this.metrics(); }

            @Override
            public GridPalette palette() { return HexGrid.this.palette(); }

            @Override
            public String columnName(int column) { return HexGrid.this.columnName(column); }

            @Override
            public boolean canEditName(int column) {
                return column >= 0 && column < GridGeometry.getRecordWidth(HexGrid.this);
            }

            @Override
            public void setColumnName(int column, String name) { HexGrid.this.setColumnName(column, name); }
        });
    }

    GridRowHeader rowHeader() { return rowHeader; }

    long recordCount() { return geometry.getRecordCount(); }

    long rowNumber(int viewRow) { return rowWindow().logical(viewRow) + 1; }

    String positionSummary() {
        return GridPositionSummary.format(wrapLayout(), session.size(), selectedIndex(), selection());
    }

    Selection selection() { return viewState.getSelectionState().capture(); }

    long indexAt(int row, int col) { return navigation.indexAt(row, col); }

    long selectedIndex() { return viewState.getSelectionState().selectedIndex(wrapLayout(), session.size()); }

    void reveal(long index) { navigation.reveal(index); }

    /** Keeps the caret on the same logical byte while the display range moves by {@code rows}. */
    void slide(long rows) {
        navigation.slide(rows);
    }

    /**
     * At the top of the pixel view there is no previous row, so Swing reports a zero unit increment
     * and never asks to scroll. One row remains available when the logical window starts later in the file.
     */
    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
        int increment = super.getScrollableUnitIncrement(visibleRect, orientation, direction);
        return GridNavigation.unitIncrement(this, increment, visibleRect, orientation, direction);
    }

    void clearLogicalSelection() { navigation.clearLogicalSelection(); }

    void cancelInput() { input.cancelInput(); }

    /** Drops an uncommitted hex digit and IME composition before a save writes the session. */
    void prepareSave() {
        cancelInput();
    }

    /** Synthesizes a focus change. Headless tests cannot deliver a real {@code FocusEvent}. */
    void simulateFocus(boolean gained) {
        processFocusEvent(new FocusEvent(this, gained ? FocusEvent.FOCUS_GAINED : FocusEvent.FOCUS_LOST));
    }

    void input(int digit) { input.input(digit); }

    /** True when a cell or logical row is selected on a non-empty file. */
    boolean hasLogicalSelection() {
        return navigation.hasLogicalSelection();
    }

    /** Rebuilds the row window after a splice. Byte positions stay with WrapLayout. */
    void adoptSize() {
        geometry.adoptSize();
    }

    String searchQuery() { return search.getQuery(); }

    boolean hexSearch() { return search.isHex(); }

    void setSearch(String text, boolean hex) {
        search.updateQuery(text, hex, charset);
    }

    void findNext() { search.find(true, this::cancelInput, this::selectedIndex); }

    void findPrevious() { search.find(false, this::cancelInput, this::selectedIndex); }

    void searchBudget(int budget) { search.setBudget(budget); }

    void onSearchChunk(Runnable hook) { search.setChunkHook(hook); }

    boolean searchRunning() { return search.isRunning(); }

    RuntimeException searchFailure() { return search.getFailure(); }

    long currentHit() { return search.getCurrentHit(); }

    GridSearch search() { return search; }

    /**
     * Drops an uncommitted nibble and any search still walking this grid.
     * A confirmed hit, its highlight, and the query stay, so Esc only interrupts the walk.
     */
    void escape() {
        cancelInput();
        search.abortSearch();
    }
}
