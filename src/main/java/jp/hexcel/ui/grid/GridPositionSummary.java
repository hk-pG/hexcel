package jp.hexcel.ui.grid;

import jp.hexcel.core.WrapLayout;
import jp.hexcel.ui.grid.GridViewState.Selection;

/** Formats the logical cursor, selection, and file size for the status bar. */
final class GridPositionSummary {
    private GridPositionSummary() {}

    static String format(WrapLayout layout, long size, long cursor, Selection selected) {
        String position = cursor < 0 ? "カーソル —"
                : String.format("行 %,d  列 %,d  オフセット 0x%X",
                        layout.row(cursor) + 1, layout.column(cursor) + 1, cursor);
        return position + "   |   " + selectionSummary(layout, size, cursor, selected)
                + String.format("   |   ファイル %,d バイト", size);
    }

    private static String selectionSummary(WrapLayout layout, long size, long cursor, Selection selected) {
        long firstRow = selected.rows().first();
        long lastRow = selected.rows().last();
        long firstColumn = selected.columns().first();
        long lastColumn = selected.columns().last();
        if (firstRow < 0 || firstColumn < 0) return cursor < 0 ? "選択 —" : "選択 1 バイト";
        long count = (lastRow - firstRow + 1) * (lastColumn - firstColumn + 1);
        if (lastRow == layout.rows(size) - 1) {
            int lastByteColumn = layout.column(size - 1);
            count -= Math.max(0, lastColumn - Math.max(lastByteColumn, firstColumn - 1));
        }
        if (firstRow == lastRow && firstColumn == lastColumn) return String.format("選択 %,d バイト", count);
        return String.format("選択 行 %,d–%,d / 列 %,d–%,d（%,d バイト）",
                firstRow + 1, lastRow + 1, firstColumn + 1, lastColumn + 1, count);
    }
}
