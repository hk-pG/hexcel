package jp.hexcel.ui.grid;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.edit.PasteResult;
import jp.hexcel.ui.grid.GridViewState.Axis;
import jp.hexcel.ui.grid.GridViewState.Selection;

import java.util.function.Consumer;

/** Runs each grid edit against its tab's session and coordinates the resulting view updates. */
final class GridEdits {
    interface Host {
        Selection selection();

        int recordWidth();

        void cancelInput();

        void invalidatePreview();

        void resetSearchMatches();

        void adoptSize();

        void clearLogicalSelection();

        void reveal(long index);

        void repaint();
    }

    private final EditSession session;
    private final Host host;
    private final Runnable onChange;
    private Consumer<PasteResult> notice = result -> {
    };

    GridEdits(EditSession session, Host host, Runnable onChange) {
        this.session = session;
        this.host = host;
        this.onChange = onChange;
    }

    void setNotice(Consumer<PasteResult> notice) {
        this.notice = notice;
    }

    void history(boolean forward) {
        host.cancelInput();
        host.invalidatePreview();
        long index = forward ? session.redo() : session.undo();
        host.adoptSize();
        if (session.size() == 0) {
            host.clearLogicalSelection();
        } else {
            host.reveal(index);
        }
        host.repaint();
        onChange.run();
    }

    void copy() {
        Selection selected = host.selection();
        Axis rows = selected.rows();
        Axis columns = selected.columns();
        if (rows.first() < 0 || columns.first() < 0) return;
        session.copyRegion(rows.first(), (int) columns.first(), (int) (rows.last() - rows.first() + 1),
                (int) (columns.last() - columns.first() + 1), host.recordWidth());
    }

    /** Pastes at the logical selection; both axes are contiguous intervals in HexGrid. */
    void paste() {
        Selection selected = host.selection();
        long originRow = selected.rows().first();
        int originColumn = (int) selected.columns().first();
        if (originRow < 0 || originColumn < 0) return;
        host.cancelInput();
        int rows = Math.toIntExact(selected.rows().last() - originRow + 1);
        int columns = Math.toIntExact(selected.columns().last() - originColumn + 1);
        PasteResult result = session.paste(originRow, originColumn, host.recordWidth(), rows, columns);
        host.invalidatePreview();
        host.repaint();
        onChange.run();
        if (result.message() != null) notice.accept(result);
    }

    /**
     * Inserts one record of the current width below the cursor row.
     * The cursor row is the row of the cell hex input would edit, which is the top of a
     * rectangular selection. An empty file gains its first row. An uncommitted nibble or IME
     * composition is discarded first. A non-empty file with no selected cell is left unchanged.
     */
    void insertRecord() {
        host.cancelInput();
        long afterRow = -1;
        if (session.size() > 0) {
            afterRow = host.selection().rows().first();
            if (afterRow < 0) return;
        }
        long caret = session.insertRecord(afterRow, host.recordWidth());
        host.resetSearchMatches();
        host.adoptSize();
        host.reveal(caret);
        onChange.run();
    }

    /**
     * Deletes whole rows covered by the current selection at the current width, as one undo step.
     * 1 cell -> its row; rectangular -> all rows from top to bottom edge, regardless of columns.
     * An uncommitted nibble or IME composition is cancelled first. Rectangle selection is cleared.
     * Afterwards the caret moves to column 0 of the original first removed row if a following
     * record remains, else column 0 of the last remaining row; an empty file clears selection.
     */
    void deleteRecord() {
        host.cancelInput();
        if (session.size() == 0) return;
        Axis rows = host.selection().rows();
        if (rows.first() < 0) return;
        long target = session.deleteRecords(rows.first(), rows.last(), host.recordWidth());
        host.resetSearchMatches();
        host.adoptSize();
        if (target < 0) {
            host.clearLogicalSelection();
        } else {
            host.reveal(target);
        }
        host.invalidatePreview();
        host.repaint();
        onChange.run();
    }
}
