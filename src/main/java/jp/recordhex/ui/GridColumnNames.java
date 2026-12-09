package jp.recordhex.ui;

import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** Per-tab display names keyed by zero-based column. Shrinking the width keeps out-of-range names. */
final class GridColumnNames {
    private final TreeMap<Integer, String> names = new TreeMap<>();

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
        return !names.isEmpty() && names.firstKey() < width;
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
}
