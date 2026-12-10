package jp.recordhex.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javax.swing.SwingUtilities;

/** Opens an ordered list of dropped paths and reports failures together. */
final class ReviewDrop {
    private final ReviewFiles files;
    private final ReviewDialogs dialogs;

    ReviewDrop(ReviewFiles files, ReviewDialogs dialogs) {
        this.files = files;
        this.dialogs = dialogs;
    }

    /**
     * Opens dropped paths in the order supplied by the OS. Existing paths select their tab, and
     * each successful open leaves that tab selected, so the last opened item stays active.
     * Failures are skipped and reported together once. If all fail, the selected tab is unchanged.
     */
    void openDropped(List<Path> paths) {
        Objects.requireNonNull(paths);
        if (!SwingUtilities.isEventDispatchThread()) {
            List<Path> copy = new ArrayList<>(paths);
            SwingUtilities.invokeLater(() -> openDropped(copy));
            return;
        }
        List<String> failures = new ArrayList<>();
        int opened = 0;
        for (Path path : paths) {
            String reason = dropFailure(path);
            if (reason == null) {
                try {
                    files.openPath(path);
                    opened++;
                } catch (IOException | RuntimeException ex) {
                    reason = reason(ex);
                }
            }
            if (reason != null) failures.add(display(path) + ": " + reason);
        }
        if (!failures.isEmpty()) {
            dialogs.notice("開けなかったファイル", String.join("\n", failures), opened > 0);
        }
    }

    /** Null when the path can be opened as a file. Folders and missing entries are skipped. */
    private static String dropFailure(Path path) {
        if (path == null) return "パスがありません";
        try {
            if (!Files.exists(path)) return "ファイルが見つかりません";
            if (Files.isDirectory(path)) return "フォルダーです";
            if (!Files.isRegularFile(path)) return "通常のファイルではありません";
        } catch (SecurityException ex) {
            return "アクセスできません";
        }
        return null;
    }

    private static String reason(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    private static String display(Path path) {
        if (path == null) return "(不明)";
        Path name = path.getFileName();
        return name == null ? path.toString() : name.toString();
    }
}
