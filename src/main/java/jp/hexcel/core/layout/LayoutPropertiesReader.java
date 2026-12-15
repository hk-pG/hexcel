package jp.hexcel.core.layout;

import static jp.hexcel.core.layout.LayoutProperties.COUNT_KEY;
import static jp.hexcel.core.layout.LayoutProperties.VERSION_KEY;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/** Reads and validates a settings file, recovering usable layouts and column names. */
final class LayoutPropertiesReader {

    /** Sane upper bound on declared layouts; a larger count is clamped, not trusted. */
    static final int MAX_LAYOUTS = 10_000;
    /** Cap on collected problems so a corrupt file cannot produce an unbounded report. */
    static final int MAX_PROBLEMS = 200;

    private LayoutPropertiesReader() {}

    /** Keep the version with the decoded snapshot so only an explicit upgrade needs a backup. */
    record Stored(int version, LayoutLoad load) {
        static Stored error(String problem) {
            return new Stored(0, new LayoutLoad(List.of(), List.of(problem)));
        }
    }

    static Stored read(Path file) {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return new Stored(0, LayoutLoad.empty());

        Properties props = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(in);
        } catch (IOException e) {
            return Stored.error("レイアウト設定を読み込めません: " + file + " (" + e + ")");
        } catch (IllegalArgumentException e) {
            return Stored.error("レイアウト設定の形式が壊れています: " + file + " (" + e + ")");
        } catch (SecurityException e) {
            return Stored.error("レイアウト設定にアクセスできません: " + file + " (" + e + ")");
        }
        return parseProperties(props, file);
    }

    private static Stored parseProperties(Properties props, Path file) {
        int version;
        try {
            version = readVersion(props, file);
        } catch (IllegalArgumentException e) {
            return Stored.error(e.getMessage());
        }
        List<String> problems = new ArrayList<>();
        int count = readCount(props, file, problems);
        if (count < 0) return new Stored(version, new LayoutLoad(List.of(), problems));
        return new Stored(version, readEntries(props, count, version, problems));
    }

    private static int readVersion(Properties props, Path file) {
        String version = props.getProperty(VERSION_KEY);
        if (version == null || version.strip().isEmpty()) {
            throw new IllegalArgumentException("レイアウト設定に形式バージョンがありません: " + file);
        }
        int format;
        try {
            format = Integer.parseInt(version.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("レイアウト設定の形式バージョンが不正です: " + version, e);
        }
        if (format != 1 && format != 2 && format != LayoutStore.FORMAT_VERSION) {
            throw new IllegalArgumentException("未対応のレイアウト形式バージョンです: " + format
                    + "（対応は 1、2、" + LayoutStore.FORMAT_VERSION + "）");
        }
        return format;
    }

    /** Reads layout.count; -1 (with a problem) when missing or invalid. Huge counts are clamped, never trusted. */
    private static int readCount(Properties props, Path file, List<String> problems) {
        String countText = props.getProperty(COUNT_KEY);
        if (countText == null || countText.strip().isEmpty()) {
            addProblem(problems, "レイアウト設定に " + COUNT_KEY + " がありません: " + file);
            return -1;
        }
        int count;
        try {
            count = Integer.parseInt(countText.strip());
        } catch (NumberFormatException e) {
            addProblem(problems, COUNT_KEY + " が不正です: " + countText);
            return -1;
        }
        if (count < 0) {
            addProblem(problems, COUNT_KEY + " が不正です: " + countText);
            return -1;
        }
        if (count > MAX_LAYOUTS) {
            // A corrupt or hostile count must not cause a huge loop, huge problems list, or OOM.
            addProblem(problems, COUNT_KEY + " が大きすぎます（" + count + "）。" + MAX_LAYOUTS + " までに制限します");
            return MAX_LAYOUTS;
        }
        return count;
    }

    private static LayoutLoad readEntries(Properties props, int count, int version, List<String> problems) {
        List<SavedLayout> layouts = new ArrayList<>();
        Set<String> seenKeys = new TreeSet<>();
        Consumer<String> warn = message -> addProblem(problems, message);
        for (int n = 0; n < count; n++) {
            SavedLayout layout = LayoutEntryProperties.read(props, n, version, warn);
            if (layout == null) continue;
            if (!seenKeys.add(layout.key())) {
                addProblem(problems, "同じキーのレイアウトが複数あります: " + layout.key());
                continue;
            }
            layouts.add(layout);
        }
        return new LayoutLoad(layouts, problems);
    }

    /** Bounded problem collector. */
    private static void addProblem(List<String> problems, String message) {
        if (problems.size() < MAX_PROBLEMS)
            problems.add(message);
        else if (problems.size() == MAX_PROBLEMS) problems.add("ほかの問題は省略しました");
    }
}
