package jp.hexcel.ui.grid;

import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.util.Objects;
import jp.hexcel.core.edit.TextPasteException;
import jp.hexcel.core.edit.TextPasteInput;
import jp.hexcel.core.edit.TextPastePlan;
import jp.hexcel.core.edit.TextPastePlan.Slot;
import jp.hexcel.core.edit.TextPastePlan.Target;
import jp.hexcel.core.layout.LayoutField;

/** A separate character paste path. The ordinary HEX edit path does not depend on this class. */
final class GridTextPaste {
    /** Injection keeps clipboard, planning and one history command owned by the session. */
    interface Session {
        String clipboard();

        long revision();

        long size();

        TextPastePlan prepare(TextPasteInput input, Target target, TextPasteDialog.Choice choice, Charset charset)
                throws TextPasteException;

        boolean apply(TextPastePlan plan, long revision, long size);
    }

    private record Snapshot(Target target, Charset charset, long revision, long size, boolean showing) {
    }

    private record Request(TextPasteDialog.Choice choice, boolean confirm) {
    }

    private final HexGrid grid;
    private final Session session;
    private final Runnable dataChanged;
    private TextPasteDialog dialog = new TextPasteDialog();

    GridTextPaste(HexGrid grid, Session session, Runnable dataChanged) {
        this.grid = grid;
        this.session = session;
        this.dataChanged = dataChanged;
    }

    void setDialog(TextPasteDialog dialog) { this.dialog = Objects.requireNonNull(dialog); }

    void paste(boolean explicit) {
        if (!grid.previewVisible()) return;
        Target target = target();
        if (target == null) return;
        grid.controls().cancelInput();
        Snapshot snapshot = new Snapshot(target, grid.charset(), session.revision(), session.size(), grid.isShowing());
        try {
            prepareAndApply(snapshot, explicit);
        } catch (TextPasteException e) {
            dialog.error(grid, e.getMessage());
        } catch (UncheckedIOException | IllegalStateException e) {
            dialog.error(grid, "データを読み取れないか、変更を確定できませんでした。");
        }
    }

    private void prepareAndApply(Snapshot snapshot, boolean explicit) throws TextPasteException {
        Request request = chooseRequest(snapshot, explicit);
        if (request == null) return;
        if (!stillCurrent(snapshot)) return;
        var choice = request.choice();
        var plan = session.prepare(choice.input(), snapshot.target(), choice, snapshot.charset());
        if (accepted(plan, request, snapshot)) apply(plan, snapshot);
    }

    private Request chooseRequest(Snapshot snapshot, boolean explicit) throws TextPasteException {
        // Exactly one clipboard read, even if the user opens a dialog and waits before applying.
        String text = session.clipboard();
        if (text == null) {
            dialog.error(grid, "クリップボードに貼り付けられる文字列がありません。");
            return null;
        }
        var simple = explicit ? null : simpleChoice(text, snapshot.target());
        if (simple != null) return new Request(simple, false);
        var chosen = dialog.choose(grid, text, snapshot.target(), snapshot.charset());
        return chosen == null ? null : new Request(chosen, true);
    }

    private boolean accepted(TextPastePlan plan, Request request, Snapshot snapshot) {
        if (plan.changedBytes() == 0) return false;
        return !request.confirm()
                || dialog.confirm(grid, plan, request.choice(), snapshot.target(), snapshot.charset());
    }

    private void apply(TextPastePlan plan, Snapshot snapshot) {
        if (!stillCurrent(snapshot)) return;
        if (session.apply(plan, snapshot.revision(), snapshot.size()))
            dataChanged.run();
        else
            showStale();
    }

    private static TextPasteDialog.Choice simpleChoice(String text, Target target) throws TextPasteException {
        TextPasteInput input = TextPasteInput.parse(text, TextPasteInput.suggestFormat(text));
        if (input.columnCount() == 1 && target.columns() == 1)
            return TextPasteDialog.Choice.fromByte(input);
        return null;
    }

    private Target target() {
        if (!grid.navigation().hasLogicalSelection()) return null;
        var selection = grid.navigation().selection();
        var rows = selection.rows();
        var cols = selection.columns();
        if (rows.first() < 0 || cols.first() < 0) return null;
        return new Target(rows.first(), Math.toIntExact(cols.first()), rows.last() - rows.first() + 1,
                Math.toIntExact(cols.last() - cols.first() + 1), grid.geometry().getLayout().width(),
                grid.columnNames().ranges().fields().stream().map(GridTextPaste::slot).toList());
    }

    static Slot slot(LayoutField field) {
        return new Slot(field.name(), field.start(), field.length(), field.type() == LayoutField.Type.TEXT);
    }

    private boolean stillCurrent(Snapshot snapshot) {
        if (!stale(snapshot)) return true;
        showStale();
        return false;
    }

    private boolean stale(Snapshot snapshot) {
        return !grid.previewVisible() || snapshot.showing() && !grid.isShowing()
                || !snapshot.target().equals(target()) || !snapshot.charset().equals(grid.charset())
                || snapshot.revision() != session.revision() || snapshot.size() != session.size();
    }

    private void showStale() {
        dialog.error(grid, "選択内容、レイアウト、またはデータが変わりました。貼り付けをやり直してください。");
    }
}
