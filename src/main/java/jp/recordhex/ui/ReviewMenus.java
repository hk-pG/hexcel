package jp.recordhex.ui;

import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javax.swing.*;

/** Owns menu items, accelerators and window key bindings. */
final class ReviewMenus {
    private final JTabbedPane tabs;
    private final JMenuBar bar = new JMenuBar();
    private final List<JMenuItem> documentActions = new ArrayList<>();
    private final JMenuItem deleteRecordItem = new RowShortcutMenuItem("レコードを削除");
    private final JRadioButtonMenuItem lightTheme = new JRadioButtonMenuItem("ライト", true);
    private final JRadioButtonMenuItem darkTheme = new JRadioButtonMenuItem("ダーク");

    ReviewMenus(JTabbedPane tabs) {
        this.tabs = tabs;
    }

    JMenuBar getBar() { return bar; }

    void addFileMenu(Runnable open, Runnable save, Runnable saveAs, Runnable close) {
        JMenu file = new JMenu("ファイル");
        int shortcut = menuShortcutMask();
        action(file, "開く…", KeyEvent.VK_O, shortcut, open, false);
        action(file, "上書き保存", KeyEvent.VK_S, shortcut, save, true);
        action(file, "別名保存…", KeyEvent.VK_S, shortcut | InputEvent.SHIFT_DOWN_MASK, saveAs, true);
        file.addSeparator();
        action(file, "閉じる", KeyEvent.VK_W, shortcut, close, true);
        bar.add(file);
    }

    void addEditMenu(Runnable undo, Runnable redo, Runnable copy, Runnable paste, Runnable focusSearch,
            Runnable insert, Runnable delete, Runnable refreshActions) {
        JMenu edit = new JMenu("編集");
        int shortcut = menuShortcutMask();
        action(edit, "元に戻す", KeyEvent.VK_Z, shortcut, undo, true);
        action(edit, "やり直す", KeyEvent.VK_Z, shortcut | InputEvent.SHIFT_DOWN_MASK, redo, true);
        action(edit, "コピー", KeyEvent.VK_C, shortcut, copy, true);
        action(edit, "貼り付け", KeyEvent.VK_V, shortcut, paste, true);
        action(edit, "検索欄へ移動", KeyEvent.VK_F, shortcut, focusSearch, true);
        JMenuItem insertRow = edit.add(new RowShortcutMenuItem("行を挿入"));
        insertRow.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, shortcut | InputEvent.SHIFT_DOWN_MASK));
        insertRow.addActionListener(e -> insert.run());
        documentActions.add(insertRow);
        edit.add(deleteRecordItem);
        deleteRecordItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, shortcut));
        deleteRecordItem.addActionListener(e -> delete.run());
        documentActions.add(deleteRecordItem);
        bindRowShortcuts(insertRow, deleteRecordItem);
        // Re-evaluate enablement when the menu opens; selection may have changed
        edit.addMenuListener(new javax.swing.event.MenuListener() {
            public void menuSelected(javax.swing.event.MenuEvent e) { refreshActions.run(); }

            public void menuDeselected(javax.swing.event.MenuEvent e) {}

            public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
        bar.add(edit);
    }

    void addLayoutMenu(Runnable save, Runnable apply) {
        JMenu layout = new JMenu("レイアウト");
        JMenuItem saveLayout = layout.add("レイアウトを保存");
        saveLayout.addActionListener(e -> save.run());
        documentActions.add(saveLayout);
        JMenuItem savedLayouts = layout.add("保存済みレイアウト");
        savedLayouts.addActionListener(e -> apply.run());
        documentActions.add(savedLayouts);
        bar.add(layout);
    }

    void addViewMenu(Consumer<AppTheme> switchTheme, Runnable openGridDisplay) {
        JMenu view = new JMenu("表示");
        JMenu themes = new JMenu("テーマ");
        ButtonGroup group = new ButtonGroup();
        group.add(lightTheme);
        group.add(darkTheme);
        themes.add(lightTheme);
        themes.add(darkTheme);
        lightTheme.addActionListener(e -> switchTheme.accept(AppTheme.LIGHT));
        darkTheme.addActionListener(e -> switchTheme.accept(AppTheme.DARK));
        view.add(themes);
        view.addSeparator();
        view.add("グリッド表示設定…").addActionListener(e -> openGridDisplay.run());
        bar.add(view);
    }

    void selectTheme(AppTheme theme) {
        lightTheme.setSelected(theme == AppTheme.LIGHT);
        darkTheme.setSelected(theme == AppTheme.DARK);
    }

    void updateActions(boolean hasDocument, boolean hasSelection) {
        for (JMenuItem item : documentActions)
            item.setEnabled(hasDocument);
        deleteRecordItem.setEnabled(hasSelection);
    }

    private void action(JMenu menu, String label, int key, int modifier, Runnable run, boolean needsDocument) {
        JMenuItem item = menu.add(label);
        item.setAccelerator(KeyStroke.getKeyStroke(key, modifier));
        item.addActionListener(e -> run.run());
        if (needsDocument) documentActions.add(item);
    }

    /** Menu accelerators must defer to search, width and column-name text editors. */
    static final class RowShortcutMenuItem extends JMenuItem {
        RowShortcutMenuItem(String label) { super(label); }

        @Override
        protected boolean processKeyBinding(KeyStroke key, KeyEvent event, int condition, boolean pressed) {
            return !textHasFocus() && super.processKeyBinding(key, event, condition, pressed);
        }
    }

    private static boolean textHasFocus() {
        return KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .getFocusOwner() instanceof javax.swing.text.JTextComponent;
    }

    private void bindRowShortcuts(JMenuItem insert, JMenuItem delete) {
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
    void bindWindowKeys(IntConsumer cycle, Runnable findNext, Runnable findPrevious, Runnable escape) {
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

    JMenuItem menuItem(String label) {
        for (int i = 0; i < bar.getMenuCount(); i++) {
            JMenuItem found = findMenuItem(bar.getMenu(i), label);
            if (found != null) return found;
        }
        throw new IllegalArgumentException(label);
    }

    private static JMenuItem findMenuItem(JMenu menu, String label) {
        for (int j = 0; j < menu.getItemCount(); j++) {
            JMenuItem item = menu.getItem(j);
            if (item != null && label.equals(item.getText())) return item;
            if (item instanceof JMenu child) {
                JMenuItem found = findMenuItem(child, label);
                if (found != null) return found;
            }
        }
        return null;
    }
}
