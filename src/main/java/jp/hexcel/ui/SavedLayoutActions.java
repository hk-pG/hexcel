package jp.hexcel.ui;

import jp.hexcel.core.layout.LayoutLoad;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.core.layout.SavedLayout;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/** Saves and applies per-user layouts for a given tab. */
final class SavedLayoutActions {
    private final LayoutStore layouts;
    private final LayoutDialogs layoutDialogs;
    private final AppDialogs dialogs;
    private final Runnable layoutApplied;

    SavedLayoutActions(LayoutStore layouts, LayoutDialogs layoutDialogs, AppDialogs dialogs,
            Runnable layoutApplied) {
        this.layouts = Objects.requireNonNull(layouts);
        this.layoutDialogs = layoutDialogs;
        this.dialogs = dialogs;
        this.layoutApplied = layoutApplied;
    }

    void applyOpeningLayout(OpenDocument doc, Path path) {
        SavedLayout saved = savedLayoutFor(path);
        if (saved != null) applySavedLayout(doc, saved);
    }

    /** Matching saved layout for a newly opened file, or null. Reports store problems. */
    private SavedLayout savedLayoutFor(Path path) {
        if (path == null) return null;
        Path name = path.getFileName();
        if (name == null || name.toString().isEmpty()) return null;
        LayoutLoad load = loadAndNotify();
        String key = name.toString();
        for (SavedLayout layout : load.layouts()) {
            if (layout.key().equals(key)) return layout;
        }
        return null;
    }

    private LayoutLoad loadAndNotify() {
        LayoutLoad load = layouts.load();
        if (load != null && !load.problems().isEmpty()) {
            dialogs.notice("レイアウト設定", String.join("\n", load.problems()), true);
        }
        return load;
    }

    // ---- saved layouts (view-only; never changes data, unsaved state, history, or bindings) ----

    void saveLayout(OpenDocument doc) {
        if (doc == null) return;
        Path file = doc.session.file();
        Path name = file == null ? null : file.getFileName();
        if (name == null || name.toString().isEmpty()) {
            dialogs.error("レイアウトを保存", "ファイル名が決まってから保存できます。先にファイルを保存してください。");
            return;
        }
        String key = name.toString();
        try {
            SavedLayout layout = new SavedLayout(key, doc.grid.getColumnCount(),
                    doc.grid.controls().getColumnNamesSnapshot(), doc.fields());
            LayoutLoad load = loadAndNotify();
            boolean exists = load.layouts().stream().anyMatch(l -> l.key().equals(key));
            if (exists && !layoutDialogs.confirmLayoutOverwrite(key)) return; // cancelled overwrite keeps old layout
            layouts.saveLayout(layout);
        } catch (IllegalArgumentException invalid) {
            dialogs.error("レイアウトを保存", invalid.getMessage());
        } catch (IOException | RuntimeException ex) {
            dialogs.error("レイアウトを保存", ex.toString());
        }
    }

    void chooseAndApply(OpenDocument doc) {
        if (doc == null) return;
        LayoutLoad load = loadAndNotify();
        SavedLayout chosen = layoutDialogs.chooseSavedLayout(load.layouts());
        if (chosen == null) return; // cancelled; saved settings untouched
        applySavedLayout(doc, chosen);
    }

    /** Applies a saved layout to {@code doc}: record length, column names, and export fields together. Does not save. */
    private void applySavedLayout(OpenDocument doc, SavedLayout saved) {
        doc.grid.controls().setColumnLayout(saved.width(), saved.names());
        doc.setFields(saved.fields());
        layoutApplied.run();
        doc.grid.requestFocusInWindow();
    }
}
