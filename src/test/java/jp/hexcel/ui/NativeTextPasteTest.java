package jp.hexcel.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.AWTEventListener;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.junit.jupiter.api.Test;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutField.Type;
import jp.hexcel.ui.grid.HexGrid;
import jp.hexcel.ui.grid.PasteMode;

class NativeTextPasteTest {
    private static final Charset MS932 = Charset.forName("MS932");
    private static final String CHAR_PASTE = "文字として貼り付け…";

    @Test
    void realMenuAndDialogRespectMappedMs932FieldsAndCancelThenPadAsOneEdit() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a desktop or Xvfb");
        byte[] original = original();
        byte[] expected = original.clone();
        Arrays.fill(expected, 1, 7, (byte) 0x20);
        expected[1] = 'A';
        put(expected, 8, "日本");
        Arrays.fill(expected, 17, 23, (byte) 0x20);
        put(expected, 17, "佐藤");
        try (var window = new NativeWindow(original)) {
            SwingUtilities.invokeAndWait(() -> {
                var app = window.app;
                app.grid().controls().setNamedRanges(List.of(
                        new LayoutField("保護HEX", 0, 1, Type.HEX, 0, 0),
                        new LayoutField("項目", 1, 6, Type.TEXT, 0, 0),
                        new LayoutField("項目", 8, 4, Type.TEXT, 0, 0),
                        new LayoutField("保護PACKED", 12, 2, Type.PACKED, 3, 0)));
                app.grid().changeSelection(0, 1, false, false);
                window.clipboard.setContents(new StringSelection("A\t日本\r\n佐藤\t\r\n"), null);
                chooseMapping(window, false);
                assertArrayEquals(original, snapshot(app.session()));
                assertEquals(0L, app.session().revision());
                assertFalse(app.session().dirty());

                chooseMapping(window, true);
                assertEquals(PasteMode.HEX, app.grid().pasteMode(), "the one-shot action must not switch modes");
                assertArrayEquals(expected, snapshot(app.session()));
                assertEquals(1L, app.session().revision());
                app.menuItem("元に戻す").doClick(0);
                assertArrayEquals(original, snapshot(app.session()));
                assertFalse(app.session().dirty());
                assertEquals(-1L, app.session().undo(), "the entire paste is a single command");
                app.menuItem("やり直す").doClick(0);
                assertArrayEquals(expected, snapshot(app.session()));
                assertEquals(-1L, app.session().redo());
            });
        }
    }

    @Test
    void keyboardPasteUsesActiveModeButSearchKeepsNativeTextPasteAndPreviewOffResets() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a desktop or Xvfb");
        byte[] original = original();
        try (var window = new NativeWindow(original)) {
            var app = window.app;
            SwingUtilities.invokeAndWait(() -> {
                button(window.frame, "文字").doClick(0);
                assertEquals(PasteMode.TEXT, app.grid().pasteMode());
                app.grid().changeSelection(0, 2, false, false);
                window.clipboard.setContents(new StringSelection("AB"), null);
            });
            var robot = new Robot();
            withFocus(app.grid(), () -> clickCell(robot, app.grid(), 0, 2));
            nativePaste(robot);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals('A', app.session().get(2));
                assertEquals('B', app.session().get(3));

                app.grid().changeSelection(0, 4, false, false);
                pressBinding(app.grid(), InputEvent.META_DOWN_MASK);
                assertEquals('A', app.session().get(4));
                assertEquals('B', app.session().get(5));

                app.grid().changeSelection(0, 6, false, false);
                app.menuItem("HEXとして貼り付け").doClick(0);
                assertEquals(0xAB, Byte.toUnsignedInt(app.session().get(6)));
                assertEquals(PasteMode.TEXT, app.grid().pasteMode());
            });

            JTextField[] search = new JTextField[1];
            SwingUtilities.invokeAndWait(() -> {
                JLabel label = find(window.frame, JLabel.class, l -> "検索".equals(l.getText()));
                assertNotNull(label);
                search[0] = (JTextField) label.getLabelFor();
            });
            withFocus(search[0], () -> SwingUtilities.invokeAndWait(
                    () -> app.menuItem("検索欄へ移動").doClick(0)));
            nativePaste(robot);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("AB", search[0].getText());
                assertEquals(3L, app.session().revision(), "search paste must not edit document bytes");
                byte[] expected = original.clone();
                put(expected, 2, "ABAB");
                expected[6] = (byte) 0xAB;
                assertArrayEquals(expected, snapshot(app.session()));

                var preview = button(window.frame, "文字プレビュー");
                preview.doClick(0);
                assertEquals(PasteMode.HEX, app.grid().pasteMode());
                assertFalse(button(window.frame, "文字").isEnabled());
                JMenuItem item = app.menuItem(CHAR_PASTE);
                openEditMenu(item);
                assertFalse(item.isEnabled());
                closeEditMenu(item);

                preview.doClick(0);
                assertTrue(button(window.frame, "文字").isEnabled());
                assertEquals(PasteMode.HEX, app.grid().pasteMode());
            });
        }
    }

    private static void chooseMapping(NativeWindow window, boolean accept) {
        var dialogues = new PasteDialogDriver(window.frame, accept);
        var toolkit = Toolkit.getDefaultToolkit();
        var watchdog = new Timer(5_000, e -> dialogues.timeout());
        watchdog.setRepeats(false);
        toolkit.addAWTEventListener(dialogues, AWTEvent.WINDOW_EVENT_MASK);
        watchdog.start();
        try {
            JMenuItem item = window.app.menuItem(CHAR_PASTE);
            openEditMenu(item);
            assertTrue(item.isEnabled());
            closeEditMenu(item);
            item.doClick(0);
        } finally {
            watchdog.stop();
            toolkit.removeAWTEventListener(dialogues);
        }
        if (dialogues.failure != null) throw new AssertionError("Unexpected text paste dialog", dialogues.failure);
        assertEquals(2, dialogues.stage, "mapping and confirmation dialogs both opened");
    }

    private static void openEditMenu(JMenuItem item) {
        ((JMenu) ((JPopupMenu) item.getParent()).getInvoker()).setSelected(true);
    }

    private static void closeEditMenu(JMenuItem item) {
        ((JMenu) ((JPopupMenu) item.getParent()).getInvoker()).setSelected(false);
    }

    private static void nativePaste(Robot robot) {
        int modifier = MainWindowKeys.menuShortcutMask() == InputEvent.META_DOWN_MASK
                ? KeyEvent.VK_META
                : KeyEvent.VK_CONTROL;
        robot.keyPress(modifier);
        robot.keyPress(KeyEvent.VK_V);
        robot.keyRelease(KeyEvent.VK_V);
        robot.keyRelease(modifier);
        robot.waitForIdle();
    }

    private static void pressBinding(HexGrid grid, int modifier) {
        KeyStroke stroke = KeyStroke.getKeyStroke(KeyEvent.VK_V, modifier);
        Object key = grid.getInputMap().get(stroke);
        assertNotNull(key, "paste is discoverable from the grid InputMap");
        var action = grid.getActionMap().get(key);
        assertNotNull(action);
        action.actionPerformed(new ActionEvent(grid, ActionEvent.ACTION_PERFORMED, "test paste"));
    }

    private static void clickCell(Robot robot, HexGrid grid, int row, int column) throws Exception {
        Point[] location = new Point[1];
        SwingUtilities.invokeAndWait(() -> {
            location[0] = grid.getLocationOnScreen();
            var cell = grid.getCellRect(row, column, true);
            location[0].translate(cell.x + cell.width / 2, cell.y + cell.height / 2);
        });
        robot.mouseMove(location[0].x, location[0].y);
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
        robot.waitForIdle();
    }

    private static void withFocus(Component component, CheckedRunnable focus) throws Exception {
        var received = new CountDownLatch(1);
        var listener = new java.awt.event.FocusAdapter() {
            @Override
            public void focusGained(java.awt.event.FocusEvent event) { received.countDown(); }
        };
        SwingUtilities.invokeAndWait(() -> {
            component.addFocusListener(listener);
            if (component.isFocusOwner()) received.countDown();
        });
        try {
            focus.run();
            assertTrue(received.await(5, TimeUnit.SECONDS),
                    component.getClass().getSimpleName() + " did not get focus");
            SwingUtilities.invokeAndWait(() -> assertTrue(component.isFocusOwner()));
        } finally {
            SwingUtilities.invokeAndWait(() -> component.removeFocusListener(listener));
        }
    }

    private static byte[] original() {
        var bytes = new byte[32];
        Arrays.fill(bytes, (byte) '.');
        bytes[0] = (byte) 0x81;
        bytes[1] = 0;
        put(bytes, 2, "日本");
        put(bytes, 24, "WXYZ");
        bytes[12] = 0x12;
        bytes[13] = 0x3C;
        return bytes;
    }

    private static byte[] snapshot(EditSession session) {
        byte[] bytes = new byte[(int) session.size()];
        for (int i = 0; i < bytes.length; i++)
            bytes[i] = session.get(i);
        return bytes;
    }

    private static void put(byte[] target, int index, String text) {
        byte[] source = text.getBytes(MS932);
        System.arraycopy(source, 0, target, index, source.length);
    }

    private static JToggleButton button(JFrame frame, String label) {
        JToggleButton button = find(frame, JToggleButton.class, t -> label.equals(t.getText()));
        assertNotNull(button, label);
        return button;
    }

    private static <T extends Component> T find(Component root, Class<T> type,
            java.util.function.Predicate<T> filter) {
        if (type.isInstance(root) && filter.test(type.cast(root))) return type.cast(root);
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                T found = find(child, type, filter);
                if (found != null) return found;
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface CheckedRunnable {
        void run() throws Exception;
    }

    private static final class NativeWindow implements AutoCloseable {
        private final Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        private JFrame frame;
        private MainWindowFixture app;

        NativeWindow(byte[] initial) throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                frame = new JFrame("Hexcel native paste test");
                app = new MainWindowFixture(frame, new SwingAppDialogs(frame), clipboard);
                app.openSource(ByteSource.of(initial), null, "synthetic");
                app.applyWidthText("16");
                app.applyCharset("MS932");
                frame.setSize(1060, 440);
                frame.setVisible(true);
            });
        }

        @Override
        public void close() throws Exception {
            SwingUtilities.invokeAndWait(() -> frame.dispose());
            app.session().close();
        }
    }

    private static final class PasteDialogDriver implements AWTEventListener {
        private final JFrame owner;
        private final boolean accept;
        private int stage;
        private Throwable failure;

        PasteDialogDriver(JFrame owner, boolean accept) {
            this.owner = owner;
            this.accept = accept;
        }

        @Override
        public void eventDispatched(AWTEvent event) {
            if (!(event instanceof WindowEvent windowEvent) || event.getID() != WindowEvent.WINDOW_OPENED
                    || !(windowEvent.getWindow() instanceof javax.swing.JDialog dialog)
                    || dialog.getOwner() != owner)
                return;
            var pane = find(dialog, JOptionPane.class, x -> true);
            if (pane == null) return;
            int result = JOptionPane.CANCEL_OPTION;
            try {
                if (stage == 0) {
                    mapAndPad(dialog);
                    result = JOptionPane.OK_OPTION;
                } else if (stage == 1) {
                    inspect(dialog);
                    result = accept ? JOptionPane.OK_OPTION : JOptionPane.CANCEL_OPTION;
                } else {
                    throw new AssertionError("unexpected extra dialog");
                }
                stage++;
            } catch (Throwable error) {
                failure = error;
            } finally {
                pane.setValue(result);
            }
        }

        void timeout() {
            failure = new AssertionError("Text paste dialog did not finish");
            for (Window child : owner.getOwnedWindows())
                if (child.isShowing()) child.dispose();
        }

        private static void mapAndPad(Container dialog) {
            JTable table = find(dialog, JTable.class, x -> true);
            assertNotNull(table);
            assertEquals(2, table.getRowCount());
            for (int row = 0; row < 2; row++) {
                assertTrue(table.editCellAt(row, 1));
                var combo = (JComboBox<?>) table.getEditorComponent();
                assertEquals(3, combo.getItemCount(), "no HEX or PACKED target options");
                assertTrue(combo.getItemAt(row + 1).toString().contains(row == 0 ? "2–7" : "9–12"));
                combo.setSelectedIndex(row + 1);
                if (table.isEditing()) assertTrue(table.getCellEditor().stopCellEditing());
            }
            JCheckBox pad = find(dialog, JCheckBox.class, c -> c.getText().contains("半角空白"));
            assertNotNull(pad);
            assertTrue(pad.isEnabled());
            assertFalse(pad.isSelected());
            pad.doClick(0);
        }

        private static void inspect(Container dialog) {
            JTextArea summary = find(dialog, JTextArea.class, x -> true);
            assertNotNull(summary);
            for (String expected : List.of("MS932", "レコード 1～2", "2～7 バイト目  項目",
                    "9～12 バイト目  項目", "日本", "佐藤", "半角空白"))
                assertTrue(summary.getText().contains(expected), expected);
        }
    }
}
