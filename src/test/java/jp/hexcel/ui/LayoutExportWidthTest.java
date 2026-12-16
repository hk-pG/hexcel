package jp.hexcel.ui;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.core.layout.SavedLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static jp.hexcel.ui.LayoutExportAppTest.app;
import static jp.hexcel.ui.LayoutExportAppTest.edt;
import static org.junit.jupiter.api.Assertions.*;

class LayoutExportWidthTest {
    @TempDir
    Path dir;

    private static final String EXPECTED_WIDTH_8 = "レコード番号\t行種別\t未命名 (1-6)\t種別\n"
            + "1\t文字\t\t67\n1\tHEX\t30 31 32 33 34 35\t36 37\n2\t文字\t\tGH\n2\tHEX\t41 42 43 44 45 46\t47 48\n";
    private static final String EXPECTED_WIDTH_10 = "レコード番号\t行種別\t未命名 (1-6)\t種別\t未命名 (9-10)\n"
            + "1\t文字\t\t67\t\n1\tHEX\t30 31 32 33 34 35\t36 37\t78 78\n"
            + "2\t文字\t\tGH\t\n2\tHEX\t41 42 43 44 45 46\t47 48\t79 79\n";

    private LayoutStore savedLayout() throws IOException {
        var store = new LayoutStore(dir.resolve("layouts.properties"));
        var field = new LayoutField("種別", 6, 2, LayoutField.Type.TEXT, 0, 0);
        store.saveLayout(new SavedLayout("records.bin", 8, new TreeMap<>(), List.of(field)));
        return store;
    }

    @Test
    void exportAndSavedLayoutUseTheCurrentWiderRecordLength() throws Exception {
        Path source = Files.writeString(dir.resolve("records.bin"), "01234567xxABCDEFGHyy");
        LayoutStore store = savedLayout();
        WidthDialogs dialogs = new WidthDialogs();
        Path first = dir.resolve("first.tsv");
        Path second = dir.resolve("second.tsv");
        edt(() -> {
            MainWindowFixture window = app(dialogs, store);
            window.openPath(source);
            assertEquals(8, window.grid().getColumnCount());
            window.applyWidthText("10");
            dialogs.target = first;
            window.menuItem("TSVにエクスポート…").doClick(0);
            window.menuItem("レイアウトを保存").doClick(0);
            assertTrue(window.closeAll());

            MainWindowFixture reopened = app(dialogs, new LayoutStore(store.file()));
            reopened.openPath(source);
            assertEquals(10, reopened.grid().getColumnCount());
            dialogs.target = second;
            reopened.menuItem("TSVにエクスポート…").doClick(0);
            assertTrue(reopened.closeAll());
        });
        assertEquals(List.of(10, 10), dialogs.widths);
        assertTrue(dialogs.messages.isEmpty());
        assertEquals(EXPECTED_WIDTH_10, Files.readString(first));
        assertEquals(EXPECTED_WIDTH_10, Files.readString(second));
    }

    @Test
    void outOfRangeFieldBlocksExportAndSaveUntilWidthIsRestored() throws Exception {
        Path source = Files.writeString(dir.resolve("records.bin"), "01234567ABCDEFGH");
        LayoutStore store = savedLayout();
        byte[] original = Files.readAllBytes(store.file());
        WidthDialogs dialogs = new WidthDialogs();
        dialogs.target = Files.writeString(dir.resolve("existing.tsv"), "original");
        dialogs.overwrite = true;
        edt(() -> {
            MainWindowFixture window = app(dialogs, store);
            window.openPath(source);
            window.applyWidthText("6");
            window.menuItem("TSVにエクスポート…").doClick(0);
            window.menuItem("レイアウトを保存").doClick(0);
            assertEquals(2, dialogs.messages.size());
            for (String message : dialogs.messages) {
                assertTrue(message.contains("種別") && message.contains("6バイト"), message);
                assertTrue(message.contains("レコード長を増やす") && message.contains("項目の位置・長さ"), message);
            }
            assertTrue(dialogs.widths.isEmpty());
            assertEquals(0, dialogs.overwritePrompts);
            assertEquals("original", Files.readString(dialogs.target));
            assertArrayEquals(original, Files.readAllBytes(store.file()));

            window.applyWidthText("8");
            window.menuItem("TSVにエクスポート…").doClick(0);
            assertTrue(window.closeAll());
        });
        assertEquals(List.of(8), dialogs.widths);
        assertEquals(2, dialogs.messages.size());
        assertEquals(EXPECTED_WIDTH_8, Files.readString(dialogs.target));
    }

    private static final class WidthDialogs extends LayoutExportAppTest.Dialogs {
        final List<Integer> widths = new ArrayList<>();
        final List<String> messages = new ArrayList<>();

        @Override
        public Charset chooseExportCharset(Charset current, int width) {
            widths.add(width);
            return super.chooseExportCharset(current, width);
        }

        @Override
        public void error(String title, String message) { messages.add(message); }
    }
}
