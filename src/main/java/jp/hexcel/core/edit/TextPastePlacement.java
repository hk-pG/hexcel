package jp.hexcel.core.edit;

import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import jp.hexcel.core.edit.TextPastePlan.Slot;
import jp.hexcel.core.edit.TextPastePlan.Tail;
import jp.hexcel.core.edit.TextPastePlan.Target;

/** Validates the selection and projects a source cell onto an existing byte span. */
final class TextPastePlacement {
    private final Target target;
    private final List<Slot> fields;
    private final Tail tail;

    record Run(int column, byte[] bytes, int sourceColumn, int scopeStart, int scopeLength) {
    }

    TextPastePlacement(TextPasteInput input, Target target, List<Slot> fields, Tail tail)
            throws TextPasteException {
        this.target = target;
        this.fields = fields;
        this.tail = tail;
        validateRows(input);
        if (mapped())
            validateFields(input.columnCount());
        else
            validateByteAnchor(input.columnCount());
    }

    boolean mapped() { return !fields.isEmpty(); }

    private void validateRows(TextPasteInput input) throws TextPasteException {
        boolean anchor = target.rows() == 1 && target.columns() == 1;
        if (!anchor && target.rows() != input.rowCount())
            throw new TextPasteException("貼り付け元と選択の行数が違います。起点1セル、または同じ行数を選んでください。");
    }

    private void validateByteAnchor(int sourceColumns) throws TextPasteException {
        if (sourceColumns != 1 || target.columns() != 1 || tail != Tail.KEEP)
            throw new TextPasteException("複数列を貼るには、対応する TEXT 項目を指定してください。");
    }

    private void validateFields(int sourceColumns) throws TextPasteException {
        if (fields.size() != sourceColumns)
            throw new TextPasteException("すべてのコピー元の列に貼り付け先の TEXT 項目を割り当ててください。");
        checkDistinctRanges();
        var available = new HashSet<>(target.fields());
        for (int column = 0; column < sourceColumns; column++) {
            Slot field = fields.get(column);
            if (!field.text() || !available.contains(field))
                throw TextPasteException.at(0, column, "現在のレイアウトの TEXT 項目を指定してください。");
            if (!fieldInsideSelection(field))
                throw TextPasteException.at(0, column, "項目全体が含まれるように貼り付け先を選んでください。");
        }
    }

    private void checkDistinctRanges() throws TextPasteException {
        long previousEnd = 0;
        for (Slot field : fields.stream().sorted(Comparator.comparingInt(Slot::start)).toList()) {
            if (field.start() < previousEnd || field.end() > target.width())
                throw new TextPasteException("貼り付け先が重複しているか、現在のレコード長に収まりません。");
            previousEnd = field.end();
        }
    }

    private boolean fieldInsideSelection(Slot field) {
        return target.columns() == 1
                || field.start() >= target.firstColumn() && field.end() - 1 <= target.lastColumn();
    }

    Run place(byte[] bytes, int row, int column, int recordBytes, int writeBudget) throws TextPasteException {
        if (mapped()) return placeField(bytes, row, column, recordBytes, writeBudget);
        return placeAtAnchor(bytes, row, column, recordBytes, writeBudget);
    }

    private Run placeField(byte[] bytes, int row, int column, int recordBytes, int budget) throws TextPasteException {
        Slot field = fields.get(column);
        requireCapacity(bytes.length, field.length(), row, column);
        // Even when the tail is kept, a mapped item must fit as a whole in the record.
        requireCapacity(field.length(), recordBytes - field.start(), row, column);
        int length = tail == Tail.SPACE ? field.length() : bytes.length;
        requireBudget(length, budget);
        if (length > bytes.length) bytes = padded(bytes, length);
        return new Run(field.start(), bytes, column, field.start(), field.length());
    }

    private Run placeAtAnchor(byte[] bytes, int row, int column, int recordBytes, int budget)
            throws TextPasteException {
        int start = target.firstColumn();
        requireCapacity(bytes.length, target.width() - start, row, column);
        checkRawFields(start, start + bytes.length, row, column);
        requireCapacity(bytes.length, recordBytes - start, row, column);
        requireBudget(bytes.length, budget);
        return new Run(start, bytes, column, 0, recordBytes);
    }

    private void checkRawFields(int start, int end, int row, int column) throws TextPasteException {
        for (Slot field : target.fields()) {
            if (overlaps(field, start, end) && !insideTextField(field, start, end))
                throw TextPasteException.at(row, column, "文字が項目の境界または TEXT 以外の項目にかかります。");
        }
    }

    private static boolean overlaps(Slot slot, int start, int end) {
        return slot.start() < end && slot.end() > start;
    }

    private boolean insideTextField(Slot slot, int start, int end) {
        return slot.text() && slot.start() <= start && slot.end() >= end && slot.end() <= target.width();
    }

    private static byte[] padded(byte[] bytes, int length) {
        byte[] padded = Arrays.copyOf(bytes, length);
        Arrays.fill(padded, bytes.length, length, (byte) 0x20);
        return padded;
    }

    static void requireBudget(int needed, int available) throws TextPasteException {
        if (needed > available)
            throw new TextPasteException("書き換える範囲が大きすぎます。分けて貼り付けてください。");
    }

    private static void requireCapacity(int needed, int available, int row, int column) throws TextPasteException {
        if (needed > available)
            throw TextPasteException.at(row, column,
                    "貼り付け先に収まりません（必要 " + needed + " バイト、空き " + Math.max(0, available) + " バイト）。");
    }
}
