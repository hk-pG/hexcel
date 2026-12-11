package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JScrollPane;

/** Builds and wires a tab's grid before ReviewFiles adds the document to the window. */
final class ReviewDocumentFactory {
    private final ReviewSettings settings;
    private final ReviewTheme theme;
    private final LayoutDialogs layoutDialogs;
    private final ReviewDialogs dialogs;
    private final Consumer<List<Path>> openDropped;
    private final Consumer<EditSession> refresh;
    private final Runnable updateActions;

    ReviewDocumentFactory(ReviewSettings settings, ReviewTheme theme, LayoutDialogs layoutDialogs,
            ReviewDialogs dialogs, Consumer<List<Path>> openDropped, Consumer<EditSession> refresh,
            Runnable updateActions) {
        this.settings = settings;
        this.theme = theme;
        this.layoutDialogs = layoutDialogs;
        this.dialogs = dialogs;
        this.openDropped = openDropped;
        this.refresh = refresh;
        this.updateActions = updateActions;
    }

    ReviewDocument create(EditSession session, String label, int width, Charset charset) {
        HexGrid grid = new HexGrid(session, width, charset, () -> refresh.accept(session));
        // JTable keeps Ctrl+Tab as its own traversal keys and would consume them before tab order.
        ReviewWindowKeys.reserveCtrlTab(grid);
        FileDrop.install(grid, openDropped);
        FileDrop.install(grid.rowHeader(), openDropped);
        grid.edits().setNotice(this::showPasteNotice);
        grid.columnHeader()
                .setColumnNamePrompter((column, currentName) -> layoutDialogs.editColumnName(column + 1, currentName));
        grid.geometry().setFonts(settings.fonts());
        grid.geometry().applyDisplay(settings.display());
        grid.getSelectionModel().addListSelectionListener(e -> updateActions.run());
        grid.getColumnModel().getSelectionModel().addListSelectionListener(e -> updateActions.run());
        JScrollPane scroll = new JScrollPane(grid);
        scroll.setRowHeaderView(grid.rowHeader());
        theme.colorTab(grid, scroll);
        return new ReviewDocument(session, grid, scroll, label);
    }

    private void showPasteNotice(PasteResult result) {
        String message = result.message();
        if (message == null) return;
        dialogs.notice("貼り付け", message, result.kind() == PasteResult.Kind.APPLIED);
    }
}
