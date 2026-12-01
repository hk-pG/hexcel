package jp.recordhex.ui;

import java.awt.FileDialog;
import java.awt.Frame;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.JOptionPane;

/** Prompts the window owns. Tests supply a stand-in so the same editor runs headless. */
interface ReviewDialogs {
    Path chooseOpen();

    /** Null when the user cancels. {@code suggested} is the current file, or null. */
    Path chooseSave(Path suggested);

    boolean confirmOverwrite(Path target);

    CloseChoice confirmClose(String name);

    boolean offerAlternateSave();

    void error(String title, String message);

    void notice(String title, String message, boolean warning);

    enum CloseChoice { SAVE, DISCARD, CANCEL }
}

/** OS file dialogs and option panes for the live window. */
final class SwingReviewDialogs implements ReviewDialogs {
    private final Frame frame;

    SwingReviewDialogs(Frame frame) {
        this.frame = frame;
    }

    public Path chooseOpen() {
        FileDialog dialog = new FileDialog(frame, "ファイルを開く", FileDialog.LOAD);
        dialog.setVisible(true);
        File[] files = dialog.getFiles();
        dialog.dispose();
        return files.length == 0 ? null : files[0].toPath();
    }

    public Path chooseSave(Path suggested) {
        FileDialog dialog = new FileDialog(frame, "別名で保存", FileDialog.SAVE);
        if (suggested != null) {
            Path parent = suggested.getParent();
            if (parent != null) dialog.setDirectory(parent.toString());
            dialog.setFile(suggested.getFileName().toString());
        }
        dialog.setVisible(true);
        File[] files = dialog.getFiles();
        dialog.dispose();
        return files.length == 0 ? null : files[0].toPath();
    }

    public boolean confirmOverwrite(Path target) {
        return JOptionPane.showConfirmDialog(frame,
                target.getFileName() + " は既にあります。上書きしますか？",
                "上書きの確認", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    public CloseChoice confirmClose(String name) {
        Object[] options = {"保存", "破棄", "キャンセル"};
        int answer = JOptionPane.showOptionDialog(frame,
                name + " への変更を保存しますか？",
                "閉じる前の確認",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.WARNING_MESSAGE,
                null,
                options,
                options[0]);
        if (answer == 0) return CloseChoice.SAVE;
        if (answer == 1) return CloseChoice.DISCARD;
        return CloseChoice.CANCEL;
    }

    public boolean offerAlternateSave() {
        return JOptionPane.showConfirmDialog(frame,
                "この場所ではファイルを原子的に置き換えられません。元のファイルと編集内容はそのままです。別名で保存しますか？",
                "保存できません", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    public void error(String title, String message) {
        JOptionPane.showMessageDialog(frame, message, title, JOptionPane.ERROR_MESSAGE);
    }

    public void notice(String title, String message, boolean warning) {
        int type = warning ? JOptionPane.WARNING_MESSAGE : JOptionPane.ERROR_MESSAGE;
        JOptionPane.showMessageDialog(frame, message, title, type);
    }
}
