package jp.hexcel.ui;

import jp.hexcel.core.edit.ClipboardPort;
import jp.hexcel.ui.FileActions.SaveFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Connects document creation, the File menu, and dropped files to the window's tabs. */
final class MainWindowFiles {
    private final AppDialogs dialogs;
    private final FileTabs files;
    private final DroppedFiles drop;
    private final FileActions fileActions;
    private final BooleanSupplier exportActive;

    MainWindowFiles(DocumentTabs tabs, AppDialogs dialogs, ClipboardPort clipboard, SaveFile saveFile,
            NamedRangeActions ranges, SavedLayoutActions savedLayouts, WindowSettings settings, WindowTheme theme,
            MainWindowDisplay display, BooleanSupplier exportActive) {
        this.exportActive = exportActive;
        this.dialogs = dialogs;
        fileActions = new FileActions(tabs, dialogs, saveFile, display::refresh);
        OpenDocumentFactory factory = new OpenDocumentFactory(settings, theme,
                ranges, dialogs, this::openDropped, display::refresh, display::updateActions,
                display::showPasteStatus);
        files = new FileTabs(tabs, clipboard, factory::create, savedLayouts::applyOpeningLayout);
        drop = new DroppedFiles(files, dialogs);
    }

    void bindMenu(AppMenus menus) {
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

    FileTabs getOpener() { return files; }

    boolean closeAll() { return fileActions.closeAll(); }

    void closeDocument(OpenDocument doc) { fileActions.closeDocument(doc); }

    void openDropped(List<Path> paths) { if (!exportActive.getAsBoolean()) drop.openDropped(paths); }
}
