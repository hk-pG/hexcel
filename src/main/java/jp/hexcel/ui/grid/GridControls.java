package jp.hexcel.ui.grid;

import jp.hexcel.core.edit.PasteResult;
import jp.hexcel.core.layout.LayoutField;
import java.util.List;
import java.util.function.IntConsumer;
import javax.swing.KeyStroke;

import java.util.Map;
import java.util.SortedMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.JComponent;

/** Operations a window can request from one grid. */
public final class GridControls {
    private final GridEdits edits;
    private final GridTextPaste textPaste;
    private final Supplier<PasteMode> pasteMode;
    private final GridGeometry geometry;
    private final GridInput input;
    private final GridNavigation navigation;
    private final GridSearch search;
    private final GridViewState viewState;
    private final GridColumnNames columnNames;
    private final GridColumnHeader columnHeader;
    private final JComponent rowHeader;
    private Runnable rangeChange = () -> {
    };

    GridControls(GridEdits edits, GridTextPaste textPaste, Supplier<PasteMode> pasteMode,
            GridGeometry geometry, GridInput input, GridNavigation navigation,
            GridSearch search, GridViewState viewState, GridColumnNames columnNames, GridColumnHeader columnHeader,
            JComponent rowHeader) {
        this.edits = edits;
        this.textPaste = textPaste;
        this.pasteMode = pasteMode;
        this.geometry = geometry;
        this.input = input;
        this.navigation = navigation;
        this.search = search;
        this.viewState = viewState;
        this.columnNames = columnNames;
        this.columnHeader = columnHeader;
        this.rowHeader = rowHeader;
    }

    public void copy() { edits.copy(); }

    public void paste() {
        if (pasteMode.get() == PasteMode.TEXT)
            textPaste.paste(false);
        else
            edits.paste();
    }

    public void pasteHex() { edits.paste(); }

    public void pasteText() { textPaste.paste(true); }

    public void undo() { edits.history(false); }

    public void redo() { edits.history(true); }

    public void insertRecord() { edits.insertRecord(); }

    public void deleteRecord() { edits.deleteRecord(); }

    public void cancelInput() { input.cancelInput(); }

    public void setNotice(Consumer<PasteResult> notice) { edits.setNotice(notice); }

    public void setRecordWidth(int width) { geometry.rewrap(width); }

    public void setDisplay(GridDisplay display) { geometry.applyDisplay(display); }

    public void setFonts(GridFonts fonts) { geometry.setFonts(fonts); }

    public boolean isLogicalSelectionPresent() { return navigation.hasLogicalSelection(); }

    public String getPositionSummary() { return navigation.positionSummary(); }

    public void queueRestore() { viewState.queueRestore(); }

    public void beginThemeUpdate() { viewState.beginThemeUpdate(); }

    public void finishThemeUpdate() { viewState.finishThemeUpdate(() -> geometry.refreshMetrics(null, null)); }

    public String getSearchQuery() { return search.getQuery(); }

    public boolean isSearchHex() { return search.isHex(); }

    public void setColumnLayout(int width, Map<Integer, String> names) { columnNames.applyLayout(width, names); }

    public SortedMap<Integer, String> getColumnNamesSnapshot() { return columnNames.snapshot(); }

    /** Publish an already validated layout without copying its names into old one-byte hints. */
    public void setNamedRanges(List<LayoutField> fields) {
        columnNames.setNamedRanges(fields);
        rangeChange.run();
    }

    public void setRangeChangeListener(Runnable listener) { rangeChange = listener; }

    public String getSelectedRangeText() { return columnNames.selectedNames(); }

    public void setRangeEditor(IntConsumer edit) {
        columnHeader.setRangeEditor(edit);
        GridEventWiring.bind(columnHeader.getTable(), KeyStroke.getKeyStroke("shift F10"), "edit-named-range", () -> {
            if (!navigation.hasLogicalSelection()) return;
            edit.accept(Math.toIntExact(navigation.selection().columns().first()));
        });
    }

    public void setColumnNamePrompter(BiFunction<Integer, String, String> prompter) {
        columnHeader.setColumnNamePrompter(prompter == null ? null : prompter::apply);
    }

    public JComponent getRowHeaderView() { return rowHeader; }
}
