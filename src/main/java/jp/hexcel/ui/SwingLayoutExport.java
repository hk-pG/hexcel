package jp.hexcel.ui;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FileDialog;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import jp.hexcel.core.layout.LayoutExport;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.ui.LayoutDialogs.ExportOptions;

/** Native destination chooser and an application-modal, cooperatively cancellable export. */
final class SwingLayoutExport {
    private SwingLayoutExport() {}

    static ExportOptions chooseOptions(Frame owner, Charset current, int width, List<LayoutField> fields) {
        JComboBox<String> choices = new JComboBox<>(new String[] { "MS932", "UTF-8" });
        choices.setEditable(true);
        choices.setSelectedItem(current.name());
        FieldSelection model = new FieldSelection(fields);
        JTable table = fieldTable(model);
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.add(charsetPanel(choices, width), BorderLayout.NORTH);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        JButton ok = new JButton("保存先を選ぶ…");
        JButton cancel = new JButton("キャンセル");
        panel.add(selectionBar(model, table, ok), BorderLayout.SOUTH);
        JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION, null,
                new Object[] { ok, cancel }, ok);
        JDialog dialog = pane.createDialog(owner, "TSVエクスポート");
        dialog.getRootPane().setDefaultButton(ok);
        cancel.addActionListener(e -> dialog.dispose());
        // A focused JTable normally consumes Escape instead of forwarding it to the dialog.
        table.registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        ok.addActionListener(e -> {
            if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
            List<LayoutField> selected = model.selected();
            if (selected.isEmpty()) return;
            try {
                Charset charset = Charset.forName(choices.getEditor().getItem().toString().strip());
                pane.setValue(new ExportOptions(charset, selected));
            } catch (IllegalCharsetNameException | UnsupportedCharsetException invalid) {
                JOptionPane.showMessageDialog(dialog, "利用できる入力文字コードを指定してください。",
                        "文字コードを確認", JOptionPane.ERROR_MESSAGE);
                choices.requestFocusInWindow();
            }
        });
        try {
            dialog.setVisible(true);
            return pane.getValue() instanceof ExportOptions options ? options : null;
        } finally {
            dialog.dispose();
        }
    }

    private static JPanel charsetPanel(JComboBox<String> choices, int width) {
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.add(new JLabel("現在のレコード長（" + width + "バイト）でタブ全体を区切って出力します。"), BorderLayout.NORTH);
        panel.add(new JLabel("不要な項目は今回だけ外せます。確定済みの未保存編集も含み、UTF-8で出力します。"), BorderLayout.SOUTH);
        JLabel charsetLabel = new JLabel("入力文字コード");
        charsetLabel.setLabelFor(choices);
        panel.add(charsetLabel, BorderLayout.WEST);
        panel.add(choices, BorderLayout.CENTER);
        return panel;
    }

    private static JTable fieldTable(FieldSelection model) {
        JTable table = new JTable(model);
        table.getAccessibleContext().setAccessibleName("出力項目");
        // Display saved field names literally, including labels beginning with "<html>".
        var literal = new DefaultTableCellRenderer();
        literal.putClientProperty("html.disable", true);
        table.getColumnModel().getColumn(1).setCellRenderer(literal);
        table.getTableHeader().setReorderingAllowed(false);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setPreferredScrollableViewportSize(new Dimension(500, table.getRowHeight() *
                Math.clamp(model.getRowCount(), 3, 10)));
        table.getColumnModel().getColumn(0).setMaxWidth(60);
        table.getColumnModel().getColumn(1).setPreferredWidth(220);
        table.getColumnModel().getColumn(2).setPreferredWidth(110);
        table.getColumnModel().getColumn(3).setPreferredWidth(110);
        return table;
    }

    private static JPanel selectionBar(FieldSelection model, JTable table, JButton ok) {
        JLabel count = new JLabel();
        count.setLabelFor(table);
        Runnable refresh = () -> {
            int selected = model.included.cardinality();
            String warning = selected > LayoutExport.EXCEL_MAX_FIELDS ? "（Excelの列上限を超えます）" : "";
            count.setText("選択項目：" + selected + " / " + model.getRowCount() + " ＋ レコード番号・行種別" + warning);
            ok.setEnabled(selected > 0);
        };
        model.addTableModelListener(e -> refresh.run());
        refresh.run();
        JButton all = new JButton("全選択");
        JButton none = new JButton("全解除");
        all.addActionListener(e -> applyBatchSelection(table, model, true));
        none.addActionListener(e -> applyBatchSelection(table, model, false));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
        buttons.add(all);
        buttons.add(none);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(count, BorderLayout.WEST);
        panel.add(buttons, BorderLayout.EAST);
        return panel;
    }

    static void applyBatchSelection(JTable table, FieldSelection model, boolean selected) {
        if (table.isEditing()) table.getCellEditor().cancelCellEditing();
        model.selectAll(selected);
    }

    /** One checkbox per field, not per byte of a multi-byte field. */
    static final class FieldSelection extends AbstractTableModel {
        private static final String[] COLUMNS = { "出力", "項目名", "列（1始まり）", "型" };
        private final List<LayoutField> fields;
        private final BitSet included = new BitSet();

        FieldSelection(List<LayoutField> fields) {
            this.fields = List.copyOf(fields);
            included.set(0, fields.size());
        }

        public int getRowCount() { return fields.size(); }

        public int getColumnCount() { return COLUMNS.length; }

        public String getColumnName(int column) { return COLUMNS[column]; }

        public Class<?> getColumnClass(int column) { return column == 0 ? Boolean.class : String.class; }

        public boolean isCellEditable(int row, int column) { return column == 0; }

        public Object getValueAt(int row, int column) {
            LayoutField field = fields.get(row);
            int first = field.start() + 1;
            return switch (column) {
            case 0 -> included.get(row);
            case 1 -> field.name();
            case 2 -> field.length() == 1 ? Integer.toString(first) : first + "–" + (field.start() + field.length());
            case 3 -> switch (field.type()) {
            case TEXT -> "文字";
            case PACKED -> "パック十進数";
            case HEX -> "Hexのみ";
            };
            default -> throw new IndexOutOfBoundsException(column);
            };
        }

        public void setValueAt(Object value, int row, int column) {
            if (!isCellEditable(row, column)) return;
            included.set(row, Boolean.TRUE.equals(value));
            fireTableCellUpdated(row, column);
        }

        void selectAll(boolean selected) {
            included.set(0, fields.size(), selected);
            fireTableDataChanged();
        }

        List<LayoutField> selected() { return included.stream().mapToObj(fields::get).toList(); }
    }

    static Path chooseDestination(Frame owner, Path suggestion) {
        FileDialog dialog = new FileDialog(owner, "TSVの出力先", FileDialog.SAVE);
        try {
            if (suggestion.getParent() != null) dialog.setDirectory(suggestion.getParent().toString());
            dialog.setFile(suggestion.getFileName().toString());
            dialog.setVisible(true);
            File[] files = dialog.getFiles();
            return files.length == 0 ? null : files[0].toPath();
        } finally {
            dialog.dispose();
        }
    }

    static LayoutExport.Result run(Frame owner, LayoutDialogs.ExportTask task) throws IOException {
        JDialog dialog = new JDialog(owner, "TSVエクスポート中", true);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        JProgressBar progress = new JProgressBar();
        progress.setStringPainted(true);
        JButton cancel = new JButton("キャンセル");
        AtomicBoolean cancelled = new AtomicBoolean();
        Runnable requestCancel = () -> {
            cancelled.set(true);
            cancel.setEnabled(false);
            progress.setString("キャンセル中…");
        };
        cancel.addActionListener(e -> requestCancel.run());
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) { requestCancel.run(); }
        });
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.add(new JLabel("書き出し中はタブを編集・保存・終了できません。"), BorderLayout.NORTH);
        panel.add(progress, BorderLayout.CENTER);
        panel.add(cancel, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);

        SwingWorker<LayoutExport.Result, Void> worker = new SwingWorker<>() {
            @Override
            protected LayoutExport.Result doInBackground() throws IOException {
                return task.run(cancelled::get, (completed, total) -> setProgress(percent(completed, total)));
            }

            @Override
            protected void done() { dialog.dispose(); }
        };
        worker.addPropertyChangeListener(event -> {
            if ("progress".equals(event.getPropertyName())) progress.setValue((int) event.getNewValue());
        });
        worker.execute();
        dialog.setVisible(true);
        return completedResult(worker);
    }

    private static LayoutExport.Result completedResult(SwingWorker<LayoutExport.Result, Void> worker)
            throws IOException {
        try {
            return worker.get(); // done() closes the dialog only after output or cancellation cleanup.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("TSVエクスポートの結果を取得できませんでした。", interrupted);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof CancellationException cancelFailure) throw cancelFailure;
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw new IOException(cause);
        }
    }

    static int percent(long completed, long total) {
        if (completed == total) return 100;
        return Math.min(99, (int) (100.0 * completed / total));
    }
}
