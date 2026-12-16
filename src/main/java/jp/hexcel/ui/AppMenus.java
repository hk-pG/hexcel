package jp.hexcel.ui;

import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.swing.*;

/** Builds the menu bar and updates menu state. */
final class AppMenus {
    private final JMenuBar bar = new JMenuBar();
    private final List<JMenuItem> documentActions = new ArrayList<>();
    private final JMenuItem deleteRecordItem = new MainWindowKeys.RowShortcutMenuItem("レコードを削除");
    private final JMenuItem editRange = new JMenuItem("選択範囲に名前を付ける・編集…");
    private final JMenuItem removeRange = new JMenuItem("範囲名を解除…");
    private final JRadioButtonMenuItem lightTheme = new JRadioButtonMenuItem("ライト", true);
    private final JRadioButtonMenuItem darkTheme = new JRadioButtonMenuItem("ダーク");

    JMenuBar getBar() { return bar; }

    void addFileMenu(Runnable open, Runnable save, Runnable saveAs, Runnable close) {
        JMenu file = new JMenu("ファイル");
        int shortcut = MainWindowKeys.menuShortcutMask();
        action(file, "開く…", KeyEvent.VK_O, shortcut, open, false);
        action(file, "上書き保存", KeyEvent.VK_S, shortcut, save, true);
        action(file, "別名保存…", KeyEvent.VK_S, shortcut | InputEvent.SHIFT_DOWN_MASK, saveAs, true);
        file.addSeparator();
        action(file, "閉じる", KeyEvent.VK_W, shortcut, close, true);
        bar.add(file);
    }

    void addEditMenu(JTabbedPane tabs, Runnable undo, Runnable redo, Runnable copy, Runnable paste,
            Runnable pasteHex, Runnable pasteText, BooleanSupplier textPasteEnabled,
            Runnable focusSearch, Runnable insert, Runnable delete, Runnable refreshActions) {
        JMenu edit = new JMenu("編集");
        int shortcut = MainWindowKeys.menuShortcutMask();
        action(edit, "元に戻す", KeyEvent.VK_Z, shortcut, undo, true);
        action(edit, "やり直す", KeyEvent.VK_Z, shortcut | InputEvent.SHIFT_DOWN_MASK, redo, true);
        action(edit, "コピー", KeyEvent.VK_C, shortcut, copy, true);
        JMenuItem pasteItem = edit.add(new MainWindowKeys.GridShortcutMenuItem("貼り付け"));
        pasteItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_V, shortcut));
        pasteItem.addActionListener(e -> paste.run());
        documentActions.add(pasteItem);
        JMenuItem pasteHexItem = edit.add("HEXとして貼り付け");
        pasteHexItem.addActionListener(e -> pasteHex.run());
        documentActions.add(pasteHexItem);
        JMenuItem pasteTextItem = edit.add("文字として貼り付け…");
        pasteTextItem.setEnabled(false);
        pasteTextItem.addActionListener(e -> pasteText.run());
        action(edit, "検索欄へ移動", KeyEvent.VK_F, shortcut, focusSearch, true);
        JMenuItem insertRow = edit.add(new MainWindowKeys.RowShortcutMenuItem("行を挿入"));
        insertRow.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, shortcut | InputEvent.SHIFT_DOWN_MASK));
        insertRow.addActionListener(e -> insert.run());
        documentActions.add(insertRow);
        edit.add(deleteRecordItem);
        deleteRecordItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, shortcut));
        deleteRecordItem.addActionListener(e -> delete.run());
        documentActions.add(deleteRecordItem);
        MainWindowKeys.bindRowShortcuts(tabs, insertRow, deleteRecordItem);
        // Re-evaluate enablement when the menu opens; selection may have changed
        edit.addMenuListener(new javax.swing.event.MenuListener() {
            public void menuSelected(javax.swing.event.MenuEvent e) {
                refreshActions.run();
                pasteTextItem.setEnabled(textPasteEnabled.getAsBoolean());
            }

            public void menuDeselected(javax.swing.event.MenuEvent e) {}

            public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
        bar.add(edit);
    }

    void addLayoutMenu(Runnable save, Runnable apply, NamedRangeActions ranges, Runnable editFields, Runnable export) {
        JMenu layout = new JMenu("レイアウト");
        JMenuItem saveLayout = layout.add("レイアウトを保存");
        saveLayout.addActionListener(e -> save.run());
        documentActions.add(saveLayout);
        JMenuItem savedLayouts = layout.add("保存済みレイアウト");
        savedLayouts.addActionListener(e -> apply.run());
        documentActions.add(savedLayouts);
        layout.addSeparator();
        layout.add(editRange);
        editRange.addActionListener(e -> ranges.editSelected());
        layout.add(removeRange);
        removeRange.addActionListener(e -> ranges.removeSelected());
        JMenuItem fields = layout.add("項目を編集…");
        fields.addActionListener(e -> editFields.run());
        documentActions.add(fields);
        JMenuItem exportItem = layout.add("TSVにエクスポート…");
        exportItem.addActionListener(e -> export.run());
        documentActions.add(exportItem);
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
        editRange.setEnabled(hasSelection);
        removeRange.setEnabled(hasSelection);
    }

    private void action(JMenu menu, String label, int key, int modifier, Runnable run, boolean needsDocument) {
        JMenuItem item = menu.add(label);
        item.setAccelerator(KeyStroke.getKeyStroke(key, modifier));
        item.addActionListener(e -> run.run());
        if (needsDocument) documentActions.add(item);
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
