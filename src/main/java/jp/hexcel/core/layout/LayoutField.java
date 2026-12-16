package jp.hexcel.core.layout;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** One named byte range within a record. Its label is not a unique identifier. */
public record LayoutField(String name, int start, int length, Type type, int digits, int scale) {
    public static final String RECORD_HEADER = "レコード番号";
    static final List<String> EXPORT_HEADERS = List.of(RECORD_HEADER, "行種別");

    public enum Type {
        TEXT, PACKED, HEX
    }

    public LayoutField {
        Objects.requireNonNull(name);
        Objects.requireNonNull(type);
        if (name.isBlank()) throw new IllegalArgumentException("項目名を入力してください");
        if (start < 0 || length < 1) throw new IllegalArgumentException("項目の開始位置または長さが不正です: " + name);
        if (type == Type.PACKED) {
            if (digits < 1 || scale < 0 || scale > digits || digits / 2 + 1 != length) {
                throw new IllegalArgumentException("パック十進数のバイト長・桁数・小数桁数が不正です: " + name);
            }
        } else if (digits != 0 || scale != 0) {
            throw new IllegalArgumentException("桁数と小数桁数はパック十進数の項目にのみ指定できます: " + name);
        }
    }

    private long end() {
        return (long) start + length;
    }

    /** Validates the layout, preserving gaps and allowing the same label on distinct ranges. */
    public static List<LayoutField> validateRanges(int width, List<LayoutField> fields) {
        if (width < SavedLayout.MIN_WIDTH || width > SavedLayout.MAX_WIDTH) {
            throw new IllegalArgumentException(
                    "レコード長は" + SavedLayout.MIN_WIDTH + "〜" + SavedLayout.MAX_WIDTH + "です: " + width);
        }
        List<LayoutField> sorted = fields.stream().sorted(Comparator.comparingInt(LayoutField::start)).toList();
        long end = 0;
        for (LayoutField field : sorted) {
            if (field.end() > width) {
                throw new IllegalArgumentException("項目「" + field.name() + "」がレコード長（" + width
                        + "バイト）に収まりません。レコード長を増やすか、項目の位置・長さを変更してください。");
            }
            if (field.start() < end) throw new IllegalArgumentException("項目が重なっています: " + field.name());
            end = field.end();
        }
        return sorted;
    }

    /** An export projection also needs unambiguous TSV headings, including the two fixed columns. */
    public static List<LayoutField> validate(int width, List<LayoutField> fields) {
        List<LayoutField> sorted = validateRanges(width, fields);
        validateHeaders(sorted, EXPORT_HEADERS);
        return sorted;
    }

    static void validateHeaders(List<LayoutField> fields, List<String> reserved) {
        Set<String> names = new HashSet<>(reserved);
        for (LayoutField field : fields) {
            if (!names.add(field.name())) throw new IllegalArgumentException("出力見出しが重複しています: " + field.name());
        }
    }
}
