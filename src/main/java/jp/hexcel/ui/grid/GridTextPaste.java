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
            String text = session.clipboard();
            if (text == null) {
                dialog.error(grid, "クリップボードに貼り付けられる文字列がありません。");
                return;
            }
            var choice = explicit ? null : simpleChoice(text, target);
            boolean needsDialog = choice == null;
            if (needsDialog) choice = dialog.choose(grid, text, target, snapshot.charset());
            if (choice == null) return;
            if (stale(snapshot)) {
                showStale();
                return;
            }
            var plan = session.prepare(choice.input(), target, choice, snapshot.charset());
            if (plan.changedBytes() == 0) return;
            if (needsDialog && !dialog.confirm(grid, plan, choice, target, snapshot.charset())) return;
            if (stale(snapshot) || !session.apply(plan, snapshot.revision(), snapshot.size()))
                showStale();
            else
                dataChanged.run();
        } catch (TextPasteException e) {
            dialog.error(grid, e.getMessage());
        } catch (UncheckedIOException | IllegalStateException e) {
            dialog.error(grid, "データを読み取れないか、変更を確定できませんでした。");
        }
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

    private boolean stale(Snapshot snapshot) {
        return !grid.previewVisible() || snapshot.showing() && !grid.isShowing()
                || !snapshot.target().equals(target()) || !snapshot.charset().equals(grid.charset())
                || snapshot.revision() != session.revision() || snapshot.size() != session.size();
    }

    private void showStale() {
        dialog.error(grid, "選択内容、レイアウト、またはデータが変わりました。貼り付けをやり直してください。");
    }
}
