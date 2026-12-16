package jp.hexcel.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import jp.hexcel.core.layout.LayoutField;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class LayoutExportOptionsTest {
    private static final List<LayoutField> FIELDS = List.of(
            new LayoutField("ID", 0, 1, LayoutField.Type.TEXT, 0, 0),
            new LayoutField("未命名 (2)", 1, 1, LayoutField.Type.HEX, 0, 0),
            new LayoutField("金額", 2, 2, LayoutField.Type.PACKED, 3, 2));

    @Test
    void allFieldsStartCheckedAndOnlyCheckedFieldsAreReturnedWithTheCharset() throws Exception {
        var options = choose(dialog -> {
            JTable table = find(dialog, JTable.class);
            JButton next = dialog.getRootPane().getDefaultButton();
            assertTrue(next.isEnabled());
            assertEquals("出力", table.getColumnName(0));
            assertEquals("金額", table.getValueAt(2, 1));
            assertEquals("3–4", table.getValueAt(2, 2));
            assertEquals("パック十進数", table.getValueAt(2, 3));
            assertTrue(components(dialog).anyMatch(c -> c instanceof JLabel l && l.getText().contains("4バイト")));
            for (int row = 0; row < FIELDS.size(); row++)
                assertEquals(true, table.getValueAt(row, 0));
            assertTrue(table.editCellAt(0, 0));
            button(dialog, "全解除").doClick(0);
            assertFalse(table.isEditing());
            assertFalse(next.isEnabled());
            next.doClick(0);
            assertTrue(dialog.isShowing());
            button(dialog, "全選択").doClick(0);
            assertTrue(next.isEnabled());
            assertTrue(table.editCellAt(1, 0));
            assertInstanceOf(JCheckBox.class, table.getEditorComponent()).doClick(0);
            assertEquals(false, table.getValueAt(1, 0));
            JComboBox<?> charset = find(dialog, JComboBox.class);
            assertEquals("UTF-8", charset.getSelectedItem());
            charset.getEditor().setItem("US-ASCII");
            next.doClick(0);
        });
        assertEquals(StandardCharsets.US_ASCII, options.charset());
        assertEquals(List.of(FIELDS.getFirst(), FIELDS.getLast()), options.fields());
    }

    @Test
    void cancellingOrEscapingDoesNotCarryOverTheSelection() throws Exception {
        assertNull(choose(dialog -> {
            button(dialog, "全解除").doClick(0);
            button(dialog, "キャンセル").doClick(0);
        }));
        assertNull(choose(dialog -> {
            var escape = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
            find(dialog, JTable.class).getActionForKeyStroke(escape).actionPerformed(null);
        }));
        var defaults = choose(dialog -> dialog.getRootPane().getDefaultButton().doClick(0));
        assertEquals(FIELDS, defaults.fields());
        assertEquals(StandardCharsets.UTF_8, defaults.charset());
    }

    @Test
    void excelLimitIncludesBothFixedColumnsWithoutTruncatingTheSelection() throws Exception {
        int width = 16_384;
        var fields = IntStream.range(0, width)
                .mapToObj(i -> new LayoutField("項目" + i, i, 1, LayoutField.Type.HEX, 0, 0)).toList();
        var options = choose(width, fields, dialog -> {
            JTable table = find(dialog, JTable.class);
            var count = components(dialog).filter(c -> c instanceof JLabel l && l.getLabelFor() == table)
                    .map(JLabel.class::cast).findFirst().orElseThrow();
            assertTrue(count.getText().contains("行種別"));
            table.setValueAt(false, 0, 0); // 16,383 data columns plus two fixed columns.
            assertTrue(count.getText().contains("Excel"));
            table.setValueAt(false, 1, 0); // Exactly 16,384 columns in total.
            assertFalse(count.getText().contains("Excel"));
            table.setValueAt(true, 1, 0);
            assertTrue(count.getText().contains("Excel"));
            dialog.getRootPane().getDefaultButton().doClick(0);
        });
        assertEquals(fields.subList(1, width), options.fields());
    }

    private static LayoutDialogs.ExportOptions choose(Consumer<JDialog> interact) throws Exception {
        return choose(4, FIELDS, interact);
    }

    private static LayoutDialogs.ExportOptions choose(int width, List<LayoutField> fields, Consumer<JDialog> interact)
            throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a desktop or Xvfb");
        var options = new FutureTask<>(() -> new SwingLayoutDialogs(null)
                .chooseExportOptions(StandardCharsets.UTF_8, width, fields));
        SwingUtilities.invokeLater(options);
        LayoutExportAppTest.edt(() -> {
            var dialog = Arrays.stream(Window.getWindows()).filter(Window::isShowing).filter(JDialog.class::isInstance)
                    .map(JDialog.class::cast).filter(d -> "TSVエクスポート".equals(d.getTitle())).findFirst().orElseThrow();
            try {
                interact.accept(dialog);
                assertFalse(dialog.isShowing());
            } finally {
                dialog.dispose();
            }
        });
        return options.get(5, TimeUnit.SECONDS);
    }

    private static JButton button(JDialog dialog, String label) {
        return components(dialog).filter(c -> c instanceof JButton b && label.equals(b.getText()))
                .map(JButton.class::cast).findFirst().orElseThrow();
    }

    private static <T extends Component> T find(JDialog dialog, Class<T> type) {
        return components(dialog).filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    private static Stream<Component> components(Component root) {
        if (!(root instanceof Container parent)) return Stream.of(root);
        return Stream.concat(Stream.of(root),
                Arrays.stream(parent.getComponents()).flatMap(LayoutExportOptionsTest::components));
    }
}
