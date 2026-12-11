package jp.recordhex.ui;

import jp.recordhex.ui.ReviewFileActions.SaveFile;

import java.awt.datatransfer.Clipboard;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Connects document creation, the File menu, and dropped files to the window's tabs. */
final class ReviewWindowFiles {
    private final ReviewDialogs dialogs;
    private final ReviewFiles files;
    private final ReviewDrop drop;
    private final ReviewFileActions fileActions;

    ReviewWindowFiles(ReviewTabs tabs, ReviewDialogs dialogs, Clipboard clipboard, SaveFile saveFile,
            LayoutDialogs layoutDialogs, ReviewSavedLayouts savedLayouts, ReviewSettings settings, ReviewTheme theme,
            ReviewWindowDisplay display) {
        this.dialogs = dialogs;
        fileActions = new ReviewFileActions(tabs, dialogs, saveFile, display::refresh);
        ReviewDocumentFactory factory = new ReviewDocumentFactory(settings, theme,
                layoutDialogs, dialogs, this::openDropped, display::refresh, display::updateActions);
        files = new ReviewFiles(tabs, clipboard, factory::create, savedLayouts::applyOpeningLayout);
        drop = new ReviewDrop(files, dialogs);
    }

    void bindMenu(ReviewMenus menus) {
        menus.addFileMenu(this::open, fileActions::save, fileActions::saveAs, fileActions::closeActive);
    }

    private void open() {
        Path path = dialogs.chooseOpen();
        if (path == null) return;
        try {
            files.openPath(path);
        } catch (IOException ex) {
            dialogs.error("読み込みエラー", ex.toString());
        }
    }

    ReviewFiles getOpener() { return files; }

    boolean closeAll() { return fileActions.closeAll(); }

    void closeDocument(ReviewDocument doc) { fileActions.closeDocument(doc); }

    void openDropped(List<Path> paths) { drop.openDropped(paths); }
}
