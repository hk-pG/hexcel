package jp.hexcel.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutField.Type;

/** Edits a private draft; cancellation never mutates the tab's applied layout. */
final class ExportFieldEditor {
    private ExportFieldEditor() {}

    static List<LayoutField> show(Component parent, int width, List<LayoutField> fields,
            LayoutDialogs.FieldDefaults defaults) {
        var draft = new ArrayList<>(fields);
        var rows = new DefaultListModel<String>();
        var list = new JList<>(rows);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setVisibleRowCount(8);
        list.setPrototypeCellValue("00000–00000  項目名                     パック十進数（5桁／小数2）");
        Runnable refill = () -> {
            rows.clear();
            draft.forEach(field -> rows.addElement(description(field)));
        };
        refill.run();
        JButton add = new JButton("追加…");
        JButton edit = new JButton("編集…");
        JButton remove = new JButton("削除");
        edit.setEnabled(false);
        remove.setEnabled(false);
        list.addListSelectionListener(e -> {
            edit.setEnabled(list.getSelectedIndex() >= 0);
            remove.setEnabled(edit.isEnabled());
        });
        add.addActionListener(e -> {
            LayoutField field = editOne(list, width, null, defaults, List.of());
            if (field != null) {
                draft.add(field);
                refill.run();
                list.setSelectedIndex(draft.size() - 1);
            }
        });
        edit.addActionListener(e -> {
            int index = list.getSelectedIndex();
            if (index < 0) return;
            LayoutField field = editOne(list, width, draft.get(index), defaults, List.of());
            if (field != null) {
                draft.set(index, field);
                refill.run();
                list.setSelectedIndex(index);
            }
        });
        remove.addActionListener(e -> {
            int index = list.getSelectedIndex();
            if (index < 0) return;
            draft.remove(index);
            refill.run();
            list.setSelectedIndex(Math.min(index, draft.size() - 1));
        });
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.add(new JLabel("レコード長 " + width + " バイト。再利用するには、確定後にレイアウトを保存してください。"),
                BorderLayout.NORTH);
        panel.add(new JScrollPane(list), BorderLayout.CENTER);
        JPanel buttons = new JPanel();
        buttons.add(add);
        buttons.add(edit);
        buttons.add(remove);
        panel.add(buttons, BorderLayout.SOUTH);
        while (JOptionPane.showConfirmDialog(parent, panel, "項目を編集",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                return LayoutField.validateRanges(width, draft);
            } catch (IllegalArgumentException invalid) {
                showError(parent, invalid.getMessage());
            }
        }
        return null;
    }

    static LayoutField editOne(Component parent, int width, LayoutField current,
            LayoutDialogs.FieldDefaults defaults, List<LayoutField> others) {
        FieldValues values = FieldValues.from(current, defaults);
        JTextField name = new JTextField(values.name(), 16);
        JTextField start = number(values.start());
        JTextField length = number(values.length());
        JTextField digits = number(values.digits());
        JTextField scale = number(values.scale());
        JComboBox<Kind> type = new JComboBox<>(Kind.values());
        type.setSelectedItem(values.kind());
        Runnable enablePacked = () -> {
            boolean packed = type.getSelectedItem() == Kind.PACKED;
            digits.setEnabled(packed);
            scale.setEnabled(packed);
        };
        type.addActionListener(e -> enablePacked.run());
        enablePacked.run();
        JPanel form = new JPanel(new GridLayout(0, 2, 4, 4));
        row(form, "項目名", name);
        row(form, "開始列（1始まり）", start);
        row(form, "バイト長", length);
        row(form, "型", type);
        row(form, "桁数", digits);
        row(form, "小数桁数", scale);
        while (JOptionPane.showConfirmDialog(parent, form, "範囲名を編集",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                LayoutField item = readField(name, start, length, digits, scale, (Kind) type.getSelectedItem());
                var ranges = new ArrayList<>(others);
                ranges.add(item);
                LayoutField.validateRanges(width, ranges);
                return item;
            } catch (NumberFormatException invalid) {
                showError(parent, "開始列・バイト長・桁数・小数桁数には整数を指定してください。");
            } catch (IllegalArgumentException invalid) {
                showError(parent, invalid.getMessage());
            }
        }
        return null;
    }

    private static LayoutField readField(JTextField name, JTextField start, JTextField length,
            JTextField digits, JTextField scale, Kind selected) {
        int first = parse(start);
        if (first < 1) throw new IllegalArgumentException("開始列は1以上を指定してください。");
        boolean packed = selected == Kind.PACKED;
        return new LayoutField(name.getText().strip(), first - 1, parse(length),
                Type.valueOf(selected.name()), packed ? parse(digits) : 0, packed ? parse(scale) : 0);
    }

    private record FieldValues(String name, int start, int length, Kind kind, int digits, int scale) {
        static FieldValues from(LayoutField current, LayoutDialogs.FieldDefaults defaults) {
            if (current == null)
                return new FieldValues(defaults.name(), defaults.start() + 1, defaults.length(), Kind.TEXT, 3, 0);
            Kind kind = Kind.valueOf(current.type().name());
            return new FieldValues(current.name(), current.start() + 1, current.length(), kind,
                    kind == Kind.PACKED ? current.digits() : 3, current.scale());
        }
    }

    private static JTextField number(int value) { return new JTextField(Integer.toString(value), 6); }

    private static int parse(JTextField field) { return Integer.parseInt(field.getText().strip()); }

    private static void row(JPanel form, String label, Component field) {
        JLabel heading = new JLabel(label);
        heading.setLabelFor(field);
        form.add(heading);
        form.add(field);
    }

    private static String description(LayoutField field) {
        return (field.start() + 1) + "–" + ((long) field.start() + field.length()) + "  " + field.name() + "  "
                + Kind.valueOf(field.type().name()) + (field.type() == Type.PACKED
                        ? "（" + field.digits() + "桁／小数" + field.scale() + "）"
                        : "");
    }

    private static void showError(Component parent, String message) {
        JOptionPane.showMessageDialog(parent, message, "項目を確認", JOptionPane.ERROR_MESSAGE);
    }

    private enum Kind {
        TEXT("文字"), PACKED("パック十進数"), HEX("Hexのみ");

        private final String label;

        Kind(String label) { this.label = label; }

        @Override
        public String toString() { return label; }
    }
}
