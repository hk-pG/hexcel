package jp.hexcel.ui;

import jp.hexcel.ui.grid.GridDisplay;
import jp.hexcel.ui.grid.GridDisplayDialogs;

import java.awt.Container;
import javax.swing.SwingUtilities;

/** Applies changes from the View menu to the window and all of its documents. */
final class ViewActions {
    private final Container host;
    private final AppDialogs dialogs;
    private final GridDisplayDialogs gridDisplayDialogs;
    private final DocumentTabs tabs;
    private final AppMenus menus;
    private final WindowTheme theme;
    private final WindowSettings settings;

    ViewActions(Container host, AppDialogs dialogs, GridDisplayDialogs gridDisplayDialogs,
            DocumentTabs tabs, AppMenus menus, WindowTheme theme, WindowSettings settings) {
        this.host = host;
        this.dialogs = dialogs;
        this.gridDisplayDialogs = gridDisplayDialogs;
        this.tabs = tabs;
        this.menus = menus;
        this.theme = theme;
        this.settings = settings;
    }

    void initializeSettings(ThemeStore themeStore, GridDisplayStore displayStore, GridDisplay display) {
        settings.configureTheme(themeStore);
        menus.selectTheme(theme.current());
        settings.configureDisplay(displayStore);
        settings.setInitialDisplay(display);
    }

    void configureTheme(ThemeStore store, WindowTheme.Installer installer) {
        settings.configureTheme(store);
        theme.configureInstaller(installer);
    }

    /**
     * 表示 → グリッド表示設定. Confirming applies the result to every open tab and to tabs
     * opened later, then persists it; cancelling discards the dialog state.
     */
    void openGridDisplay() {
        GridDisplay chosen = gridDisplayDialogs.chooseGridDisplay(settings.display(), settings.fonts());
        if (chosen == null) return;
        applyDisplay(chosen);
    }

    void applyDisplay(GridDisplay next) {
        settings.applyDisplay(next, chosen -> {
            for (OpenDocument doc : tabs.documents())
                doc.grid.controls().setDisplay(chosen);
        });
    }

    AppTheme getTheme() { return theme.current(); }

    void switchTheme(AppTheme next) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Theme requires EDT");
        boolean changed;
        try {
            changed = theme.switchTo(next, host, menus.getBar(),
                    tabs.documents().stream().map(doc -> new WindowTheme.Tab(doc.grid, doc.scroll)).toList());
        } catch (Exception ex) {
            menus.selectTheme(theme.current());
            dialogs.error("テーマを変更できません", ex.toString());
            return;
        }
        menus.selectTheme(theme.current());
        if (changed) settings.saveAppliedTheme(next);
    }
}
