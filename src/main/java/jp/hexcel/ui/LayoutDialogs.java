package jp.hexcel.ui;

import java.awt.BorderLayout;
import java.awt.Frame;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import jp.hexcel.core.layout.LayoutExport;
import jp.hexcel.core.layout.LayoutField;
import java.util.List;
import javax.swing.JComboBox;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.core.layout.SavedLayout;

interface LayoutDialogs {
    LayoutDialogs NONE = new LayoutDialogs() {
    };

    /** Confirm re-saving a layout under an already-used key. */
    default boolean confirmLayoutOverwrite(String key) {
        return true;
    }

    /**
     * Searchable pull-down of saved layouts; returns the chosen one or null when cancelled.
     * Partial-name filtering (case-insensitive) uses {@link LayoutStore#filter}.
     */
    default SavedLayout chooseSavedLayout(List<SavedLayout> layouts) { return null; }

    record FieldDefaults(int start, int length, String name) {
    }

    /** Edit one new or existing item. Other fields must remain untouched. */
    default LayoutField editRange(int width, LayoutField current, FieldDefaults defaults, List<LayoutField> others) {
        return null;
    }

    default boolean confirmRemoveRange(LayoutField current) { return false; }

    default List<LayoutField> editFields(int width, List<LayoutField> fields, FieldDefaults defaults) { return null; }

    default Path chooseTsvDestination(Path suggestion) { return null; }

    default Charset chooseExportCharset(Charset current, int width) { return null; }

    record ExportOptions(Charset charset, List<LayoutField> fields) {
        public ExportOptions {
            fields = List.copyOf(fields);
        }
    }

    default List<LayoutField> chooseExportFields(List<LayoutField> candidates) { return candidates; }

    default ExportOptions chooseExportOptions(Charset current, int width, List<LayoutField> candidates) {
        List<LayoutField> fields = chooseExportFields(candidates);
        if (fields == null || fields.isEmpty()) return null;
        Charset charset = chooseExportCharset(current, width);
        return charset == null ? null : new ExportOptions(charset, fields);
    }

    @FunctionalInterface
    interface ExportTask {
        LayoutExport.Result run(BooleanSupplier cancelled, LayoutExport.Progress progress) throws IOException;
    }

    default LayoutExport.Result runExport(ExportTask task) throws IOException { throw new CancellationException(); }

    default void exportFinished(Path target, LayoutExport.Result result) {}

}

final class SwingLayoutDialogs implements LayoutDialogs {
    private final Frame frame;

    SwingLayoutDialogs(Frame frame) {
        this.frame = frame;
    }

    @Override
    public List<LayoutField> editFields(int width, List<LayoutField> fields, FieldDefaults defaults) {
        return ExportFieldEditor.show(frame, width, fields, defaults);
    }

    @Override
    public ExportOptions chooseExportOptions(Charset current, int width, List<LayoutField> candidates) {
        return SwingLayoutExport.chooseOptions(frame, current, width, candidates);
    }

    @Override
    public Path chooseTsvDestination(Path suggestion) {
        return SwingLayoutExport.chooseDestination(frame, suggestion);
    }

    @Override
    public LayoutExport.Result runExport(ExportTask task) throws IOException {
        return SwingLayoutExport.run(frame, task);
    }

    @Override
    public void exportFinished(Path target, LayoutExport.Result result) {
        JOptionPane.showMessageDialog(frame, "出力先: " + target
                + "\n不正な文字: " + result.invalidText()
                + " 件 / 不正なパック十進数: " + result.invalidPacked()
                + " 件 / 端数レコードの不足項目: " + result.truncated() + " 件",
                "TSVエクスポート完了", JOptionPane.INFORMATION_MESSAGE);
    }

    @Override
    public LayoutField editRange(int width, LayoutField current, FieldDefaults defaults, List<LayoutField> others) {
        return ExportFieldEditor.editOne(frame, width, current, defaults, others);
    }

    @Override
    public boolean confirmRemoveRange(LayoutField current) {
        String range = (current.start() + 1) + "～" + (current.start() + current.length()) + "列";
        return JOptionPane.showConfirmDialog(frame,
                "「" + current.name() + "」（" + range + "）の定義を解除しますか？\n"
                        + "データは削除されません。その範囲はTSV出力時に未命名のHexとして扱われます。",
                "範囲名の解除", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
    }

    @Override
    public boolean confirmLayoutOverwrite(String key) {
        return JOptionPane.showConfirmDialog(frame,
                key + " の保存済みレイアウトが既にあります。上書きしますか？",
                "レイアウトの上書き確認", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    @Override
    public SavedLayout chooseSavedLayout(List<SavedLayout> layouts) {
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        JTextField search = new JTextField(16);
        search.setToolTipText("保存時のファイル名の一部で絞り込み（大文字・小文字を区別しない）");
        JComboBox<SavedLayout> combo = new JComboBox<>();
        combo.setRenderer((list, value, index, isSelected, cellHasFocus) -> {
            JLabel label = new JLabel();
            if (value != null) label.setText(value.key() + "  (レコード長 " + value.width() + ")");
            if (isSelected) {
                label.setBackground(list.getSelectionBackground());
                label.setForeground(list.getSelectionForeground());
                label.setOpaque(true);
            }
            return label;
        });
        Runnable refill = () -> {
            List<SavedLayout> filtered = LayoutStore.filter(layouts, search.getText());
            combo.setModel(new DefaultComboBoxModel<>(filtered.toArray(new SavedLayout[0])));
        };
        refill.run();
        DocumentListener listener = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refill.run(); }

            public void removeUpdate(DocumentEvent e) { refill.run(); }

            public void changedUpdate(DocumentEvent e) { refill.run(); }
        };
        search.getDocument().addDocumentListener(listener);
        JPanel north = new JPanel(new BorderLayout(4, 0));
        north.add(new JLabel("検索"), BorderLayout.WEST);
        north.add(search, BorderLayout.CENTER);
        panel.add(north, BorderLayout.NORTH);
        panel.add(combo, BorderLayout.CENTER);
        if (layouts.isEmpty()) {
            panel.add(new JLabel("保存済みレイアウトはありません"), BorderLayout.SOUTH);
        }
        int result = JOptionPane.showConfirmDialog(frame, panel, "保存済みレイアウト",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) return null;
        return (SavedLayout) combo.getSelectedItem();
    }
}
