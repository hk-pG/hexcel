package jp.hexcel.ui;

import java.awt.*;
import java.awt.event.*;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntConsumer;
import javax.swing.*;

/** Registers window and tab shortcuts and gives text editors priority over row shortcuts. */
final class MainWindowKeys {
    private MainWindowKeys() {}

    /** Menu accelerators must defer to search, width and column-name text editors. */
    static class GridShortcutMenuItem extends JMenuItem {
        GridShortcutMenuItem(String label) { super(label); }

        @Override
        protected boolean processKeyBinding(KeyStroke key, KeyEvent event, int condition, boolean pressed) {
            return !textHasFocus() && super.processKeyBinding(key, event, condition, pressed);
        }
    }

    static final class RowShortcutMenuItem extends GridShortcutMenuItem {
        RowShortcutMenuItem(String label) { super(label); }
    }

    private static boolean textHasFocus() {
        return KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .getFocusOwner() instanceof javax.swing.text.JTextComponent;
    }

    static void bindRowShortcuts(JTabbedPane tabs, JMenuItem insert, JMenuItem delete) {
        InputMap map = tabs.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actions = tabs.getActionMap();
        // Control remains available on macOS alongside the toolkit's Command modifier.
        for (int modifier : new int[] { InputEvent.CTRL_DOWN_MASK, menuShortcutMask() }) {
            bindRowShortcut(map, actions, insert, "insert-record", KeyEvent.VK_EQUALS,
                    modifier | InputEvent.SHIFT_DOWN_MASK);
            for (int key : new int[] { KeyEvent.VK_ADD, KeyEvent.VK_PLUS, KeyEvent.VK_SEMICOLON }) {
                bindRowShortcut(map, actions, insert, "insert-record", key, modifier);
                bindRowShortcut(map, actions, insert, "insert-record", key, modifier | InputEvent.SHIFT_DOWN_MASK);
            }
            for (int key : new int[] { KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT }) {
                bindRowShortcut(map, actions, delete, "delete-record", key, modifier);
            }
        }
    }

    private static void bindRowShortcut(InputMap map, ActionMap actions, JMenuItem item,
            String name, int key, int modifiers) {
        map.put(KeyStroke.getKeyStroke(key, modifiers), name);
        actions.put(name, new AbstractAction() {
            @Override
            public boolean isEnabled() { return item.isEnabled() && !textHasFocus(); }

            @Override
            public void actionPerformed(ActionEvent e) {
                if (isEnabled()) item.doClick(0);
            }
        });
    }

    /**
     * Ctrl+Tab moves to the right and Ctrl+Shift+Tab to the left, in display order, wrapping
     * at the ends. F3 and Esc follow the visible tab so a hidden tab does not consume them.
     */
    static void bindWindowKeys(JTabbedPane tabs, IntConsumer cycle, Runnable findNext, Runnable findPrevious,
            Runnable escape) {
        InputMap window = tabs.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        InputMap inside = tabs.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        ActionMap actions = tabs.getActionMap();
        KeyStroke next = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK);
        KeyStroke previous = KeyStroke.getKeyStroke(KeyEvent.VK_TAB,
                InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);
        bind(window, actions, next, "next-tab", () -> cycle.accept(1));
        bind(window, actions, previous, "previous-tab", () -> cycle.accept(-1));
        // A focused grid is inside the tab. Its JTable traversal keys are cleared, then this map
        // receives Ctrl+Tab. The window map still covers the search field, which is not a descendant.
        inside.put(next, "next-tab");
        inside.put(previous, "previous-tab");
        bind(window, actions, KeyStroke.getKeyStroke("F3"), "find-next", findNext);
        bind(window, actions, KeyStroke.getKeyStroke("shift F3"), "find-previous", findPrevious);
        bind(window, actions, KeyStroke.getKeyStroke("ESCAPE"), "escape-tab", escape);
        reserveCtrlTab(tabs);
    }

    private static void bind(InputMap map, ActionMap actions, KeyStroke key, String name, Runnable run) {
        map.put(key, name);
        actions.put(name, new AbstractAction() {
            public void actionPerformed(ActionEvent e) { run.run(); }
        });
    }

    /** Keeps Ctrl+Tab for tab order. Plain Tab still moves focus. */
    static void reserveCtrlTab(Component component) {
        removeTraversal(component, KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,
                AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK));
        removeTraversal(component, KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS,
                AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
    }

    private static void removeTraversal(Component component, int id, AWTKeyStroke key) {
        Set<AWTKeyStroke> keys = new HashSet<>(component.getFocusTraversalKeys(id));
        keys.remove(key);
        component.setFocusTraversalKeys(id, keys);
    }

    /**
     * The menu shortcut reported by the toolkit. A headless run has no toolkit shortcut, so the
     * platform default is used: Command on macOS, Control elsewhere.
     */
    static int menuShortcutMask() {
        try {
            return Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        } catch (HeadlessException ex) {
            String os = System.getProperty("os.name", "");
            return os.regionMatches(true, 0, "Mac", 0, 3) ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
        }
    }
}
