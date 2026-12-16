package jp.hexcel.ui;

import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.datatransfer.Clipboard;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import jp.hexcel.core.layout.LayoutExport;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.ui.grid.GridDisplayDialogs;
import jp.hexcel.ui.grid.GridTestAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class LayoutExportAppTest {
    @TempDir
    Path dir;

    @FunctionalInterface
    interface Check {
        void run() throws Exception;
    }

    static void edt(Check check) throws Exception {
        FutureTask<Void> task = new FutureTask<>(() -> {
            check.run();
            return null;
        });
        SwingUtilities.invokeLater(task);
        task.get(15, TimeUnit.SECONDS);
    }

    @Test
    void menuConfiguresExportsUnsavedEditsAndReloadsFieldDefinitions() throws Exception {
        Path source = dir.resolve("records.bin");
        byte[] input = HexFormat.of().parseHex("41FF42410042123D3030313D3131123B454E4458595A7E");
        Files.write(source, input);
        LayoutStore store = new LayoutStore(dir.resolve("layouts.properties"));
        Dialogs dialogs = new Dialogs();
        dialogs.target = dir.resolve("records.tsv");
        var fields = List.of(new LayoutField("ID", 0, 3, LayoutField.Type.TEXT, 0, 0),
                new LayoutField("備考", 3, 3, LayoutField.Type.TEXT, 0, 0),
                new LayoutField("金額", 6, 2, LayoutField.Type.PACKED, 3, 2));
        dialogs.fields = fields;
        edt(() -> {
            MainWindowFixture app = app(dialogs, store);
            assertFalse(app.menuItem("TSVにエクスポート…").isEnabled());
            app.openPath(source);
            app.applyWidthText("8");
            app.applyCharset("UTF-8");
            GridTestAccess.setColumnName(app.grid(), 3, "備考");
            app.grid().setRowSelectionInterval(0, 0);
            app.grid().setColumnSelectionInterval(3, 5);
            assertTrue(app.menuItem("TSVにエクスポート…").isEnabled());
            app.session().overwrite(16, (byte) 'Z');
            long revision = app.session().revision();

            app.menuItem("項目を編集…").doClick(0);
            assertEquals(new LayoutDialogs.FieldDefaults(3, 3, "備考"), dialogs.defaults);
            app.menuItem("TSVにエクスポート…").doClick(0);
            assertEquals(StandardCharsets.UTF_8, dialogs.initialCharset);
            assertEquals(source.resolveSibling("records.bin.tsv"), dialogs.suggestion);
            assertEquals(new LayoutExport.Result(1, 1, 1), dialogs.result);
            assertEquals(revision, app.session().revision());
            assertTrue(app.session().dirty());
            assertEquals(16, app.session().undo());
            assertEquals(16, app.session().redo());
            app.menuItem("レイアウトを保存").doClick(0);
        });
        assertArrayEquals(input, Files.readAllBytes(source));
        assertEquals("レコード番号\t行種別\tID\t備考\t金額\n"
                + "1\t文字\t[INVALID_TEXT]\tA\\u0000B\t-1.23\n"
                + "1\tHEX\t41 FF 42\t41 00 42\t12 3D\n"
                + "2\t文字\t001\t=11\t[INVALID_PACKED]\n"
                + "2\tHEX\t30 30 31\t3D 31 31\t12 3B\n"
                + "3\t文字\tZND\tXYZ\t[TRUNCATED]\n"
                + "3\tHEX\t5A 4E 44\t58 59 5A\t7E\n", Files.readString(dialogs.target));
        assertEquals(fields, store.find("records.bin").orElseThrow().fields());

        edt(() -> {
            MainWindowFixture reopened = app(dialogs, new LayoutStore(store.file()));
            reopened.openPath(source);
            assertEquals(8, reopened.grid().getColumnCount());
            dialogs.fields = null; // Cancel a later field edit: applied fields remain intact.
            reopened.menuItem("項目を編集…").doClick(0);
            assertEquals(fields, dialogs.currentFields);
            dialogs.target = dir.resolve("again.tsv");
            reopened.menuItem("TSVにエクスポート…").doClick(0);
            assertEquals(new LayoutExport.Result(1, 1, 1), dialogs.result);
        });
        assertTrue(Files.readString(dialogs.target).contains("3\t文字\tEND\tXYZ"));
    }

    @Test
    void exportsSavedRangeAndAnonymousGapsWithoutEditingTheLayout() throws Exception {
        Path source = Files.write(dir.resolve("saved.bin"),
                HexFormat.of().parseHex("4142224122464748"));
        LayoutStore store = new LayoutStore(dir.resolve("layouts.properties"));
        var fields = List.of(new LayoutField("\"項目", 2, 3, LayoutField.Type.TEXT, 0, 0));
        store.saveLayout(new jp.hexcel.core.layout.SavedLayout("saved.bin", 8, new java.util.TreeMap<>(), fields));
        byte[] settings = Files.readAllBytes(store.file());
        Dialogs dialogs = new Dialogs();
        Path first = dir.resolve("first.tsv");
        Path second = dir.resolve("second.tsv");
        edt(() -> {
            MainWindowFixture app = app(dialogs, store);
            app.openPath(source);
            dialogs.selectedRows = List.of();
            app.menuItem("TSVにエクスポート…").doClick(0);
            assertNull(dialogs.suggestion);
            dialogs.target = first;
            dialogs.selectedRows = List.of(0, 2);
            app.menuItem("TSVにエクスポート…").doClick(0);
            dialogs.target = second;
            dialogs.selectedRows = null;
            app.menuItem("TSVにエクスポート…").doClick(0);
            assertNull(dialogs.defaults);
        });
        assertEquals("レコード番号\t行種別\t未命名 (1-2)\t未命名 (6-8)\n1\t文字\t\t\n1\tHEX\t41 42\t46 47 48\n",
                Files.readString(first));
        assertEquals("レコード番号\t行種別\t未命名 (1-2)\t\\u0022項目\t未命名 (6-8)\n"
                + "1\t文字\t\t\\u0022A\"\t\n1\tHEX\t41 42\t22 41 22\t46 47 48\n", Files.readString(second));
        assertArrayEquals(settings, Files.readAllBytes(store.file()));
    }

    @Test
    void allClearCancelsPendingCheckboxEditor() throws Exception {
        List<LayoutField> fields = LayoutExport.candidateFields(8,
                List.of(new LayoutField("項目", 2, 3, LayoutField.Type.TEXT, 0, 0)));
        edt(() -> {
            var model = new SwingLayoutExport.FieldSelection(fields);
            JTable table = new JTable(model);
            assertEquals(fields, model.selected());
            assertTrue(table.editCellAt(0, 0));
            SwingLayoutExport.applyBatchSelection(table, model, false);
            assertFalse(table.isEditing());
            assertTrue(model.selected().isEmpty());
            model.setValueAt(true, 1, 0);
            assertEquals(List.of(fields.get(1)), model.selected());
        });
    }

    @Test
    void rejectsProtectedDestinationsAndKeepsExistingOutputOnDeclineOrCancel() throws Exception {
        Path source = Files.writeString(dir.resolve("a.bin"), "ABC");
        Path other = Files.writeString(dir.resolve("b.bin"), "unchanged");
        Path target = Files.writeString(dir.resolve("target.tsv"), "previous output");
        LayoutStore store = new LayoutStore(dir.resolve("layouts.properties"));
        var fields = List.of(new LayoutField("text", 0, 1, LayoutField.Type.TEXT, 0, 0));
        store.saveLayout(new jp.hexcel.core.layout.SavedLayout("a.bin", 1, new java.util.TreeMap<>(), fields));
        Dialogs dialogs = new Dialogs();
        edt(() -> {
            MainWindowFixture app = app(dialogs, store);
            app.openPath(other);
            app.openPath(source);
            for (Path protectedPath : List.of(source, other, store.file())) {
                dialogs.target = protectedPath;
                app.menuItem("TSVにエクスポート…").doClick(0);
            }
            assertEquals(3, dialogs.errors);
            assertEquals(0, dialogs.overwritePrompts);
            assertEquals(0, dialogs.runs);
            dialogs.target = target;
            app.menuItem("TSVにエクスポート…").doClick(0);
            assertEquals(1, dialogs.overwritePrompts);
            assertEquals(0, dialogs.runs);
            dialogs.overwrite = true;
            dialogs.cancelDuringExport = true;
            app.menuItem("TSVにエクスポート…").doClick(0);
            assertNull(dialogs.result);
            assertEquals(1, dialogs.runs);
            assertEquals(3, dialogs.errors); // Cooperative cancellation is not a write error.
            dialogs.cancelDuringExport = false;
            app.menuItem("TSVにエクスポート…").doClick(0);
            assertNotNull(dialogs.result); // The window can retry after the first worker has returned.
        });
        assertEquals("ABC", Files.readString(source));
        assertEquals("unchanged", Files.readString(other));
        assertEquals("previous output", dialogs.outputAfterCancellation);
        try (var files = Files.list(dir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().startsWith(".hexcel-export-")));
        }
    }

    @Test
    void progressDialogRunsOffEdtAndWindowCloseWaitsForCancellationCleanup() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        CountDownLatch dispatched = new CountDownLatch(1);
        AtomicBoolean observedCancel = new AtomicBoolean();
        edt(() -> assertThrows(CancellationException.class,
                () -> SwingLayoutExport.run((Frame) null, (cancelled, progress) -> {
                    assertFalse(SwingUtilities.isEventDispatchThread());
                    progress.update(1, 10);
                    SwingUtilities.invokeLater(() -> {
                        for (Window window : Window.getWindows()) {
                            if (window instanceof JDialog dialog && dialog.isShowing()
                                    && "TSVエクスポート中".equals(dialog.getTitle())) {
                                dialog.dispatchEvent(new java.awt.event.WindowEvent(dialog,
                                        java.awt.event.WindowEvent.WINDOW_CLOSING));
                                observedCancel.set(dialog.isShowing());
                                break;
                            }
                        }
                        dispatched.countDown();
                    });
                    try {
                        assertTrue(dispatched.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        throw new AssertionError(interrupted);
                    }
                    assertTrue(cancelled.getAsBoolean());
                    throw new CancellationException();
                })));
        assertTrue(observedCancel.get());
    }

    static MainWindowFixture app(Dialogs dialogs, LayoutStore store) {
        return new MainWindowFixture(new JPanel(), dialogs, dialogs, GridDisplayDialogs.NONE, new Clipboard("test"),
                store);
    }

    static class Dialogs implements AppDialogs, LayoutDialogs {
        Path target;
        Path suggestion;
        Charset initialCharset;
        List<LayoutField> fields;
        List<LayoutField> currentFields;
        List<Integer> selectedRows;
        FieldDefaults defaults;
        LayoutExport.Result result;
        int errors;
        int runs;
        int overwritePrompts;
        boolean overwrite;
        boolean cancelDuringExport;
        String outputAfterCancellation;

        public Path chooseOpen() { return null; }

        public Path chooseSave(Path suggested) { return null; }

        public boolean confirmOverwrite(Path ignored) {
            overwritePrompts++;
            return overwrite;
        }

        public CloseChoice confirmClose(String ignored) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) { errors++; }

        public void notice(String title, String message, boolean warning) {}

        public Path chooseTsvDestination(Path suggested) {
            suggestion = suggested;
            return target;
        }

        public Charset chooseExportCharset(Charset current, int width) {
            initialCharset = current;
            return StandardCharsets.UTF_8;
        }

        public List<LayoutField> chooseExportFields(List<LayoutField> candidates) {
            return selectedRows == null ? candidates : selectedRows.stream().map(candidates::get).toList();
        }

        public List<LayoutField> editFields(int width, List<LayoutField> current, FieldDefaults initial) {
            defaults = initial;
            currentFields = current;
            return fields;
        }

        public LayoutExport.Result runExport(ExportTask task) throws IOException {
            runs++;
            AtomicBoolean cancel = new AtomicBoolean();
            try {
                return task.run(cancel::get,
                        (done, total) -> {
                            if (cancelDuringExport && done == 1) cancel.set(true);
                        });
            } catch (CancellationException cancelled) {
                outputAfterCancellation = Files.readString(target);
                throw cancelled;
            }
        }

        public void exportFinished(Path path, LayoutExport.Result result) { this.result = result; }
    }
}
