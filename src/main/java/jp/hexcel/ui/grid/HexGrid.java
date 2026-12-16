package jp.hexcel.ui.grid;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.edit.TextPasteException;
import jp.hexcel.core.edit.TextPasteInput;
import jp.hexcel.core.edit.TextPastePlan;

import java.awt.Rectangle;
import java.awt.event.FocusEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.im.InputMethodRequests;
import java.nio.charset.Charset;
import java.util.Objects;
import javax.swing.*;

public final class HexGrid extends JTable {
    private final GridRowHeader rowHeader = new GridRowHeader(this);
    private boolean previewVisible = true;
    private Charset charset = Charset.forName("MS932");
    private final GridPreview preview;
    private final GridInput input;
    private final GridEdits edits;
    private final GridTextPaste textPaste;
    private PasteMode pasteMode = PasteMode.HEX;
    private final GridScrolling scrolling = new GridScrolling(new GridScrollingHost(this));
    private final GridViewState viewState = new GridViewState(new GridViewStateHost(this), scrolling);
    private final GridNavigation navigation;
    private final GridGeometry geometry;
    private final GridSearch search;
    private final GridColumnNames columnNames = new GridColumnNames(this);
    private final GridColumnHeader defaultColumnHeader;
    private final GridControls controls;

    private GridPalette palette = GridPalette.LIGHT;

    GridPalette palette() { return palette; }

    public GridControls controls() { return controls; }

    public void applyPalette(GridPalette colors) {
        palette = Objects.requireNonNull(colors);
        GridAppearance.apply(this, defaultColumnHeader, rowHeader, colors);
    }

    HexGrid(EditSession session, int width, Runnable onChange) {
        this(session, width, Charset.forName("MS932"), onChange);
    }

    public HexGrid(EditSession session, int width, Charset charset, Runnable onChange) {
        // JTable installed the header returned by createDefaultTableHeader during construction.
        defaultColumnHeader = (GridColumnHeader) getTableHeader();
        navigation = new GridNavigation(this, session, viewState);
        preview = new GridPreview(session);
        search = new GridSearch(session, () -> GridGeometry.getRecordWidth(geometry()), navigation::reveal,
                this::repaint);
        geometry = new GridGeometry(this, session, viewState, preview, search, super::setRowHeight);
        this.charset = Objects.requireNonNull(charset);
        input = new GridInput(session, new GridInputHost(this, preview, onChange));
        edits = new GridEdits(session, new GridEditsHost(this, preview, search), onChange);
        textPaste = new GridTextPaste(this, new TextSession(session), () -> {
            preview.invalidate();
            search.resetMatches();
            repaint();
            onChange.run();
        });
        controls = new GridControls(edits, textPaste, this::pasteMode, geometry, input, navigation, search, viewState,
                columnNames,
                defaultColumnHeader, rowHeader);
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
        geometry.rewrap(width);
        GridEventWiring.registerTableListeners(this,
                () -> geometry.refreshMetrics(getFont(), geometry.getMetrics().headingFont()),
                () -> geometry.refreshMetrics(geometry.getMetrics().dataFont(), getTableHeader().getFont()),
                () -> GridEventWiring.selectionChanged(viewState, input::cancelIfMoved), input::focusChanged);
        GridEventWiring.bindKeys(this, input::input, this::escape, this::findNext, this::findPrevious,
                navigation::moveRow, scrolling, edits, controls::paste);
        GridEventWiring.registerScrollListeners(this, scrolling, viewState::trackViewport, viewState::queueRestore);
    }

    public boolean previewVisible() { return previewVisible; }

    public PasteMode pasteMode() { return pasteMode; }

    public void setPasteMode(PasteMode mode) {
        GridEventWiring.requireEdt();
        Objects.requireNonNull(mode);
        pasteMode = previewVisible ? mode : PasteMode.HEX;
    }

    void setTextPasteDialog(TextPasteDialog dialog) { textPaste.setDialog(dialog); }

    private record TextSession(EditSession session) implements GridTextPaste.Session {
        @Override
        public String clipboard() { return session.readTextPasteClipboard(); }

        @Override
        public long revision() { return session.revision(); }

        @Override
        public long size() { return session.size(); }

