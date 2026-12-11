package jp.hexcel.core.layout;

import static jp.hexcel.core.layout.LayoutProperties.LAYOUT_PREFIX;
import static jp.hexcel.core.layout.LayoutProperties.NAME_SUFFIX;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Restores one saved layout and reports invalid entries to the file reader. */
final class LayoutEntryProperties {

    private LayoutEntryProperties() {}

    static SavedLayout read(Properties props, int n, int version, Consumer<String> warn) {
        String prefix = LAYOUT_PREFIX + n;
        String key = props.getProperty(prefix + ".key");
        if (key == null || key.isEmpty()) {
            warn.accept(prefix + ".key がありません");
            return null;
        }
        Integer width = readWidth(props, prefix, warn);
        if (width == null) return null;
        SortedMap<Integer, String> names = readNames(props, prefix, width, warn);
        try {
            List<LayoutField> fields = version == 1 ? List.of() : LayoutFieldProperties.read(props, prefix, width);
            return new SavedLayout(key, width, names, fields);
        } catch (IllegalArgumentException e) {
            warn.accept(prefix + " が不正です: " + e.getMessage());
            return null;
        }
    }

    /** Reads layout.N.width; null (with a problem) when missing, malformed, or out of range. */
    private static Integer readWidth(Properties props, String prefix, Consumer<String> warn) {
        String widthText = props.getProperty(prefix + ".width");
        int width;
        try {
            width = Integer.parseInt(widthText == null ? "" : widthText.strip());
        } catch (NumberFormatException e) {
            warn.accept(prefix + ".width が不正です: " + widthText);
            return null;
        }
        if (width < SavedLayout.MIN_WIDTH || width > SavedLayout.MAX_WIDTH) {
            warn.accept(prefix + ".width が範囲外です: " + width
                    + "（" + SavedLayout.MIN_WIDTH + "〜" + SavedLayout.MAX_WIDTH + "）");
            return null;
        }
        return width;
    }

    /** Reads layout.N.name.<column> entries; invalid column or empty name entries are reported + dropped. */
    private static SortedMap<Integer, String> readNames(Properties props, String prefix, int width,
            Consumer<String> warn) {
        SortedMap<Integer, String> names = new TreeMap<>();
        String namePrefix = prefix + NAME_SUFFIX;
        // sorted + duplicate-checked: keys like name.4 and name.04 normalize to the same column
        List<String> keys = new ArrayList<>(props.stringPropertyNames());
        keys.sort(Comparator.naturalOrder());
        for (String property : keys) {
            if (!property.startsWith(namePrefix)) continue;
            addName(props, property, namePrefix, width, names, warn);
        }
        return names;
    }

    private static void addName(Properties props, String property, String namePrefix, int width,
            SortedMap<Integer, String> names, Consumer<String> warn) {
        String suffix = property.substring(namePrefix.length());
        int column;
        try {
            column = Integer.parseInt(suffix);
        } catch (NumberFormatException e) {
            warn.accept(property + " の列位置が不正です");
            return;
        }
        String text = props.getProperty(property);
        if (column < 0 || column >= width) {
            warn.accept(property + " の列位置が保存幅の範囲外です: " + column);
            return;
        }
        if (text == null || text.isBlank()) {
            warn.accept(property + " の列名が空です");
            return;
        }
        if (names.containsKey(column)) {
            warn.accept(property + " の列位置が重複しています: " + column);
            return; // first (sorted) wins; duplicate normalized key dropped
        }
        names.put(column, text);
    }
}
