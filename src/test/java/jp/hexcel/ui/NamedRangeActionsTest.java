package jp.hexcel.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.core.layout.SavedLayout;
import jp.hexcel.ui.grid.GridTestAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static jp.hexcel.core.layout.LayoutField.Type.*;
import static jp.hexcel.ui.LayoutExportAppTest.app;
import static jp.hexcel.ui.LayoutExportAppTest.edt;
import static org.junit.jupiter.api.Assertions.*;

class NamedRangeActionsTest {
    private static final String EDIT = "選択範囲に名前を付ける・編集…";
    private static final String REMOVE = "範囲名を解除…";
    @TempDir
    Path dir;

    private static class Dialogs extends LayoutExportAppTest.Dialogs {
        LayoutField current;
        LayoutField replacement;
        int edits;
        int confirmations;
        boolean confirmed;
        String error;

        @Override
        public LayoutField editRange(int width, LayoutField item, FieldDefaults seed, List<LayoutField> others) {
            current = item;
            defaults = seed;
            edits++;
            return replacement;
        }

        @Override
        public boolean confirmRemoveRange(LayoutField item) {
            current = item;
            confirmations++;
            return confirmed;
        }

        @Override
        public void error(String title, String message) {
            super.error(title, message);
            error = message;
        }
    }

    private static void select(MainWindowFixture app, int first, int last) {
        app.grid().setRowSelectionInterval(0, 0);
        app.grid().setColumnSelectionInterval(first, last);
    }

    @Test
    void selectionAndHeaderShareOneDefinitionWithoutChangingBytesOrHistory() throws Exception {
        var source = Files.writeString(dir.resolve("orders.bin"), "ABCDEFGHabcdefgh");
        var store = new LayoutStore(dir.resolve("layouts.properties"));
        var dialogs = new Dialogs();
        var original = new LayoutField("商品コード", 1, 3, TEXT, 0, 0);
        var expanded = new LayoutField("商品コード（拡張）", 1, 4, TEXT, 0, 0);
        edt(() -> {
            var window = app(dialogs, store);
            assertFalse(window.menuItem(EDIT).isEnabled());
            window.openPath(source);
            window.applyWidthText("8");
            window.session().overwrite(0, (byte) 'Z');
            long revision = window.session().revision();
            GridTestAccess.setColumnName(window.grid(), 1, "旧列名");
            select(window, 1, 3);
            dialogs.replacement = original;
            window.menuItem(EDIT).doClick(0);
            assertNull(dialogs.current);
            assertTrue(window.grid().controls().getSelectedRangeText().contains("商品コード"));
            assertFalse(window.grid().controls().getSelectedRangeText().contains("旧列名"));
            assertEquals(new LayoutDialogs.FieldDefaults(1, 3, "旧列名"), dialogs.defaults);

            // Repeating the same selection edits the same item, and cancelling does not remove it.
            dialogs.replacement = null;
            window.menuItem(EDIT).doClick(0);
            assertEquals(original, dialogs.current);
            select(window, 6, 7);
            dialogs.replacement = expanded;
            GridTestAccess.editRangeAt(window.grid(), 2);
            assertEquals(original, dialogs.current);
            window.menuItem("項目を編集…").doClick(0);
            assertEquals(List.of(expanded), dialogs.currentFields);
            window.menuItem("レイアウトを保存").doClick(0);
            assertEquals(List.of(expanded), store.find("orders.bin").orElseThrow().fields());

            select(window, 3, 3);
            window.menuItem(REMOVE).doClick(0);
            assertEquals(expanded, dialogs.current);
            dialogs.confirmed = true;
            window.menuItem(REMOVE).doClick(0);
            assertEquals(2, dialogs.confirmations);
            window.menuItem("項目を編集…").doClick(0);
            assertEquals(List.of(), dialogs.currentFields);
            assertEquals("旧列名", window.grid().controls().getColumnNamesSnapshot().get(1));
            assertFalse(window.grid().controls().getSelectedRangeText().contains("商品コード"));
            select(window, 1, 1);
            assertTrue(window.grid().controls().getSelectedRangeText().contains("旧列名"));
            assertEquals(revision, window.session().revision());
            assertTrue(window.session().dirty());
            assertEquals(0, window.session().undo());
            assertEquals('A', window.session().get(0));
            assertEquals(0, window.session().redo());
            assertEquals('Z', window.session().get(0));
            window.menuItem("レイアウトを保存").doClick(0);
            assertTrue(window.closeAll());
        });
        assertEquals(0, dialogs.errors);
        var saved = store.find("orders.bin").orElseThrow();
        assertTrue(saved.fields().isEmpty());
        assertEquals("旧列名", saved.name(1));
        assertEquals("ABCDEFGHabcdefgh", Files.readString(source));
    }

