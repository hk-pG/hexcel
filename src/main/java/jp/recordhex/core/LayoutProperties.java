package jp.recordhex.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/** Properties-file (de)serialization for {@link LayoutStore}; no I/O policy here. */
final class LayoutProperties {

    static final String VERSION_KEY = "version";
    static final String COUNT_KEY = "layout.count";
    static final String LAYOUT_PREFIX = "layout.";
    static final String NAME_SUFFIX = ".name.";

    private LayoutProperties() {}

    static LayoutLoad read(Path file) {
        List<String> problems = new ArrayList<>();
        boolean exists;
        try {
            exists = Files.exists(file);
        } catch (SecurityException e) {
            return new LayoutLoad(List.of(), List.of("レイアウト設定にアクセスできません: " + file + " (" + e + ")"));
        }
        if (!exists) return LayoutLoad.empty();

        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            props.load(in);
        } catch (IOException e) {
            return new LayoutLoad(List.of(), List.of("レイアウト設定を読み込めません: " + file + " (" + e + ")"));
        } catch (IllegalArgumentException e) {
            return new LayoutLoad(List.of(), List.of("レイアウト設定の形式が壊れています: " + file + " (" + e + ")"));
        } catch (SecurityException e) {
            return new LayoutLoad(List.of(), List.of("レイアウト設定にアクセスできません: " + file + " (" + e + ")"));
        }
        return parseProperties(props, file, problems);
    }

    private static LayoutLoad parseProperties(Properties props, Path file, List<String> problems) {
        String versionProblem = checkVersion(props, file);
        if (versionProblem != null) return new LayoutLoad(List.of(), List.of(versionProblem));
        int count = readCount(props, file, problems);
        if (count < 0) return new LayoutLoad(List.of(), problems);
        return readEntries(props, count, problems);
    }

    /** Returns a problem string when the format version is missing, malformed, or unsupported. */
    private static String checkVersion(Properties props, Path file) {
        String version = props.getProperty(VERSION_KEY);
        if (version == null || version.strip().isEmpty()) {
            return "レイアウト設定に形式バージョンがありません: " + file;
        }
        int format;
        try {
            format = Integer.parseInt(version.strip());
        } catch (NumberFormatException e) {
            return "レイアウト設定の形式バージョンが不正です: " + version;
        }
        if (format != LayoutStore.FORMAT_VERSION) {
            return "未対応のレイアウト形式バージョンです: " + format + "（対応は " + LayoutStore.FORMAT_VERSION + "）";
        }
        return null;
    }

    /** Reads layout.count; -1 (with a problem) when missing or invalid. */
    private static int readCount(Properties props, Path file, List<String> problems) {
        String countText = props.getProperty(COUNT_KEY);
        if (countText == null || countText.strip().isEmpty()) {
            problems.add("レイアウト設定に " + COUNT_KEY + " がありません: " + file);
            return -1;
        }
        int count;
        try {
            count = Integer.parseInt(countText.strip());
        } catch (NumberFormatException e) {
            problems.add(COUNT_KEY + " が不正です: " + countText);
            return -1;
        }
        if (count < 0) {
            problems.add(COUNT_KEY + " が不正です: " + countText);
            return -1;
        }
        return count;
    }

    private static LayoutLoad readEntries(Properties props, int count, List<String> problems) {
        List<SavedLayout> layouts = new ArrayList<>();
        Set<String> seenKeys = new TreeSet<>();
        for (int n = 0; n < count; n++) {
            SavedLayout layout = parseEntry(props, n, problems);
            if (layout == null) continue;
            if (!seenKeys.add(layout.key())) {
                problems.add("同じキーのレイアウトが複数あります: " + layout.key());
                continue;
            }
            layouts.add(layout);
        }
        return new LayoutLoad(layouts, problems);
    }

    private static SavedLayout parseEntry(Properties props, int n, List<String> problems) {
        String prefix = LAYOUT_PREFIX + n;
        String key = props.getProperty(prefix + ".key");
        if (key == null || key.isEmpty()) {
            problems.add(prefix + ".key がありません");
            return null;
        }
        Integer width = readWidth(props, prefix, problems);
        if (width == null) return null;
        SortedMap<Integer, String> names = readNames(props, prefix, width, problems);
        try {
            return new SavedLayout(key, width, names);
        } catch (IllegalArgumentException e) {
            problems.add(prefix + " が不正です: " + e.getMessage());
            return null;
        }
    }

    /** Reads layout.N.width; null (with a problem) when missing, malformed, or out of range. */
    private static Integer readWidth(Properties props, String prefix, List<String> problems) {
        String widthText = props.getProperty(prefix + ".width");
        int width;
        try {
            width = Integer.parseInt(widthText == null ? "" : widthText.strip());
        } catch (NumberFormatException e) {
            problems.add(prefix + ".width が不正です: " + widthText);
            return null;
        }
        if (width < SavedLayout.MIN_WIDTH || width > SavedLayout.MAX_WIDTH) {
            problems.add(prefix + ".width が範囲外です: " + width
                    + "（" + SavedLayout.MIN_WIDTH + "〜" + SavedLayout.MAX_WIDTH + "）");
            return null;
        }
        return width;
    }

    /** Reads layout.N.name.<column> entries; invalid column or empty name entries are reported + dropped. */
    private static SortedMap<Integer, String> readNames(Properties props, String prefix, int width, List<String> problems) {
        SortedMap<Integer, String> names = new TreeMap<>();
        String namePrefix = prefix + NAME_SUFFIX;
        for (String property : props.stringPropertyNames()) {
            if (!property.startsWith(namePrefix)) continue;
            addName(props, property, namePrefix, width, names, problems);
        }
        return names;
    }

    private static void addName(Properties props, String property, String namePrefix, int width,
                         SortedMap<Integer, String> names, List<String> problems) {
        String suffix = property.substring(namePrefix.length());
        int column;
        try {
            column = Integer.parseInt(suffix);
        } catch (NumberFormatException e) {
            problems.add(property + " の列位置が不正です");
            return;
        }
        String text = props.getProperty(property);
        if (column < 0 || column >= width) {
            problems.add(property + " の列位置が保存幅の範囲外です: " + column);
            return;
        }
        if (text == null || text.isBlank()) {
            problems.add(property + " の列名が空です");
            return;
        }
        names.put(column, text);
    }


    static Properties write(List<SavedLayout> layouts) {
        Properties props = new Properties();
        props.setProperty(VERSION_KEY, Integer.toString(LayoutStore.FORMAT_VERSION));
        props.setProperty(COUNT_KEY, Integer.toString(layouts.size()));
        for (int n = 0; n < layouts.size(); n++) {
            SavedLayout layout = layouts.get(n);
            String prefix = LAYOUT_PREFIX + n;
            props.setProperty(prefix + ".key", layout.key());
            props.setProperty(prefix + ".width", Integer.toString(layout.width()));
            for (var entry : layout.names().entrySet()) {
                props.setProperty(prefix + NAME_SUFFIX + entry.getKey(), entry.getValue());
            }
        }
        return props;
    }

}
