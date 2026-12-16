package jp.hexcel.ui.grid;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.MouseEvent;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.swing.DefaultCellEditor;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.table.AbstractTableModel;
import jp.hexcel.core.edit.TextPasteException;
import jp.hexcel.core.edit.TextPasteInput;
import jp.hexcel.core.edit.TextPastePlan;
import jp.hexcel.core.edit.TextPastePlan.Tail;
import jp.hexcel.core.edit.TextPastePlan.Target;
import jp.hexcel.core.edit.TextPastePlan.Slot;

/** Edits only the temporary paste choices. The destination and data are checked by the caller. */
class TextPasteDialog {
    private static final String TITLE = "文字として貼り付け";
    private static final Option UNSET = new Option("指定してください", null);
    private static final Option BYTE = new Option("選択したバイト位置から", null);

    record Choice(TextPasteInput input, List<Slot> mapping, Tail tail) {
        Choice {
            mapping = List.copyOf(mapping);
        }

        static Choice fromByte(TextPasteInput input) { return new Choice(input, List.of(), Tail.KEEP); }
    }

    private record Option(String label, Slot field) {
        @Override
        public String toString() { return label; }
    }

    Choice choose(Component parent, String clipboard, Target target, Charset charset) {
        var form = new Form(clipboard, target, charset);
        while (JOptionPane.showConfirmDialog(parent, form.panel, TITLE, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            Choice chosen = form.choice();
            if (chosen != null) return chosen;
            error(parent, form.input == null ? "表の形式を確認してください。" : "すべての列の貼り付け先を指定してください。");
        }
        return null;
    }

    boolean confirm(Component parent, TextPastePlan plan, Choice choice, Target target, Charset charset) {
        var detail = new JTextArea(confirmationText(plan, choice, charset), 10, 46);
        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setCaretPosition(0);
        detail.getAccessibleContext().setAccessibleName("貼り付ける範囲と項目");
        return JOptionPane.showConfirmDialog(parent, new JScrollPane(detail), TITLE, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
    }

    static String confirmationText(TextPastePlan plan, Choice choice, Charset charset) {
        var preview = plan.preview();
        var message = new StringBuilder(TextPastePlan.charsetLabel(charset))
                .append("  ").append(choice.input().rowCount()).append("行 × ")
                .append(choice.input().columnCount()).append("列")
                .append("\nレコード ").append(preview.firstRecord() + 1).append("～").append(preview.lastRecord() + 1)
                .append("（空欄を除く ").append(plan.affectedRecords()).append(" 件）")
                .append("\n対象 ").append(plan.overwrittenBytes()).append(" バイト（変更 ")
                .append(plan.changedBytes()).append(" バイト）");
        if (choice.mapping().isEmpty()) {
            message.append("\nバイト位置 ").append(preview.firstByte() + 1).append("～").append(preview.lastByte() + 1);
        } else {
            message.append("\n\n貼り付け先");
            int limit = Math.min(12, choice.mapping().size());
            for (int i = 0; i < limit; i++) {
                Slot field = choice.mapping().get(i);
                message.append("\n").append(i + 1).append("列目 → ").append(field.start() + 1)
                        .append("～").append(field.end()).append(" バイト目  ").append(field.name());
            }
            if (limit < choice.mapping().size())
                message.append("\nほか ").append(choice.mapping().size() - limit).append(" 項目（割り当て画面で確認）");
            if (!preview.samples().isEmpty()) {
                message.append("\n\n項目ごとの文字表示（抜粋）");
                for (TextPastePlan.Sample sample : preview.samples())
                    message.append("\nレコード ").append(sample.record() + 1).append("、コピー元 ")
                            .append(sample.sourceColumn() + 1).append("列目: ").append(sample.rendered());
                message.append("\nグリッド上段は行全体を復号するため、混在するデータでは見え方が異なることがあります。");
            }
        }
        if (choice.tail() == Tail.SPACE)
            message.append("\n短い値の残りを半角空白（20）で埋めます。空欄は変更しません。");
        return message.toString();
    }

    void error(Component parent, String message) {
        JOptionPane.showMessageDialog(parent, message, TITLE, JOptionPane.WARNING_MESSAGE);
    }

    private static final class Form {
        private final String clipboard;
        private final List<Option> fields;
        private final JPanel panel = new JPanel(new BorderLayout(4, 6));
        private final JTable table = new JTable() {
            @Override
            public String getToolTipText(MouseEvent event) {
                int row = rowAtPoint(event.getPoint());
                int column = columnAtPoint(event.getPoint());
                return row >= 0 && column == 1 ? getValueAt(row, column).toString() : null;
            }
        };
        private final JLabel status = new JLabel();
        private final JComboBox<String> format = new JComboBox<>(new String[] { "1つの文字列", "Excelの表（TSV）" });
        private final JCheckBox pad = new JCheckBox("短い値は項目の残りを半角空白（20）で埋める");
        private final boolean allowByte;
        private TextPasteInput input;
        private MappingModel assignments = new MappingModel(0, false, () -> {
        });

        Form(String clipboard, Target target, Charset charset) {
            this.clipboard = clipboard;
            allowByte = target.columns() == 1;
            fields = target.fields().stream()
                    .filter(field -> field.text()
                            && field.end() <= target.width())
                    .filter(field -> target.columns() == 1 || field.start() >= target.firstColumn()
                            && field.end() - 1 <= target.lastColumn())
                    .map(field -> new Option((field.start() + 1) + "–" + (field.end())
                            + " バイト目: " + field.name(), field))
                    .toList();
            var heading = new JPanel(new BorderLayout());
            var settings = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
            var label = new JLabel("コピー元の形式");
            label.setLabelFor(format);
            settings.add(label);
            settings.add(format);
            settings.add(new JLabel("文字コード: " + TextPastePlan.charsetLabel(charset)));
            heading.add(settings, BorderLayout.NORTH);
            heading.add(status, BorderLayout.SOUTH);
            panel.add(heading, BorderLayout.NORTH);
            table.getAccessibleContext().setAccessibleName("コピー元の列と貼り付け先の TEXT 項目");
            table.putClientProperty("terminateEditOnFocusLost", true);
            table.setFillsViewportHeight(true);
            var scroll = new JScrollPane(table);
            scroll.setPreferredSize(new Dimension(460, 135));
            panel.add(scroll, BorderLayout.CENTER);
            panel.add(pad, BorderLayout.SOUTH);
            format.setSelectedIndex(TextPasteInput.suggestFormat(clipboard) == TextPasteInput.Format.TABLE ? 1 : 0);
            format.addActionListener(e -> refreshInput());
            refreshInput();
        }

        private void refreshInput() {
            input = null;
            String problem = null;
            try {
                input = TextPasteInput.parse(clipboard,
                        format.getSelectedIndex() == 0 ? TextPasteInput.Format.LITERAL : TextPasteInput.Format.TABLE);
            } catch (TextPasteException e) {
                problem = e.getMessage();
            }
            int count = input == null ? 0 : input.columnCount();
            assignments = new MappingModel(count, allowByte, this::reflectPadding);
            table.setModel(assignments);
            var candidates = new ArrayList<Option>();
            if (count == 1 && allowByte)
                candidates.add(BYTE);
            else
                candidates.add(UNSET);
            candidates.addAll(fields);
            var menu = new JComboBox<>(candidates.toArray(Option[]::new));
            menu.getAccessibleContext().setAccessibleName("貼り付け先のTEXT項目");
            table.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(menu));
            if (problem != null) {
                status.setText(problem);
            } else if (count > 1 && count > fields.size()) {
                status.setText("対応する TEXT 項目が足りません。レイアウトを確認してください。");
            } else {
                status.setText(input.rowCount() + "行 × " + count + "列。空欄は変更しません。");
            }
            reflectPadding();
        }

        private void reflectPadding() {
            boolean enable = Arrays.stream(assignments.options).allMatch(option -> option.field() != null)
                    && assignments.options.length > 0;
            pad.setEnabled(enable);
            if (!enable) pad.setSelected(false);
        }

        Choice choice() {
            if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return null;
            if (input == null || Arrays.asList(assignments.options).contains(UNSET)) return null;
            if (assignments.options[0] == BYTE) return Choice.fromByte(input);
            return new Choice(input, Arrays.stream(assignments.options).map(Option::field).toList(),
                    pad.isSelected() ? Tail.SPACE : Tail.KEEP);
        }
    }

    private static final class MappingModel extends AbstractTableModel {
        private final Option[] options;
        private final Runnable changed;

        MappingModel(int count, boolean allowByte, Runnable changed) {
            options = new Option[count];
            Arrays.fill(options, count == 1 && allowByte ? BYTE : UNSET);
            this.changed = changed;
        }

        @Override
        public int getRowCount() { return options.length; }

        @Override
        public int getColumnCount() { return 2; }

        @Override
        public String getColumnName(int column) { return column == 0 ? "コピー元" : "貼り付け先"; }

        @Override
        public Object getValueAt(int row, int column) { return column == 0 ? (row + 1) + "列目" : options[row]; }

        @Override
        public boolean isCellEditable(int row, int column) { return column == 1; }

        @Override
        public void setValueAt(Object value, int row, int column) {
            if (column == 1 && value instanceof Option option) {
                options[row] = option;
                fireTableCellUpdated(row, column);
                changed.run();
            }
        }
    }
}
