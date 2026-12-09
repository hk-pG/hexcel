package jp.recordhex.ui;

import java.awt.FileDialog;
import java.awt.Frame;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.swing.JOptionPane;
import jp.recordhex.core.LayoutStore;
import jp.recordhex.core.SavedLayout;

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

    /**
     * Column-name editing. {@code column} is the one-based column number shown in the header.
     * Returns null when the user cancels, "" to clear back to the default number, else the new name.
     */
    default String editColumnName(int column, String current) { return null; }

    /** Confirm re-saving a layout under an already-used key. */
    default boolean confirmLayoutOverwrite(String key) {
        return true;
    }

    /**
     * Searchable pull-down of saved layouts; returns the chosen one or null when cancelled.
     * Partial-name filtering (case-insensitive) uses {@link LayoutStore#filter}.
     */
    default SavedLayout chooseSavedLayout(List<SavedLayout> layouts) { return null; }

    /**
     * Grid display settings (band height, font). Returns the confirmed settings or null
     * when the user cancels; a cancel must leave the current settings untouched.
     * {@code fonts} lists the families offered for the data cells.
     */
    default GridDisplay chooseGridDisplay(GridDisplay current, GridFonts fonts) { return null; }

    enum CloseChoice {
        SAVE, DISCARD, CANCEL
    }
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
        Object[] options = { "保存", "破棄", "キャンセル" };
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

    @Override
    public String editColumnName(int column, String current) {
        Object result = JOptionPane.showInputDialog(frame,
                "列 " + column + " の名前を入力してください。\n空欄にすると既定の列番号に戻ります。",
                "列名を編集", JOptionPane.PLAIN_MESSAGE, null, null, current);
        return result == null ? null : result.toString();
    }

    @Override
    public boolean confirmLayoutOverwrite(String key) {
        return JOptionPane.showConfirmDialog(frame,
                key + " の保存済みレイアウトが既にあります。上書きしますか？",
                "レイアウトの上書き確認", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    @Override
    public SavedLayout chooseSavedLayout(List<SavedLayout> layouts) {
        javax.swing.JPanel panel = new javax.swing.JPanel(new java.awt.BorderLayout(4, 4));
        javax.swing.JTextField search = new javax.swing.JTextField(16);
        search.setToolTipText("保存時のファイル名の一部で絞り込み（大文字・小文字を区別しない）");
        javax.swing.JComboBox<SavedLayout> combo = new javax.swing.JComboBox<>();
        combo.setRenderer((list, value, index, isSelected, cellHasFocus) -> {
            javax.swing.JLabel label = new javax.swing.JLabel();
            if (value != null) label.setText(value.key() + "  (レコード長 " + value.width() + ")");
            if (isSelected) {
                label.setBackground(list.getSelectionBackground());
                label.setForeground(list.getSelectionForeground());
                label.setOpaque(true);
            }
            return label;
        });
        Runnable refill = () -> {
            java.util.List<SavedLayout> filtered = LayoutStore.filter(layouts, search.getText());
            combo.setModel(new javax.swing.DefaultComboBoxModel<>(filtered.toArray(new SavedLayout[0])));
        };
        refill.run();
        javax.swing.event.DocumentListener listener = new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { refill.run(); }

            public void removeUpdate(javax.swing.event.DocumentEvent e) { refill.run(); }

            public void changedUpdate(javax.swing.event.DocumentEvent e) { refill.run(); }
        };
        search.getDocument().addDocumentListener(listener);
        javax.swing.JPanel north = new javax.swing.JPanel(new java.awt.BorderLayout(4, 0));
        north.add(new javax.swing.JLabel("検索"), java.awt.BorderLayout.WEST);
        north.add(search, java.awt.BorderLayout.CENTER);
        panel.add(north, java.awt.BorderLayout.NORTH);
        panel.add(combo, java.awt.BorderLayout.CENTER);
        if (layouts.isEmpty()) {
            panel.add(new javax.swing.JLabel("保存済みレイアウトはありません"), java.awt.BorderLayout.SOUTH);
        }
        int result = JOptionPane.showConfirmDialog(frame, panel, "保存済みレイアウト",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) return null;
        return (SavedLayout) combo.getSelectedItem();
    }

    @Override
    public GridDisplay chooseGridDisplay(GridDisplay current, GridFonts fonts) {
        GridSettingsPanel panel = new GridSettingsPanel(current, fonts);
        java.awt.GraphicsConfiguration screen = frame.getGraphicsConfiguration();
        java.awt.Rectangle bounds = screen.getBounds();
        java.awt.Insets insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(screen);
        // Leave room for the confirmation buttons, title bar and platform decorations.
        var scroll = panel.scrollPane(new java.awt.Dimension(
                Math.max(1, bounds.width - insets.left - insets.right - 80),
                Math.max(1, bounds.height - insets.top - insets.bottom - 120)));
        int result = JOptionPane.showConfirmDialog(frame, scroll, "グリッド表示設定",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return result == JOptionPane.OK_OPTION ? panel.value() : null;
    }
}
