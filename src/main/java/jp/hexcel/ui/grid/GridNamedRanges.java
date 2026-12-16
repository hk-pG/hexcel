package jp.hexcel.ui.grid;

import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.StringJoiner;
import java.util.TreeMap;
import jp.hexcel.core.layout.LayoutField;

/** Read-only projection of this tab's layout fields, not a second set of editable names. */
final class GridNamedRanges {
    private final NavigableMap<Integer, LayoutField> fields = new TreeMap<>();

    GridNamedRanges(List<LayoutField> ranges) {
        for (LayoutField field : ranges)
            fields.put(field.start(), field);
    }

    List<LayoutField> fields() { return List.copyOf(fields.values()); }

    boolean visible(int width) {
        return !fields.isEmpty() && fields.firstKey() < width;
    }

    LayoutField at(int column) {
        var entry = fields.floorEntry(column);
        if (entry == null) return null;
        LayoutField field = entry.getValue();
        return column < field.start() + field.length() ? field : null;
    }

    Iterable<LayoutField> intersecting(int first, int last) {
        LayoutField crossing = at(first);
        int from = crossing == null ? first : crossing.start();
        return fields.subMap(from, true, last, true).values();
    }

    static String description(LayoutField field) {
        int start = field.start() + 1;
        String columns = field.length() == 1 ? Integer.toString(start) : start + "–" + (field.start() + field.length());
        return columns + "列（" + field.length() + "バイト）  " + field.name();
    }

    /** Report a field once even when the rectangle covers only some of its columns, or many rows. */
    String selection(int first, int last, NavigableMap<Integer, String> hints) {
        if (first < 0 || last < first) return "";
        var lines = new StringJoiner("\n");
        int column = first;
        for (LayoutField field : intersecting(first, last)) {
            appendHints(lines, hints, column, field.start());
            lines.add(description(field));
            column = field.start() + field.length();
        }
        appendHints(lines, hints, column, last + 1);
        return lines.toString();
    }

    private static void appendHints(StringJoiner lines, NavigableMap<Integer, String> hints, int start, int end) {
        if (start >= end || hints.isEmpty()) return;
        for (Map.Entry<Integer, String> hint : hints.subMap(start, true, end, false).entrySet())
            lines.add((hint.getKey() + 1) + "列（旧列名）  " + hint.getValue());
    }
}
