package jp.hexcel.core.layout;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import jp.hexcel.core.WrapLayout;

/**
 * One saved per-file layout: a record length, per-column names, and export fields.
 * <p>
 * {@code key} is the file name only (no directory), matched case-sensitively with exact equality;
 * it is the saved file name at save time, not the file's current name when the layout is applied.
 * {@code width} is the record length in bytes, validated against {@link #MIN_WIDTH}..{@link #MAX_WIDTH}.
 * {@code names} maps a zero-based column position inside the record to a non-empty name; several
 * columns may share a name, and only names inside {@code 0..width-1} are kept. A saved layout holds
 * no file content, absolute path, charset, or search condition.
 */
public record SavedLayout(String key, int width, SortedMap<Integer, String> names, List<LayoutField> fields) {

    /** Smallest record length, matching {@link WrapLayout}. */
    public static final int MIN_WIDTH = 1;

    /** Largest record length the editor accepts for {@code W}. */
    public static final int MAX_WIDTH = 16384;

    public SavedLayout {
        Objects.requireNonNull(key, "key");
        if (key.isEmpty()) throw new IllegalArgumentException("キー（ファイル名）がありません");
        if (key.indexOf('/') >= 0 || key.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("キーはファイル名のみで、ディレクトリを含められません: " + key);
        }
        if (key.equals(".") || key.equals("..")) throw new IllegalArgumentException("不正なキーです: " + key);
        if (width < MIN_WIDTH || width > MAX_WIDTH) {
            throw new IllegalArgumentException("レコード長は" + MIN_WIDTH + "〜" + MAX_WIDTH + "です: " + width);
        }
        Objects.requireNonNull(names, "names");
        SortedMap<Integer, String> copy = new TreeMap<>();
        for (var entry : names.entrySet()) {
            Integer column = Objects.requireNonNull(entry.getKey(), "column");
            String name = entry.getValue();
            if (column < 0 || column >= width) {
                throw new IllegalArgumentException("列位置が保存幅の範囲外です: " + column);
            }
            if (name == null || name.isBlank()) throw new IllegalArgumentException("列名が空です: 列 " + column);
            copy.put(column, name);
        }
        names = Collections.unmodifiableSortedMap(copy);
        fields = LayoutField.validate(width, fields);
    }

    public SavedLayout(String key, int width, SortedMap<Integer, String> names) {
        this(key, width, names, List.of());
    }

    /** Convenience for a layout with no column names. */
    public static SavedLayout ofWidth(String key, int width) {
        return new SavedLayout(key, width, new TreeMap<>());
    }

    /** Name for zero-based {@code column}, or "" when none. */
    public String name(int column) {
        return names.getOrDefault(column, "");
    }
}
