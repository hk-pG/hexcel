package jp.hexcel.ui.grid;

import jp.hexcel.core.layout.SavedLayout;
import jp.hexcel.core.layout.LayoutField;
import java.util.List;

import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import javax.swing.table.JTableHeader;

/** Per-tab display names keyed by zero-based column. Shrinking the width keeps out-of-range names. */
final class GridColumnNames {
    private final HexGrid grid;
    private GridNamedRanges ranges = new GridNamedRanges(List.of());
    private final TreeMap<Integer, String> names = new TreeMap<>();

    GridColumnNames(HexGrid grid) {
        this.grid = grid;
    }

    /** Full header text: one-based column number, plus name when set. */
    static String headerText(int column, String name) {
        int number = column + 1;
        return name.isEmpty() ? Integer.toString(number) : number + " " + name;
    }

    String get(int column) {
        return names.getOrDefault(column, "");
    }

    void set(int column, String name) {
        if (name == null || name.isBlank())
            names.remove(column);
        else
            names.put(column, name);
    }

    boolean hasVisibleNames(int width) {
        return ranges.visible(width) || (!names.isEmpty() && names.firstKey() < width);
    }

    GridNamedRanges ranges() { return ranges; }

    void setNamedRanges(List<LayoutField> fields) {
        GridEventWiring.requireEdt();
        int width = grid.getColumnCount();
        boolean hadNames = hasVisibleNames(width);
        ranges = new GridNamedRanges(fields);
        if (hadNames != hasVisibleNames(width))
            grid.geometry().refreshMetrics();
        else
            grid.getTableHeader().repaint();
    }

    String selectedNames() {
        var selection = grid.getLayoutFieldColumns();
        if (selection == null) return "";
        return ranges.selection(selection.start(), selection.start() + selection.length() - 1, names);
    }

    SortedMap<Integer, String> snapshot(int width) {
        SortedMap<Integer, String> out = new TreeMap<>();
        for (var entry : names.entrySet()) {
            if (entry.getKey() >= 0 && entry.getKey() < width) out.put(entry.getKey(), entry.getValue());
        }
        return out;
    }

    static SortedMap<Integer, String> replacement(Map<Integer, String> names) {
        SortedMap<Integer, String> next = new TreeMap<>();
        if (names != null) {
            for (var entry : names.entrySet()) {
                Integer column = entry.getKey();
                String name = entry.getValue();
                if (column != null && column >= 0 && name != null && !name.isBlank()) {
                    next.put(column, name);
                }
            }
        }
        return next;
    }

    void replace(SortedMap<Integer, String> next) {
        names.clear();
        names.putAll(next);
    }

    /** Updates a name and repaints the heading. A change in name visibility can resize the heading. */
    void updateHeader(int column, String name) {
        GridEventWiring.requireEdt();
        if (column < 0) return;
        boolean hadNames = hasVisibleNames(grid.geometry().getLayout().width());
        set(column, name);
        if (column < grid.getColumnCount()) {
            grid.getColumnModel().getColumn(column).setHeaderValue(headerText(column, get(column)));
        }
        if (hasVisibleNames(grid.geometry().getLayout().width()) != hadNames)
            grid.geometry().refreshMetrics();
        else
            grid.getTableHeader().repaint();
    }

    /** Column names for saving: only names inside the current width, keyed by zero-based column. */
    SortedMap<Integer, String> snapshot() {
        int width = grid.geometry().getLayout() == null ? Integer.MAX_VALUE : grid.geometry().getLayout().width();
        return snapshot(width);
    }

    /** Applies a saved layout: switches record length and column names together via {@link GridGeometry#rewrap}. */
    void applyLayout(int width, Map<Integer, String> names) {
        if (width < 1 || width > SavedLayout.MAX_WIDTH) {
            throw new IllegalArgumentException("レコード長は1〜" + SavedLayout.MAX_WIDTH + "です: " + width);
        }
        // Build the replacement before changing the current names or width.
        var next = GridColumnNames.replacement(names);
        replace(next);
        grid.geometry().rewrap(width);
        JTableHeader header = grid.getTableHeader();
        if (header != null) header.repaint();
    }
}
