package jp.hexcel.ui;

import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.HierarchyEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import jp.hexcel.core.layout.LayoutExport;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class LayoutExportCancelButtonTest {
    private final CountDownLatch firstRecord = new CountDownLatch(1);
    private final CountDownLatch resume = new CountDownLatch(1);
    private boolean cleanedBeforeClose;

    @Test
    void cancelButtonPreservesOutputCleansUpAndAllowsRetry(@TempDir Path dir) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a desktop or Xvfb");
        Path source = Files.writeString(dir.resolve("records.bin"), "AB");
        ProgressDialogs dialogs = new ProgressDialogs();
        dialogs.target = Files.writeString(dir.resolve("records.tsv"), "previous");
        dialogs.overwrite = true;
        dialogs.fields = List.of(new LayoutField("text", 0, 1, LayoutField.Type.TEXT, 0, 0));

        FutureTask<Void> export = new FutureTask<>(() -> {
            var app = LayoutExportAppTest.app(dialogs, LayoutStore.inMemory());
            try {
                app.openPath(source);
                app.applyWidthText("1");
                app.menuItem("項目を編集…").doClick(0);
                var menu = app.menuItem("TSVにエクスポート…");
                menu.doClick(0);
                assertTrue(cleanedBeforeClose, "The temporary file must be removed before closing the dialog");
                assertNull(dialogs.result);
                assertEquals(0, dialogs.errors);
                assertEquals("previous", Files.readString(dialogs.target));
                menu.doClick(0);
                assertEquals(new LayoutExport.Result(0, 0, 0), dialogs.result);
                assertEquals(0, dialogs.errors);
            } finally {
                app.closeAll();
            }
            return null;
        });
        SwingUtilities.invokeLater(export);
        try {
            assertTrue(firstRecord.await(10, TimeUnit.SECONDS), "Export never reached the first record");
            Path temp;
            try (var files = Files.list(dir)) {
                temp = files.filter(path -> path.getFileName().toString().startsWith(".hexcel-export-"))
                        .findFirst().orElseThrow();
            }
            LayoutExportAppTest.edt(() -> clickCancel(temp));
        } finally {
            resume.countDown();
            export.get(15, TimeUnit.SECONDS);
        }
        assertEquals("レコード番号\t行種別\ttext\n1\t文字\tA\n1\tHEX\t41\n2\t文字\tB\n2\tHEX\t42\n",
                Files.readString(dialogs.target));
    }

    private void clickCancel(Path temp) {
        JDialog dialog = Arrays.stream(Window.getWindows()).filter(Window::isShowing).filter(JDialog.class::isInstance)
                .map(JDialog.class::cast).filter(d -> "TSVエクスポート中".equals(d.getTitle())).findFirst().orElseThrow();
        dialog.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !dialog.isShowing())
                cleanedBeforeClose = Files.notExists(temp);
        });
        JButton cancel = Arrays.stream(dialog.getContentPane().getComponents()).filter(JButton.class::isInstance)
                .map(JButton.class::cast).filter(b -> "キャンセル".equals(b.getText())).findFirst().orElseThrow();
        cancel.doClick(0);
        assertFalse(cancel.isEnabled());
        assertTrue(dialog.isShowing(), "The dialog must wait for the worker to clean up");
    }

    private final class ProgressDialogs extends LayoutExportAppTest.Dialogs {
        @Override
        public LayoutExport.Result runExport(ExportTask task) throws IOException {
            if (++runs > 1) return SwingLayoutExport.run(null, task);
            return SwingLayoutExport.run(null, (cancelled, progress) -> task.run(cancelled, (done, total) -> {
                progress.update(done, total);
                if (done == 1) pauseWorker();
            }));
        }

        private void pauseWorker() {
            assertFalse(SwingUtilities.isEventDispatchThread());
            firstRecord.countDown();
            try {
                assertTrue(resume.await(10, TimeUnit.SECONDS), "Cancel button was not pressed");
            } catch (InterruptedException interrupted) {
                throw new AssertionError(interrupted);
            }
        }
    }
}