    @Test
    void partialOrSpanningSelectionsAndInvalidReplacementsCannotDestroyFields() throws Exception {
        var source = Files.writeString(dir.resolve("orders.bin"), "ABCDEFGH");
        var store = LayoutStore.inMemory();
        var packed = new LayoutField("金額", 1, 3, PACKED, 5, 2);
        var raw = new LayoutField("原文", 5, 3, HEX, 0, 0);
        var fields = List.of(packed, raw);
        store.saveLayout(new SavedLayout("orders.bin", 8, new TreeMap<>(), fields));
        var dialogs = new Dialogs();
        dialogs.confirmed = true;
        edt(() -> {
            var window = app(dialogs, store);
            window.openPath(source);
            select(window, 2, 3);
            window.menuItem(EDIT).doClick(0);
            assertTrue(dialogs.error.contains("金額") && dialogs.error.contains("重な"));
            select(window, 1, 7);
            window.menuItem(REMOVE).doClick(0);
            assertEquals(0, dialogs.confirmations);
            assertEquals(0, dialogs.edits);

            select(window, 2, 2);
            dialogs.replacement = new LayoutField("拡張", 1, 5, TEXT, 0, 0);
            window.menuItem(EDIT).doClick(0);
            assertEquals(packed, dialogs.current);
            assertEquals(3, dialogs.errors);
            window.menuItem("レイアウトを保存").doClick(0);
            assertEquals(fields, store.find("orders.bin").orElseThrow().fields());
            assertFalse(window.session().dirty());
            assertTrue(window.closeAll());
        });
    }

    @Test
    void duplicateLabelsRemainDistinctAfterReopenAndAreUniqueOnlyInTsv() throws Exception {
        var source = Files.writeString(dir.resolve("orders.bin"), "ABCD");
        var store = new LayoutStore(dir.resolve("layouts.properties"));
        var dialogs = new Dialogs();
        dialogs.target = dir.resolve("orders.tsv");
        var left = new LayoutField("区分", 0, 2, TEXT, 0, 0);
        var right = new LayoutField("区分", 2, 2, HEX, 0, 0);
        edt(() -> {
            var window = app(dialogs, store);
            window.openPath(source);
            window.applyWidthText("4");
            select(window, 0, 1);
            dialogs.replacement = left;
            GridTestAccess.editRangeAt(window.grid(), 1);
            assertEquals(new LayoutDialogs.FieldDefaults(0, 2, ""), dialogs.defaults);
            select(window, 2, 3);
            dialogs.replacement = right;
            window.menuItem(EDIT).doClick(0);
            window.menuItem("レイアウトを保存").doClick(0);
            assertTrue(window.closeAll());

            var reopened = app(dialogs, new LayoutStore(store.file()));
            reopened.openPath(source);
            select(reopened, 0, 0);
            assertTrue(reopened.grid().controls().getSelectedRangeText().contains("区分"));
            reopened.menuItem("TSVにエクスポート…").doClick(0);
            reopened.menuItem("項目を編集…").doClick(0);
            assertEquals(List.of(left, right), dialogs.currentFields);
            assertTrue(reopened.closeAll());
        });
        assertEquals(0, dialogs.errors);
        assertEquals(List.of(left, right), store.find("orders.bin").orElseThrow().fields());
        assertEquals("レコード番号\t行種別\t区分\t区分 (2)\n1\t文字\tAB\t\n1\tHEX\t41 42\t43 44\n", Files.readString(dialogs.target));
    }
}
