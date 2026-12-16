package jp.hexcel.core.edit;

import java.util.ArrayList;
import jp.hexcel.core.edit.TsvPaste.Cells;
import jp.hexcel.core.edit.TsvPaste.Plan;
import jp.hexcel.core.edit.TsvTiling.Destination;
import jp.hexcel.core.edit.TsvTiling.Shape;

/** Validates and prepares the multi-cell path; anchor-only placement remains in TsvPaste. */
final class TsvSelectionPaste {
    private TsvSelectionPaste() {}

    static Plan plan(CharSequence text, int end, Destination at, Shape selection) {
        if (end == 0) return Plan.empty();
        Scan scan = scanSelection(text, end);
        if (scan.invalid() != null) return Plan.rejected(scan.invalid());
        var shape = new Shape(scan.rows(), scan.columns());
        var tile = TsvTiling.match(shape, selection, scan.ragged());
        if (tile == null) return Plan.rejected(TsvTiling.incompatible(shape, selection, scan.ragged()));
        if (scan.writes() == 0) return Plan.empty();
        return expand(text, end, at, tile, scan.writes());
    }

    private static Plan expand(CharSequence text, int end, Destination at, TsvTiling tile, int nonblank) {
        long repeats = (long) tile.repeatRows() * tile.repeatColumns();
        if (repeats > TsvTiling.MAX_WRITES / nonblank) return Plan.rejected(TsvTiling.tooLarge());
        int writes = (int) (repeats * nonblank);

        var cells = new Cells(text, end);
        var template = new ArrayList<TsvTiling.Cell>(nonblank);
        while (cells.next()) {
            if (cells.isBlank()) continue;
            var cell = new TsvTiling.Cell(cells.row(), cells.column(), cells.hexByte());
            if (!tile.lastCopyFits(cell, at)) return Plan.rejected(tile.boundsError());
            template.add(cell);
        }
        return tile.place(template, at, writes);
    }

    private record Scan(int rows, int columns, int writes, boolean ragged, PasteResult invalid) {
    }

    /** Finds the source shape while validating in order, without constructing a padded matrix. */
    private static Scan scanSelection(CharSequence text, int end) {
        var cells = new Cells(text, end);
        int firstWidth = 0;
        int widest = 0;
        int currentWidth = 0;
        int writes = 0;
        boolean ragged = false;
        while (cells.next()) {
            if (!cells.isBlank()) {
                if (!cells.isHexByte())
                    return new Scan(0, 0, 0, false,
                            PasteResult.invalid(cells.row() + 1, cells.column() + 1, cells.text()));
                writes++;
            }
            if (cells.column() == 0 && cells.row() > 0) {
                if (firstWidth == 0) firstWidth = currentWidth;
                ragged |= currentWidth != firstWidth;
                widest = Math.max(widest, currentWidth);
            }
            currentWidth = cells.column() + 1;
        }
        ragged |= firstWidth != 0 && currentWidth != firstWidth;
        return new Scan(cells.row() + 1, Math.max(widest, currentWidth), writes, ragged, null);
    }
}
