package jp.hexcel.ui;

import jp.hexcel.ui.grid.GridDisplay;
import jp.hexcel.ui.grid.GridFonts;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;

/** Window settings and write requests, with state and notifications owned by the EDT. */
final class WindowSettings {
    private final BiConsumer<String, String> notice;
    private ThemeStore themeStore;
    private GridDisplayStore displayStore;
    private GridDisplay display = GridDisplay.SYSTEM;
    private GridFonts fonts = GridFonts.system();
    private long themeSave;
    private long displaySave;

    WindowSettings(BiConsumer<String, String> notice) {
        this.notice = notice;
    }

    static void load(ThemeStore themes, GridDisplayStore displays, BiConsumer<AppTheme, GridDisplay> onLoaded) {
        Thread.ofPlatform().name("hexcel-startup-settings").start(() -> {
            AppTheme theme = ThemeStore.load(themes);
            GridDisplay display = GridDisplayStore.load(displays);
            SwingUtilities.invokeLater(() -> onLoaded.accept(theme, display));
        });
    }

    void configureTheme(ThemeStore store) {
        themeStore = store;
    }

    void configureDisplay(GridDisplayStore store) {
        displayStore = store;
    }

    void configureFonts(GridFonts fonts) {
        this.fonts = Objects.requireNonNull(fonts);
    }

    GridDisplay display() { return display; }

    GridFonts fonts() { return fonts; }

    void setInitialDisplay(GridDisplay initial) {
        display = initial;
    }

    void applyDisplay(GridDisplay next, Consumer<GridDisplay> applyToTabs) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Display requires EDT");
        display = Objects.requireNonNull(next);
        applyToTabs.accept(next);
        if (displayStore != null) {
            long request = ++displaySave;
            SettingsPersistence.save(displayStore::write, next.serialize(), ex -> {
                if (request == displaySave) notice.accept("表示設定を保存できません",
                        "今回の設定は使用できます。次回起動時の設定を保存できませんでした。\n" + ex);
            });
        }
    }

    void saveAppliedTheme(AppTheme next) {
        if (themeStore != null) {
            long request = ++themeSave;
            SettingsPersistence.save(themeStore::write, next.value, ex -> {
                if (request == themeSave) notice.accept("テーマ設定を保存できません",
                        "今回のテーマは使用できます。次回起動時の設定を保存できませんでした。\n" + ex);
            });
        }
    }
}
