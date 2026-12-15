package jp.hexcel.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.ui.grid.HexGrid.ColumnRange;

/** Layout menu and header commands address the same ranges, never the document's bytes. */
final class NamedRangeActions {
    private final DocumentTabs tabs;
    private final LayoutDialogs layoutDialogs;
    private final AppDialogs dialogs;
    private final BooleanSupplier exportActive;

    NamedRangeActions(DocumentTabs tabs, LayoutDialogs layoutDialogs, AppDialogs dialogs,
            BooleanSupplier exportActive) {
        this.tabs = tabs;
        this.layoutDialogs = layoutDialogs;
        this.dialogs = dialogs;
        this.exportActive = exportActive;
    }

    void editSelected() { changeSelection(false); }

    void removeSelected() { changeSelection(true); }

    private void changeSelection(boolean remove) {
        OpenDocument doc = tabs.getCurrent();
        if (doc != null) change(doc, doc.grid.getLayoutFieldColumns(), remove);
    }

    void editHeader(OpenDocument doc, int column) {
        if (doc != tabs.getCurrent() || column < 0 || column >= doc.grid.getColumnCount()) return;
        var selected = doc.grid.getLayoutFieldColumns();
        if (selected == null || column < selected.start() || column >= selected.start() + selected.length())
            selected = new ColumnRange(column, 1);
        change(doc, selected, false);
    }

    private void change(OpenDocument doc, ColumnRange columns, boolean remove) {
        if (columns == null || exportActive.getAsBoolean()) return;
        try {
            LayoutField current = match(doc.fields(), columns);
            var draft = new ArrayList<>(doc.fields());
            if (current != null) draft.remove(current);
            if (remove) {
                if (current == null) throw new IllegalArgumentException("選択した範囲に名前は付いていません。");
                if (!layoutDialogs.confirmRemoveRange(current)) return;
            } else {
                var hint = doc.grid.controls().getColumnNamesSnapshot().getOrDefault(columns.start(), "");
                var defaults = new LayoutDialogs.FieldDefaults(columns.start(), columns.length(), hint);
                var replacement = layoutDialogs.editRange(doc.grid.getColumnCount(), current, defaults,
                        List.copyOf(draft));
                if (replacement == null) return;
                draft.add(replacement);
            }
            doc.setFields(draft);
        } catch (IllegalArgumentException invalid) {
            dialogs.error("範囲名の変更", invalid.getMessage());
        }
    }

    /** One cell targets its enclosing item. Wider selections must identify exactly one complete range. */
    private static LayoutField match(List<LayoutField> fields, ColumnRange columns) {
        for (LayoutField field : fields) {
            if (columns.start() >= field.start() + field.length()
                    || field.start() >= columns.start() + columns.length())
                continue;
            if (columns.length() == 1 || (columns.start() == field.start() && columns.length() == field.length()))
                return field;
            throw new IllegalArgumentException("「" + field.name() + "」と範囲が重なっています。"
                    + "編集する項目の1セルまたは範囲全体を選択するか、「項目を編集…」を使ってください。");
        }
        return null;
    }
}
