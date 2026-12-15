package jp.hexcel.ui;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.concurrent.CancellationException;
import jp.hexcel.core.layout.LayoutExport;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.core.layout.SavedLayout;

/** Coordinates the layout commands on the EDT; the dialog owns the export worker. */
final class LayoutExportActions {
    private static final String EXPORT = "TSVエクスポート";
    private final DocumentTabs tabs;
    private final LayoutStore store;
    private final LayoutDialogs layoutDialogs;
    private final AppDialogs dialogs;
    private boolean active;

    LayoutExportActions(DocumentTabs tabs, LayoutStore store, LayoutDialogs layoutDialogs, AppDialogs dialogs) {
        this.tabs = tabs;
        this.store = store;
        this.layoutDialogs = layoutDialogs;
        this.dialogs = dialogs;
    }

    boolean isActive() { return active; }

    void editFields() {
        OpenDocument doc = tabs.getCurrent();
        if (doc != null && !active) editFields(doc);
    }

    private boolean editFields(OpenDocument doc) {
        var controls = doc.grid.controls();
        var columns = doc.grid.getLayoutFieldColumns();
        int start = columns == null ? 0 : columns.start();
        int length = columns == null ? 1 : columns.length();
        String name = controls.getColumnNamesSnapshot().getOrDefault(start, "");
        int width = doc.grid.getColumnCount();
        List<LayoutField> fields = layoutDialogs.editFields(width, doc.fields(),
                new LayoutDialogs.FieldDefaults(start, length, name));
        if (fields == null) return false;
        doc.setFields(fields);
        return true;
    }

    void export() {
        OpenDocument doc = tabs.getCurrent();
        if (doc == null || active) return;
        active = true;
        try {
            var controls = doc.grid.controls();
            int width = doc.grid.getColumnCount();
            // Project the active layout without changing its ranges or legacy headings.
            List<LayoutField> candidates = LayoutExport.candidateFields(width, doc.fields());
            var options = layoutDialogs.chooseExportOptions(doc.grid.charset(), width, candidates);
            if (options == null || options.fields().isEmpty()) return;
            SavedLayout layout = new SavedLayout(doc.name, width, Collections.emptySortedMap(), options.fields());
            Charset charset = options.charset();
            Output output = chooseOutput(doc);
            if (output == null) return;
            controls.cancelInput();
            LayoutExport.Result result = layoutDialogs.runExport((cancelled, progress) -> LayoutExport
                    .writeSession(doc.session, layout, charset, output.target(), output.protectedPaths(), cancelled,
                            progress));
            layoutDialogs.exportFinished(output.target(), result);
        } catch (IOException | RuntimeException failure) {
            reportFailure(failure);
        } finally {
            active = false;
        }
    }

    private void reportFailure(Exception failure) {
        String warning = null;
        for (Throwable suppressed : failure.getSuppressed()) {
            if (suppressed instanceof LayoutExport.CleanupException) warning = suppressed.getMessage();
        }
        if (failure instanceof CancellationException) {
            if (warning != null) dialogs.notice(EXPORT, warning, true);
            return;
        }
        String reason = failure instanceof IllegalArgumentException ? failure.getMessage() : failure.toString();
        dialogs.error(EXPORT, warning == null ? reason : reason + "\n" + warning);
    }

    private Output chooseOutput(OpenDocument doc) throws IOException {
        Path target = layoutDialogs.chooseTsvDestination(suggestedPath(doc));
        if (target == null) return null;
        List<Path> paths = protectedPaths();
        LayoutExport.checkDestination(target, paths);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !dialogs.confirmOverwrite(target)) return null;
        return new Output(target, paths);
    }

    private record Output(Path target, List<Path> protectedPaths) {
    }

    private List<Path> protectedPaths() {
        var paths = new ArrayList<Path>();
        for (OpenDocument tab : tabs.documents()) {
            Path path = tab.session.file();
            if (path != null) paths.add(path);
        }
        if (store.file() != null) paths.add(store.file());
        return List.copyOf(paths);
    }

    private static Path suggestedPath(OpenDocument doc) {
        Path source = doc.session.file();
        String name = doc.name + ".tsv";
        return source == null ? Path.of(name) : source.resolveSibling(name);
    }
}
