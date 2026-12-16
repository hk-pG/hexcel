package jp.hexcel.ui;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.edit.PasteResult;
import jp.hexcel.ui.grid.GridControls;
import jp.hexcel.ui.grid.HexGrid;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JScrollPane;

/** Builds and wires a tab's grid before FileTabs adds the document to the window. */
final class OpenDocumentFactory {
    private final WindowSettings settings;
    private final WindowTheme theme;
    private final NamedRangeActions ranges;
    private final AppDialogs dialogs;
    private final Consumer<List<Path>> openDropped;
    private final Consumer<EditSession> refresh;
    private final Runnable updateActions;
    private final Consumer<String> pasteStatus;

    OpenDocumentFactory(WindowSettings settings, WindowTheme theme, NamedRangeActions ranges,
            AppDialogs dialogs, Consumer<List<Path>> openDropped, Consumer<EditSession> refresh,
            Runnable updateActions, Consumer<String> pasteStatus) {
        this.settings = settings;
        this.theme = theme;
        this.ranges = ranges;
        this.dialogs = dialogs;
        this.openDropped = openDropped;
        this.refresh = refresh;
        this.updateActions = updateActions;
        this.pasteStatus = pasteStatus;
    }

    OpenDocument create(EditSession session, String label, int width, Charset charset) {
        HexGrid grid = new HexGrid(session, width, charset, () -> refresh.accept(session));
        // JTable keeps Ctrl+Tab as its own traversal keys and would consume them before tab order.
        MainWindowKeys.reserveCtrlTab(grid);
        FileDrop.install(grid, openDropped);
        GridControls controls = grid.controls();
        FileDrop.install(controls.getRowHeaderView(), openDropped);
        controls.setNotice(this::showPasteNotice);
        controls.setFonts(settings.fonts());
        controls.setDisplay(settings.display());
        grid.getSelectionModel().addListSelectionListener(e -> updateActions.run());
        grid.getColumnModel().getSelectionModel().addListSelectionListener(e -> updateActions.run());
        JScrollPane scroll = new JScrollPane(grid);
        scroll.setRowHeaderView(controls.getRowHeaderView());
        theme.colorTab(grid, scroll);
        OpenDocument doc = new OpenDocument(session, grid, scroll, label);
        controls.setRangeChangeListener(updateActions);
        controls.setRangeEditor(column -> ranges.editHeader(doc, column));
        return doc;
    }

    private void showPasteNotice(PasteResult result) {
        String message = result.message();
        if (message == null) return;
        if (result.kind() == PasteResult.Kind.APPLIED && result.detail() != null)
            pasteStatus.accept(message);
        else
            dialogs.notice("貼り付け", message, result.kind() == PasteResult.Kind.APPLIED);
    }
}