        @Override
        public TextPastePlan prepare(TextPasteInput input, TextPastePlan.Target target, TextPasteDialog.Choice choice,
                Charset charset) throws TextPasteException {
            return session.prepareTextPaste(input, target, choice.mapping(), choice.tail(), charset);
        }

        @Override
        public boolean apply(TextPastePlan plan, long revision, long size) {
            return session.applyTextPaste(plan, revision, size);
        }
    }

    public void setPreviewVisible(boolean visible) {
        GridEventWiring.requireEdt();
        if (previewVisible == visible) return;
        input.resetBand();
        previewVisible = visible;
        if (!visible) pasteMode = PasteMode.HEX;
        enableInputMethods(visible);
        geometry.refreshMetrics();
    }

    @Override
    protected void processMouseEvent(MouseEvent e) {
        boolean press = e.getID() == MouseEvent.MOUSE_PRESSED && SwingUtilities.isLeftMouseButton(e);
        if (press) GridEventWiring.applyMousePress(this, input, e);
        super.processMouseEvent(e);
        if (press) repaint();
    }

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
        if (geometry == null || geometry.getWindow() == null || viewState.isGeometryChanging()) {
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

    /** Zero-based selected columns within one record; no row index is needed for layout fields. */
    public record ColumnRange(int start, int length) {
    }

    public ColumnRange getLayoutFieldColumns() {
        if (!navigation.hasLogicalSelection()) return null;
        var columns = navigation.selection().columns();
        if (columns.first() < 0) return null;
        return new ColumnRange(Math.toIntExact(columns.first()), Math.toIntExact(columns.last() - columns.first() + 1));
    }

    public Charset charset() { return charset; }

    public void setCharset(Charset charset) {
        this.charset = Objects.requireNonNull(charset);
        input.getCharacterInput().clearComposition();
        preview.invalidate();
        if (!search.isHex()) setSearch(search.getQuery(), false);
        repaint();
    }

    /** Character row for one cell. Blank when the byte continues a character or the cell is padding. */
    String previewAt(int row, int col) {
        long index = navigation.indexAt(row, col);
        if (index < 0) return "";
        return preview.at(geometry.getWindow().logical(row), col, geometry.getLayout(), charset);
    }

    @Override
    public InputMethodRequests getInputMethodRequests() { return input == null ? null : input.getCharacterInput(); }

    @Override
    protected void processInputMethodEvent(InputMethodEvent event) {
        GridEventWiring.applyInputMethodEvent(input, previewVisible, event);
        super.processInputMethodEvent(event);
    }

    GridGeometry geometry() { return geometry; }

    GridInput input() { return input; }

    GridNavigation navigation() { return navigation; }

    GridViewState viewState() { return viewState; }

    GridColumnNames columnNames() { return columnNames; }

    GridColumnHeader columnHeader() { return defaultColumnHeader; }

    @Override
    protected GridColumnHeader createDefaultTableHeader() {
        return new GridColumnHeader(columnModel, new GridColumnHeaderAccess(this));
    }

    GridRowHeader rowHeader() { return rowHeader; }

    /**
     * At the top of the pixel view there is no previous row, so Swing reports a zero unit increment
     * and never asks to scroll. One row remains available when the logical window starts later in the file.
     */
    @Override
    public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
        int increment = super.getScrollableUnitIncrement(visibleRect, orientation, direction);
        return GridNavigation.unitIncrement(this, increment, visibleRect, orientation, direction);
    }

    /** Synthesizes a focus change. Headless tests cannot deliver a real {@code FocusEvent}. */
    void simulateFocus(boolean gained) {
        processFocusEvent(new FocusEvent(this, gained ? FocusEvent.FOCUS_GAINED : FocusEvent.FOCUS_LOST));
    }

    public void setSearch(String text, boolean hex) {
        search.updateQuery(text, hex, charset);
    }

    public void findNext() { search.find(true, input::cancelInput, navigation::getSelectedIndex); }

    public void findPrevious() { search.find(false, input::cancelInput, navigation::getSelectedIndex); }

    GridSearch search() { return search; }

    /**
     * Drops an uncommitted nibble and any search still walking this grid.
     * A confirmed hit, its highlight, and the query stay, so Esc only interrupts the walk.
     */
    public void escape() {
        input.cancelInput();
        search.abortSearch();
    }
}
