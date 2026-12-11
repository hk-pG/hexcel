package jp.recordhex.ui;

import jp.recordhex.core.LayoutStore;
import jp.recordhex.ui.ReviewFileActions.SaveFile;

import java.awt.Container;
import java.awt.datatransfer.Clipboard;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * One window, one tab per file. Each tab keeps its own session, grid, and scroll pane, so a
 * switch does not rebuild the caret, the rectangle, the scroll, the search, or the undo stack.
 */
final class ReviewWindow {
    private final ReviewWindowHost windowHost;
    private final ReviewWindowFiles files;

    private final ReviewMenus menus;
    private final ReviewControls controls;
    private final ReviewWindowDisplay windowDisplay;
    private final ReviewTabs tabs;
    private final ReviewViewActions viewActions;
    private final ReviewSettings settings;

    ReviewWindow(Container host, ReviewDialogs dialogs, LayoutDialogs layoutDialogs,
            GridDisplayDialogs gridDisplayDialogs, Clipboard clipboard, SaveFile saveFile, LayoutStore layouts,
            ReviewTheme theme) {
        windowHost = new ReviewWindowHost(Objects.requireNonNull(host));
        Objects.requireNonNull(dialogs);
        Objects.requireNonNull(layoutDialogs);
        Objects.requireNonNull(gridDisplayDialogs);
        Objects.requireNonNull(clipboard);
        settings = new ReviewSettings((title, message) -> dialogs.notice(title, message, true));
        tabs = new ReviewTabs(this::applySelection, this::closeDocument);
        controls = new ReviewControls(tabs::getGrid, this::updateActions, dialogs::error);
        menus = new ReviewMenus();
        viewActions = new ReviewViewActions(host, dialogs, gridDisplayDialogs, tabs, menus, theme, settings);
        windowDisplay = new ReviewWindowDisplay(host, tabs, controls, menus);
        ReviewSavedLayouts savedLayouts = new ReviewSavedLayouts(layouts, layoutDialogs, dialogs,
                windowDisplay::reflectSavedLayout);
        files = new ReviewWindowFiles(tabs, dialogs, clipboard, saveFile, layoutDialogs, savedLayouts, settings, theme,
                windowDisplay);
        bindActions(savedLayouts);
        windowHost.install(controls, tabs, menus, windowDisplay, files::closeAll, files::openDropped);
    }

    private void bindActions(ReviewSavedLayouts savedLayouts) {
        files.bindMenu(menus);
        menus.addEditMenu(tabs.getPane(), tabs.onGrid(grid -> grid.edits().history(false)),
                tabs.onGrid(grid -> grid.edits().history(true)),
                tabs.onGrid(grid -> grid.edits().copy()), tabs.onGrid(grid -> grid.edits().paste()),
                controls::focusSearch,
                tabs.onGrid(grid -> grid.edits().insertRecord()), tabs.onGrid(grid -> grid.edits().deleteRecord()),
                windowDisplay::updateActions);
        menus.addLayoutMenu(() -> savedLayouts.saveLayout(tabs.getCurrent()),
                () -> savedLayouts.chooseAndApply(tabs.getCurrent()));
        menus.addViewMenu(viewActions::switchTheme, viewActions::openGridDisplay);
        ReviewWindowKeys.bindWindowKeys(tabs.getPane(), tabs::cycle, tabs.onGrid(HexGrid::findNext),
                tabs.onGrid(HexGrid::findPrevious),
                tabs.onGrid(HexGrid::escape));
    }

    void start(String[] args) throws IOException {
        if (args.length > 0) files.getOpener().openPath(Path.of(args[0]));
        windowHost.sizeForStartup();
    }

    private void applySelection() { windowDisplay.applySelection(); }

    private void updateActions() { windowDisplay.updateActions(); }

    private void closeDocument(ReviewDocument doc) { files.closeDocument(doc); }

    ReviewWindowFiles getFiles() { return files; }

    ReviewControls getControls() { return controls; }

    ReviewTabs getTabs() { return tabs; }

    ReviewMenus getMenus() { return menus; }

    ReviewWindowDisplay getWindowDisplay() { return windowDisplay; }

    ReviewViewActions getViewActions() { return viewActions; }

    ReviewSettings getSettings() { return settings; }
}
