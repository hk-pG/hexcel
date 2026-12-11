package jp.hexcel.ui;

import jp.hexcel.core.edit.PasteResult;

import java.util.Map;
import java.util.SortedMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import javax.swing.JComponent;

/** Operations a window can request from one grid. */
final class GridControls {
    private final GridEdits edits;
    private final GridGeometry geometry;
    private final GridInput input;
    private final GridNavigation navigation;
    private final GridSearch search;
    private final GridViewState viewState;
    private final GridColumnNames columnNames;
    private final GridColumnHeader columnHeader;
    private final JComponent rowHeader;

    GridControls(GridEdits edits, GridGeometry geometry, GridInput input, GridNavigation navigation,
            GridSearch search, GridViewState viewState, GridColumnNames columnNames, GridColumnHeader columnHeader,
            JComponent rowHeader) {
        this.edits = edits;
        this.geometry = geometry;
        this.input = input;
        this.navigation = navigation;
        this.search = search;
        this.viewState = viewState;
        this.columnNames = columnNames;
        this.columnHeader = columnHeader;
        this.rowHeader = rowHeader;
    }

    void copy() { edits.copy(); }

    void paste() { edits.paste(); }

    void undo() { edits.history(false); }

    void redo() { edits.history(true); }

    void insertRecord() { edits.insertRecord(); }

    void deleteRecord() { edits.deleteRecord(); }

    void cancelInput() { input.cancelInput(); }

    void setNotice(Consumer<PasteResult> notice) { edits.setNotice(notice); }

    void setRecordWidth(int width) { geometry.rewrap(width); }

    void setDisplay(GridDisplay display) { geometry.applyDisplay(display); }

    void setFonts(GridFonts fonts) { geometry.setFonts(fonts); }

    boolean isLogicalSelectionPresent() { return navigation.hasLogicalSelection(); }

    String getPositionSummary() { return navigation.positionSummary(); }

    void queueRestore() { viewState.queueRestore(); }

    void beginThemeUpdate() { viewState.beginThemeUpdate(); }

    void finishThemeUpdate() { viewState.finishThemeUpdate(() -> geometry.refreshMetrics(null, null)); }

    String getSearchQuery() { return search.getQuery(); }

    boolean isSearchHex() { return search.isHex(); }

    void setColumnLayout(int width, Map<Integer, String> names) { columnNames.applyLayout(width, names); }

    SortedMap<Integer, String> getColumnNamesSnapshot() { return columnNames.snapshot(); }

    void setColumnNamePrompter(BiFunction<Integer, String, String> prompter) {
        columnHeader.setColumnNamePrompter(prompter == null ? null : prompter::apply);
    }

    JComponent getRowHeaderView() { return rowHeader; }
}
