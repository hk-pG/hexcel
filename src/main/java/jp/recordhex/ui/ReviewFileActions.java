package jp.recordhex.ui;

import jp.recordhex.core.AtomicReplaceException;
import jp.recordhex.core.EditSession;
import jp.recordhex.ui.ReviewDialogs.CloseChoice;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

/** Chooses where to save, and closes documents after saving or discarding their edits. */
final class ReviewFileActions {
    @FunctionalInterface
    interface SaveFile {
        void save(EditSession session, Path target) throws IOException;
    }

    private final ReviewTabs tabs;
    private final ReviewDialogs dialogs;
    private final SaveFile saveFile;
    private final Consumer<EditSession> refresh;

    ReviewFileActions(ReviewTabs tabs, ReviewDialogs dialogs, SaveFile saveFile, Consumer<EditSession> refresh) {
        this.tabs = tabs;
        this.dialogs = dialogs;
        this.saveFile = Objects.requireNonNull(saveFile);
        this.refresh = refresh;
    }

    void save() {
        ReviewDocument doc = tabs.getCurrent();
        if (doc != null) save(doc);
    }

    void saveAs() {
        ReviewDocument doc = tabs.getCurrent();
        if (doc != null) saveAs(doc);
    }

    private boolean save(ReviewDocument doc) {
        Path file = doc.session.file();
        if (file == null) return saveAs(doc);
        return writeTo(doc, file);
    }

    private boolean saveAs(ReviewDocument doc) {
        Path target = dialogs.chooseSave(doc.session.file());
        if (target == null) return false;
        try {
            if (Files.exists(target) && !dialogs.confirmOverwrite(target)) return false;
        } catch (SecurityException ex) {
            dialogs.error("保存エラー", ex.toString());
            return false;
        }
        return writeTo(doc, target);
    }

    private boolean writeTo(ReviewDocument doc, Path target) {
        doc.grid.input().cancelInput();
        boolean saved = false;
        try {
            saveFile.save(doc.session, target);
            doc.renameFrom(target);
            saved = true;
        } catch (AtomicReplaceException ex) {
            saved = dialogs.offerAlternateSave() && saveAs(doc);
        } catch (IOException ex) {
            dialogs.error("保存エラー", ex.toString());
        } finally {
            doc.grid.repaint();
            refresh.accept(doc.session);
        }
        return saved;
    }

    void closeActive() {
        int index = tabs.getSelectedIndex();
        if (index >= 0) closeDocument(tabs.documents().get(index));
    }

    /** Closes every tab from the selected one. A cancel or a failed save stops and leaves the rest. */
    boolean closeAll() {
        int guard = tabs.documents().size() + 1;
        while (!tabs.documents().isEmpty()) {
            if (guard-- == 0) return false;
            int index = Math.max(0, tabs.getSelectedIndex());
            if (!closeDocument(tabs.documents().get(index))) return false;
        }
        return true;
    }

    boolean closeDocument(ReviewDocument doc) {
        if (doc.session.dirty()) {
            CloseChoice choice = dialogs.confirmClose(doc.name);
            if (choice == CloseChoice.SAVE) {
                if (!save(doc)) return false;
            } else if (choice != CloseChoice.DISCARD) {
                return false;
            }
        }
        tabs.remove(doc, this::release);
        return true;
    }

    private void release(ReviewDocument doc) {
        doc.grid.escape();
        try {
            doc.session.close();
        } catch (IOException ex) {
            dialogs.error("閉じる", ex.toString());
        }
    }
}
