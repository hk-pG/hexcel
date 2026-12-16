package jp.hexcel.core.edit;

import java.util.List;
import jp.hexcel.core.WrapLayout;
import jp.hexcel.core.edit.PasteResult.Kind;

/** Plans a rectangular paste without reading or changing the editing session. */
record TsvTiling(Shape source, Shape output) {
    // A tiny source can otherwise allocate many megabytes of plan and history on the EDT.
    static final int MAX_WRITES = 250_000;

    record Shape(int rows, int columns) {
        String label() { return rows + "行×" + columns + "列"; }
    }

    record Cell(int row, int column, byte value) {
    }

    record Destination(WrapLayout layout, long fileSize, long row, int column) {
        long index(int rowOffset, int columnOffset) {
            long col = (long) column + columnOffset;
            if (col >= layout.width() || row > Long.MAX_VALUE - rowOffset) return -1;
            return layout.index(row + rowOffset, (int) col, fileSize);
        }
    }

    static TsvTiling match(Shape source, Shape selection, boolean ragged) {
        if (ragged) return null;
        if (selection.rows() % source.rows() == 0 && selection.columns() % source.columns() == 0)
            return new TsvTiling(source, selection);
        if (source.rows() == 1 && source.columns() > 1 && selection.rows() > 1 && selection.columns() == 1)
            return new TsvTiling(source, new Shape(selection.rows(), source.columns()));
        return null;
    }

    int repeatRows() { return output.rows() / source.rows(); }

    int repeatColumns() { return output.columns() / source.columns(); }

    /** For a source cell, all its earlier copies fit if its bottom-right copy fits. */
    boolean lastCopyFits(Cell cell, Destination at) {
        return at.index(output.rows() - source.rows() + cell.row(),
                output.columns() - source.columns() + cell.column()) >= 0;
    }

    TsvPaste.Plan place(List<Cell> template, Destination at, int writes) {
        var indexes = new long[writes];
        var values = new byte[writes];
        int next = 0;
        for (int top = 0; top < output.rows(); top += source.rows()) {
            int first = 0;
            while (first < template.size()) {
                int row = template.get(first).row();
                int stop = first + 1;
                while (stop < template.size() && template.get(stop).row() == row)
                    stop++;
                for (int left = 0; left < output.columns(); left += source.columns()) {
                    for (int i = first; i < stop; i++) {
                        Cell cell = template.get(i);
                        indexes[next] = at.index(top + row, left + cell.column());
                        values[next++] = cell.value();
                    }
                }
                first = stop;
            }
        }
        PasteResult result = PasteResult.selection(Kind.APPLIED, output.label() + "に貼り付けました。");
        return new TsvPaste.Plan(result, indexes, values);
    }

    static PasteResult incompatible(Shape source, Shape selection, boolean ragged) {
        String summary = ragged
                ? "コピー元は" + source.rows() + "行（最大" + source.columns() + "列）で、行ごとの列数が異なります。"
                : "コピー元は" + source.label() + "です。";
        String guide = ragged ? "コピー元の列数を揃えるか、先頭1セルだけを選択してください。"
                : "先頭1セルか、コピー元と同じ大きさまたは縦横がそれぞれ整数倍の範囲を選択してください。";
        return PasteResult.selection(Kind.INCOMPATIBLE_SELECTION,
                summary + " 貼り付け先は" + selection.label() + "です。" + guide);
    }

    PasteResult boundsError() {
        return PasteResult.selection(Kind.OUT_OF_BOUNDS, output.label()
                + "に貼り付けるとレコードの右端またはファイルの末尾を超えます。"
                + "書き込みは行っていません。貼り付け先を選び直してください。");
    }

    static PasteResult tooLarge() {
        return PasteResult.selection(Kind.TOO_LARGE,
                "範囲指定で貼り付ける空欄以外のセル数が上限（" + MAX_WRITES
                        + "セル）を超えています。貼り付け先を小さく選び直してください。");
    }
}
