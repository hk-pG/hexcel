package jp.hexcel.core.layout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jp.hexcel.core.layout.LayoutField.Type;

/** Derives a complete export selection without changing the saved fields or column names. */
public final class LayoutExportDefaults {
    private LayoutExportDefaults() {}

    /** Explicit ranges win. Each remaining byte is text if named, or Hex otherwise. */
    public static List<LayoutField> fields(SavedLayout layout) {
        LayoutField[] columns = new LayoutField[layout.width()];
        Set<String> used = new HashSet<>();
        used.add(LayoutField.RECORD_HEADER);
        for (LayoutField field : layout.fields()) {
            Arrays.fill(columns, field.start(), field.start() + field.length(), field);
            used.add(field.name());
        }

        // Reserve literal labels first: neither a fallback nor a suffix should steal a later label.
        layout.names().forEach((column, name) -> {
            if (columns[column] == null && used.add(name)) {
                columns[column] = new LayoutField(name, column, 1, Type.TEXT, 0, 0);
            }
        });

        List<LayoutField> result = new ArrayList<>();
        Map<String, Integer> nextSuffix = new HashMap<>();
        for (int column = 0; column < columns.length;) {
            LayoutField field = columns[column];
            if (field == null) {
                String label = layout.name(column);
                String base = label.isEmpty() ? "列 " + (column + 1) : label;
                String name = uniqueName(base, used, nextSuffix);
                field = new LayoutField(name, column, 1, label.isEmpty() ? Type.HEX : Type.TEXT, 0, 0);
            }
            result.add(field);
            column += field.length();
        }
        return List.copyOf(result);
    }

    private static String uniqueName(String base, Set<String> used, Map<String, Integer> nextSuffix) {
        if (used.add(base)) return base;
        int suffix = nextSuffix.getOrDefault(base, 2);
        String name;
        do {
            name = base + " (" + suffix++ + ")";
        } while (!used.add(name));
        nextSuffix.put(base, suffix);
        return name;
    }
}
