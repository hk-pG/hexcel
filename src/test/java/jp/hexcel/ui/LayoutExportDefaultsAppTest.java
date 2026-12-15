package jp.hexcel.ui;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static jp.hexcel.ui.LayoutExportAppTest.app;
import static jp.hexcel.ui.LayoutExportAppTest.edt;
import static org.junit.jupiter.api.Assertions.*;

class LayoutExportDefaultsAppTest {
    @TempDir
    Path dir;

    @Test
    void legacyNamesAndUnnamedBytesExportDirectlyWithoutPersistingChoices() throws Exception {
        Path source = Files.writeString(dir.resolve("legacy.bin"), "ABC");
        Path file = Files.writeString(dir.resolve("layouts.properties"), """
                version=1
                layout.count=1
                layout.0.key=legacy.bin
                layout.0.width=3
                layout.0.name.0=ID
                layout.0.name.2=区分
                """);
        byte[] original = Files.readAllBytes(file);
        var dialogs = new LayoutExportAppTest.Dialogs() {
            @Override
            public ExportOptions chooseExportOptions(Charset current, int width, List<LayoutField> candidates) {
                assertEquals(3, candidates.size());
                // Only the first export excludes the last field.
                return super.chooseExportOptions(current, width, runs == 0 ? candidates.subList(0, 2) : candidates);
            }
        };
        edt(() -> {
            var window = app(dialogs, new LayoutStore(file));
            window.openPath(source);
            window.session().overwrite(0, (byte) 'Z');
            long revision = window.session().revision();
            dialogs.target = dir.resolve("subset.tsv");
            var export = window.menuItem("TSVにエクスポート…");
            export.doClick(0);
            assertNull(dialogs.defaults, "Export must not open the field editor");
            assertEquals("レコード番号\tID\t列 2\n1\tZ\t\n1\t5A\t42\n", Files.readString(dialogs.target));
            assertEquals(revision, window.session().revision());
            assertTrue(window.session().dirty());
            assertEquals(0, window.session().undo());
            assertEquals(0, window.session().redo());

            dialogs.target = dir.resolve("all.tsv");
            export.doClick(0);
            assertEquals("レコード番号\tID\t列 2\t区分\n1\tZ\t\tC\n1\t5A\t42\t43\n", Files.readString(dialogs.target));
            window.menuItem("項目を編集…").doClick(0);
            assertTrue(dialogs.currentFields.isEmpty(), "Defaults must not become explicit fields");
            assertTrue(window.closeAll());

            var reopened = app(dialogs, new LayoutStore(file));
            reopened.openPath(source);
            dialogs.target = dir.resolve("reopened.tsv");
            reopened.menuItem("TSVにエクスポート…").doClick(0);
            assertTrue(reopened.closeAll());
        });
        assertEquals("レコード番号\tID\t列 2\t区分\n1\tA\t\tC\n1\t41\t42\t43\n", Files.readString(dialogs.target));
        assertArrayEquals(original, Files.readAllBytes(file));
        assertEquals("ABC", Files.readString(source));
        assertEquals(0, dialogs.errors);
    }

    @Test
    void cancelledOrEmptySelectionDoesNotAskForDestination() throws Exception {
        Path source = Files.writeString(dir.resolve("unnamed.bin"), "AB");
        var dialogs = new LayoutExportAppTest.Dialogs() {
            int prompts;

            @Override
            public ExportOptions chooseExportOptions(Charset current, int width, List<LayoutField> candidates) {
                assertEquals(2, candidates.size());
                assertTrue(candidates.stream().allMatch(field -> field.type() == LayoutField.Type.HEX));
                return prompts++ == 0 ? null : new ExportOptions(current, List.of());
            }
        };
        edt(() -> {
            var window = app(dialogs, LayoutStore.inMemory());
            window.openPath(source);
            window.applyWidthText("2");
            var export = window.menuItem("TSVにエクスポート…");
            export.doClick(0);
            export.doClick(0);
            assertTrue(window.closeAll());
        });
        assertEquals(2, dialogs.prompts);
        assertNull(dialogs.suggestion);
        assertEquals(0, dialogs.runs);
        assertEquals(0, dialogs.errors);
    }
}
