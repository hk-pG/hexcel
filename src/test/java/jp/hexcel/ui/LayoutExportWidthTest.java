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

    private static final String EXPECTED = "レコード番号\t種別\n1\t67\n1\t36 37\n2\tGH\n2\t47 48\n";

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
        assertEquals(EXPECTED, Files.readString(first));
        assertEquals(EXPECTED, Files.readString(second));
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
        assertEquals(EXPECTED, Files.readString(dialogs.target));
    }

    private static final class WidthDialogs extends LayoutExportAppTest.Dialogs {
        final List<Integer> widths = new ArrayList<>();
        final List<String> messages = new ArrayList<>();

        @Override
        public ExportOptions chooseExportOptions(Charset current, int width, List<LayoutField> candidates) {
            widths.add(width);
            // Export just the two-byte field, irrespective of how many other columns are offered.
            return super.chooseExportOptions(current, width,
                    candidates.stream().filter(field -> field.name().equals("種別")).toList());
        }

        @Override
        public void error(String title, String message) { messages.add(message); }
    }
}
