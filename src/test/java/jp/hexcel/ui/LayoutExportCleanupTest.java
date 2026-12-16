package jp.hexcel.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import jp.hexcel.core.layout.LayoutExport;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LayoutExportCleanupTest {
    @Test
    void menuWarnsOnlyWhenCleanupFailsAndAllowsRetry(@TempDir Path dir) throws Exception {
        Path source = Files.writeString(dir.resolve("input.bin"), "AB");
        Path target = Files.writeString(dir.resolve("out.tsv"), "previous");
        Path temp = dir.resolve(".hexcel-export-123.tmp");
        var dialogs = new LayoutExportAppTest.Dialogs() {
            final List<String> warnings = new ArrayList<>();
            final List<String> failures = new ArrayList<>();
            Exception failure;

            @Override
            public void notice(String title, String message, boolean warning) {
                assertTrue(warning);
                warnings.add(message);
            }

            @Override
            public void error(String title, String message) { failures.add(message); }

            @Override
            public LayoutExport.Result runExport(ExportTask task) throws IOException {
                if (failure == null) return super.runExport(task);
                failure.addSuppressed(new LayoutExport.CleanupException(temp, new IOException("locked")));
                if (failure instanceof CancellationException cancelled) throw cancelled;
                throw (IOException) failure;
            }
        };
        dialogs.target = target;
        dialogs.fields = List.of(new LayoutField("text", 0, 1, LayoutField.Type.TEXT, 0, 0));
        dialogs.overwrite = true;
        LayoutExportAppTest.edt(() -> {
            MainWindowFixture app = LayoutExportAppTest.app(dialogs, LayoutStore.inMemory());
            app.openPath(source);
            app.applyWidthText("1");
            app.menuItem("項目を編集…").doClick(0);
            var export = app.menuItem("TSVにエクスポート…");
            dialogs.cancelDuringExport = true;
            export.doClick(0);
            assertTrue(dialogs.warnings.isEmpty());
            dialogs.cancelDuringExport = false;
            dialogs.failure = new CancellationException();
            export.doClick(0);
            assertEquals(1, dialogs.warnings.size());
            assertTrue(dialogs.warnings.getFirst().contains(temp.toString()));
            assertTrue(dialogs.failures.isEmpty());
            dialogs.failure = new IOException("write failed");
            export.doClick(0);
            assertEquals(1, dialogs.warnings.size());
            assertEquals(1, dialogs.failures.size());
            assertTrue(dialogs.failures.getFirst().contains("write failed"));
            assertTrue(dialogs.failures.getFirst().contains(temp.toString()));
            assertNull(dialogs.result);
            assertEquals("previous", Files.readString(target));
            dialogs.failure = null;
            export.doClick(0);
            assertNotNull(dialogs.result);
            assertTrue(app.closeAll());
        });
        assertTrue(Files.readString(target).endsWith("2\t文字\tB\n2\tHEX\t42\n"));
    }
}
