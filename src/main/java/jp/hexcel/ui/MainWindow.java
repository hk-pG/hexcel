package jp.hexcel.ui;

import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.ui.grid.GridDisplayDialogs;
import jp.hexcel.ui.grid.HexGrid;

import jp.hexcel.ui.FileActions.SaveFile;

import java.awt.Container;
import java.awt.datatransfer.Clipboard;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * One window, one tab per file. Each tab keeps its own session, grid, and scroll pane, so a
 * switch does not rebuild the caret, the rectangle, the scroll, the search, or the undo stack.
 */
final class MainWindow {
    private final MainWindowHost windowHost;
    private final MainWindowFiles files;

    private final AppMenus menus;
    private final WindowControls controls;
    private final MainWindowDisplay windowDisplay;
    private final DocumentTabs tabs;
    private final ViewActions viewActions;
    private final WindowSettings settings;
    private final LayoutExportActions layoutExport;

    MainWindow(Container host, AppDialogs dialogs, LayoutDialogs layoutDialogs,
            GridDisplayDialogs gridDisplayDialogs, Clipboard clipboard, SaveFile saveFile, LayoutStore layouts,
            WindowTheme theme) {
        windowHost = new MainWindowHost(Objects.requireNonNull(host));
        Objects.requireNonNull(dialogs);
        Objects.requireNonNull(layoutDialogs);
        Objects.requireNonNull(gridDisplayDialogs);
        Objects.requireNonNull(clipboard);
        settings = new WindowSettings((title, message) -> dialogs.notice(title, message, true));
        tabs = new DocumentTabs(this::applySelection, this::closeDocument);
        controls = new WindowControls(tabs::getGrid, this::updateActions, dialogs::error);
        menus = new AppMenus();
        viewActions = new ViewActions(host, dialogs, gridDisplayDialogs, tabs, menus, theme, settings);
        windowDisplay = new MainWindowDisplay(host, tabs, controls, menus);
        SavedLayoutActions savedLayouts = new SavedLayoutActions(layouts, layoutDialogs, dialogs,
                windowDisplay::reflectSavedLayout);
        layoutExport = new LayoutExportActions(tabs, layouts, layoutDialogs, dialogs);
        var ranges = new NamedRangeActions(tabs, layoutDialogs, dialogs, layoutExport::isActive);
        files = new MainWindowFiles(tabs, dialogs, new AwtClipboardPort(clipboard), saveFile, ranges,
                savedLayouts, settings, theme,
                windowDisplay, layoutExport::isActive);
        bindActions(savedLayouts, ranges);
        windowHost.install(controls, tabs, menus, windowDisplay,
                () -> !layoutExport.isActive() && files.closeAll(),
                files::openDropped);
    }

    private void bindActions(SavedLayoutActions savedLayouts, NamedRangeActions ranges) {
        files.bindMenu(menus);
        menus.addEditMenu(tabs.getPane(), tabs.onGrid(grid -> grid.controls().undo()),
                tabs.onGrid(grid -> grid.controls().redo()),
                tabs.onGrid(grid -> grid.controls().copy()), tabs.onGrid(grid -> grid.controls().paste()),
                tabs.onGrid(grid -> grid.controls().pasteHex()), tabs.onGrid(grid -> grid.controls().pasteText()),
                this::canPasteText, controls::focusSearch,
                tabs.onGrid(grid -> grid.controls().insertRecord()),
                tabs.onGrid(grid -> grid.controls().deleteRecord()),
                windowDisplay::updateActions);
        menus.addLayoutMenu(() -> savedLayouts.saveLayout(tabs.getCurrent()),
                () -> savedLayouts.chooseAndApply(tabs.getCurrent()), ranges, layoutExport::editFields,
                layoutExport::export);
        menus.addViewMenu(viewActions::switchTheme, viewActions::openGridDisplay);
        MainWindowKeys.bindWindowKeys(tabs.getPane(), tabs::cycle, tabs.onGrid(HexGrid::findNext),
                tabs.onGrid(HexGrid::findPrevious),
                tabs.onGrid(HexGrid::escape));
    }

    private boolean canPasteText() {
        HexGrid grid = tabs.getGrid();
        return grid != null && grid.previewVisible() && grid.controls().isLogicalSelectionPresent();
    }

    void start(String[] args) throws IOException {
        if (args.length > 0) files.getOpener().openPath(Path.of(args[0]));
        windowHost.sizeForStartup();
    }

    private void applySelection() { windowDisplay.applySelection(); }

    private void updateActions() { windowDisplay.updateActions(); }

    private void closeDocument(OpenDocument doc) { if (!layoutExport.isActive()) files.closeDocument(doc); }

    MainWindowFiles getFiles() { return files; }

    WindowControls getControls() { return controls; }

    DocumentTabs getTabs() { return tabs; }

    AppMenus getMenus() { return menus; }

    MainWindowDisplay getWindowDisplay() { return windowDisplay; }

    ViewActions getViewActions() { return viewActions; }

    WindowSettings getSettings() { return settings; }
}
