package jp.hexcel.ui;

import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.ui.FileActions.SaveFile;
import jp.hexcel.ui.grid.GridDisplay;
import jp.hexcel.ui.grid.GridDisplayDialogs;
import jp.hexcel.ui.grid.GridFonts;
import jp.hexcel.ui.grid.HexGrid;

import java.awt.Container;
import java.awt.datatransfer.Clipboard;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.swing.*;

/** Builds the production window with test dependencies and exposes its controls to UI tests. */
final class MainWindowFixture {
    private final MainWindow window;
    private final DocumentTabs tabs;
    private final WindowControls controls;
    private final AppMenus menus;

    MainWindowFixture(Container host, AppDialogs dialogs, Clipboard clipboard) {
        this(host, dialogs, clipboard, EditSession::save, LayoutStore.inMemory());
    }

    MainWindowFixture(Container host, AppDialogs dialogs, Clipboard clipboard, SaveFile saveFile) {
        this(host, dialogs, clipboard, saveFile, LayoutStore.inMemory());
    }

    MainWindowFixture(Container host, AppDialogs dialogs, Clipboard clipboard, LayoutStore layouts) {
        this(host, dialogs, clipboard, EditSession::save, layouts);
    }

    MainWindowFixture(Container host, AppDialogs dialogs, Clipboard clipboard, SaveFile saveFile,
            LayoutStore layouts) {
        this(host, dialogs, LayoutDialogs.NONE, GridDisplayDialogs.NONE, clipboard, saveFile, layouts,
                new WindowTheme(AppTheme.LIGHT));
    }

    MainWindowFixture(Container host, AppDialogs dialogs, LayoutDialogs layoutDialogs,
            GridDisplayDialogs gridDisplayDialogs, Clipboard clipboard, LayoutStore layouts) {
        this(host, dialogs, layoutDialogs, gridDisplayDialogs, clipboard, EditSession::save, layouts,
                new WindowTheme(AppTheme.LIGHT));
    }

    private MainWindowFixture(Container host, AppDialogs dialogs, LayoutDialogs layoutDialogs,
            GridDisplayDialogs gridDisplayDialogs, Clipboard clipboard, SaveFile saveFile, LayoutStore layouts,
            WindowTheme theme) {
        window = new MainWindow(host, dialogs, layoutDialogs, gridDisplayDialogs, clipboard, saveFile, layouts,
                theme);
        tabs = window.getTabs();
        controls = window.getControls();
        menus = window.getMenus();
    }

    void start(String[] args) throws IOException { window.start(args); }

    void configureTheme(ThemeStore store, WindowTheme.Installer installer) {
        window.getViewActions().configureTheme(store, installer);
    }

    void configureDisplay(GridDisplayStore store) { window.getSettings().configureDisplay(store); }

    void configureFonts(GridFonts fonts) { window.getSettings().configureFonts(fonts); }

    GridDisplay display() { return window.getSettings().display(); }

    void applyDisplay(GridDisplay next) { window.getViewActions().applyDisplay(next); }

    AppTheme theme() { return window.getViewActions().getTheme(); }

    void switchTheme(AppTheme next) { window.getViewActions().switchTheme(next); }

    void openPath(Path path) throws IOException { window.getFiles().getOpener().openPath(path); }

    void openDropped(List<Path> paths) { window.getFiles().openDropped(paths); }

    void openSample() throws IOException { window.getFiles().getOpener().openSample(); }

    void openSource(ByteSource source, Path path, String label) {
        window.getFiles().getOpener().openSource(source, path, label);
    }

    boolean closeAll() { return window.getFiles().closeAll(); }

    int tabCount() { return tabs.documents().size(); }

    int selectedIndex() { return tabs.getSelectedIndex(); }

    void select(int index) { tabs.select(index); }

    HexGrid grid() {
        return tabs.getGrid();
    }

    EditSession session() {
        OpenDocument doc = tabs.getCurrent();
        return doc == null ? null : doc.session;
    }

    HexGrid gridAt(int index) { return tabs.documents().get(index).grid; }

    EditSession sessionAt(int index) { return tabs.documents().get(index).session; }

    JScrollPane scrollAt(int index) { return tabs.documents().get(index).scroll; }

    String tabTitle(int index) { return tabs.getTabTitle(index); }

    String titleText() { return window.getWindowDisplay().titleText(); }

    String searchText() { return controls.getSearchText(); }

    Object searchModeItem() { return controls.getSearchModeItem(); }

    void applyWidthText(String text) { controls.applyWidthText(text); }

    void applyCharset(String name) { controls.applyCharset(name); }

    void applySearch(String text, boolean hex) { controls.applySearch(text, hex); }

    JTabbedPane tabs() { return tabs.getPane(); }

    JMenuItem menuItem(String label) { return menus.menuItem(label); }

    JButton closeButton(int index) { return tabs.getCloseButton(index); }
}
