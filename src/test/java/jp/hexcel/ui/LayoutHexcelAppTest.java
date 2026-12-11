package jp.hexcel.ui;

import java.awt.Container;
import java.awt.datatransfer.Clipboard;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.core.layout.SavedLayout;
import jp.hexcel.ui.grid.GridDisplayDialogs;
import jp.hexcel.ui.grid.GridTestAccess;
import jp.hexcel.ui.grid.HexGrid;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** End-to-end saved-layout behaviour through the production {@link MainWindow}; storage is injected. */
class LayoutHexcelAppTest {

    @TempDir
    Path dir;

    interface Body {
        void run() throws Exception;
    }

    private static void onEdt(Body body) throws Exception {
        Throwable[] thrown = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                body.run();
            } catch (Throwable t) {
                thrown[0] = t;
            }
        });
        if (thrown[0] != null) {
            if (thrown[0] instanceof Exception e) throw e;
            if (thrown[0] instanceof Error e) throw e;
            throw new AssertionError(thrown[0]);
        }
    }

    private static MainWindowFixture app(ScriptLayoutDialogs dialogs, LayoutStore store) {
        Container host = new JPanel();
        return new MainWindowFixture(host, dialogs, dialogs, GridDisplayDialogs.NONE, new Clipboard("test"), store);
    }

    private Path file(String name) throws IOException {
        Path p = dir.resolve(name);
        Files.write(p, new byte[256]);
        return p;
    }

    // ---- save + restart + auto-apply + key matching ----

    @Test
    void width80JapaneseNameSavedAndAutoAppliedAfterRestartFromAnotherFolder() throws Exception {
        Path storeFile = dir.resolve("settings").resolve("layouts.properties");
        Path folderA = dir.resolve("a");
        Path folderB = dir.resolve("b");
        Files.createDirectories(folderA);
        Files.createDirectories(folderB);
        Path ordersA = folderA.resolve("orders.bin");
        Path ordersB = folderB.resolve("orders.bin");
        Files.write(ordersA, new byte[256]);
        Files.write(ordersB, new byte[256]);

        LayoutStore store = new LayoutStore(storeFile);
        MainWindowFixture[] app1 = new MainWindowFixture[1];
        ScriptLayoutDialogs d1 = new ScriptLayoutDialogs();
        onEdt(() -> {
            app1[0] = app(d1, store);
            app1[0].openPath(ordersA);
            HexGrid grid = app1[0].grid();
            grid.controls().setRecordWidth(80);
            GridTestAccess.setColumnName(grid, 4, "種別"); // 5th column
            GridTestAccess.setColumnName(grid, 9, "種別"); // same name allowed
            app1[0].menuItem("レイアウトを保存").doClick();
        });
        assertTrue(store.find("orders.bin").isPresent());
        SavedLayout saved = store.find("orders.bin").orElseThrow();
        assertEquals(80, saved.width());
        assertEquals("種別", saved.name(4));
        assertEquals("種別", saved.name(9));

        // restart: brand-new app + store on the same file, open same-name file in another folder
        MainWindowFixture[] app2 = new MainWindowFixture[1];
        onEdt(() -> {
            app2[0] = app(new ScriptLayoutDialogs(), new LayoutStore(storeFile));
            app2[0].openPath(ordersB); // same file name, different folder
        });
        onEdt(() -> {
            HexGrid grid = app2[0].grid();
            assertEquals(80, grid.getColumnCount(), "width auto-applied");
            assertEquals("種別", GridTestAccess.columnName(grid, 4));
            assertEquals("種別", GridTestAccess.columnName(grid, 9));
            assertEquals("5 種別", grid.getModel().getColumnName(4));
        });
    }

    @Test
    void keyIsCaseSensitiveAndExtensionMattersAndDifferentNameNotApplied() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        java.util.TreeMap<Integer, String> names = new java.util.TreeMap<>();
        names.put(0, "種別");
        store.saveLayout(new SavedLayout("orders.bin", 16, names));

        Path other = dir.resolve("other");
        Files.createDirectories(other);

        // exact case-sensitive same name in another folder applies
        assertAutoApplied(storeFile, dir.resolve("orders.bin"), true);
        assertAutoApplied(storeFile, other.resolve("orders.bin"), true);
        // case differs → no
        assertAutoApplied(storeFile, other.resolve("Orders.bin"), false);
        assertAutoApplied(storeFile, other.resolve("ORDERS.BIN"), false);
        // extension differs → no
        assertAutoApplied(storeFile, other.resolve("orders.dat"), false);
        assertAutoApplied(storeFile, other.resolve("orders"), false);
        assertAutoApplied(storeFile, other.resolve("orders.bin.bak"), false);
    }

    private void assertAutoApplied(Path storeFile, Path target, boolean expected) throws Exception {
        Files.write(target, new byte[64]);
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(new ScriptLayoutDialogs(), new LayoutStore(storeFile));
            app[0].openPath(target);
        });
        onEdt(() -> {
            HexGrid grid = app[0].grid();
            if (expected) {
                assertEquals(16, grid.getColumnCount(), target.getFileName().toString());
                assertEquals("種別", GridTestAccess.columnName(grid, 0), target.getFileName().toString());
            } else {
                assertNotEquals(16, grid.getColumnCount(), target.getFileName().toString());
                assertEquals("", GridTestAccess.columnName(grid, 0), target.getFileName().toString());
            }
        });
    }

    // ---- saved-layout pull-down: search + apply to differently named file, nothing else changes ----

    @Test
    void searchablePullDownAppliesToDifferentlyNamedFileWithoutChangingSavedOrOtherTabs() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        java.util.TreeMap<Integer, String> names = new java.util.TreeMap<>(Map.of(4, "種別", 0, "ID"));
        store.saveLayout(new SavedLayout("orders.bin", 16, names));
        store.saveLayout(SavedLayout.ofWidth("notes.txt", 40));

        Path current = file("completely-different-name.dat");
        Path other = file("other.dat");
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, store);
            app[0].openPath(other);
            app[0].openPath(current); // new tab, no auto match
        });

        // capture state of the OTHER tab to prove it is untouched
        onEdt(() -> {
            app[0].select(0);
            app[0].grid().controls().setRecordWidth(33);
            GridTestAccess.setColumnName(app[0].grid(), 1, "keepme");
            app[0].select(1);
        });

        // the dialog receives all layouts; searchable filtering is exercised against the store
        dialogs.chooseSavedLayout = layouts -> {
            List<SavedLayout> filtered = LayoutStore.filter(layouts, "ORD"); // case-insensitive partial
            assertEquals(1, filtered.size());
            assertEquals("orders.bin", filtered.get(0).key());
            return filtered.get(0);
        };

        byte[] before = Files.readAllBytes(current);
        onEdt(() -> app[0].menuItem("保存済みレイアウト").doClick());
        onEdt(() -> {
            HexGrid grid = app[0].grid();
            assertEquals(16, grid.getColumnCount(), "width switched");
            assertEquals("ID", GridTestAccess.columnName(grid, 0));
            assertEquals("種別", GridTestAccess.columnName(grid, 4), "names switched together");
        });
        assertArrayEquals(before, Files.readAllBytes(current), "data bytes unchanged");

        // applying alone does not change saved settings or auto-apply binding
        assertEquals(2, store.load().layouts().size());
        assertEquals(16, store.find("orders.bin").orElseThrow().width());
        assertFalse(store.find("completely-different-name.dat").isPresent(), "no new key created");
        // other tab keeps its working settings
        onEdt(() -> {
            app[0].select(0);
            assertEquals(33, app[0].grid().getColumnCount());
            assertEquals("keepme", GridTestAccess.columnName(app[0].grid(), 1));
        });
    }

    @Test
    void preservesFieldsWhenAutomaticallyOrManuallyAppliedLayoutsAreResaved() throws Exception {
        var fields = List.of(new LayoutField("種別", 1, 2, LayoutField.Type.TEXT, 0, 0));
        LayoutStore store = new LayoutStore(dir.resolve("layouts.properties"));
        store.saveLayout(new SavedLayout("orders.bin", 16, new java.util.TreeMap<>(), fields));
        Path original = file("orders.bin");
        Path other = file("other.bin");
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        dialogs.chooseSavedLayout = layouts -> layouts.get(0);
        dialogs.confirmOverwriteLayout = true;
        onEdt(() -> {
            MainWindowFixture app = app(dialogs, store);
            app.openPath(original);
            GridTestAccess.setColumnName(app.grid(), 1, "更新した列名");
            app.menuItem("レイアウトを保存").doClick();
            app.openPath(other);
            app.menuItem("保存済みレイアウト").doClick();
            app.menuItem("レイアウトを保存").doClick();
        });
        assertEquals("更新した列名", store.find("orders.bin").orElseThrow().name(1));
        assertEquals(fields, store.find("orders.bin").orElseThrow().fields());
        assertEquals(fields, store.find("other.bin").orElseThrow().fields());
    }

    // ---- same-key overwrite confirmation ----

    @Test
    void reSavingSameKeyAsksConfirmationAndCancelKeepsOldLayout() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        Path orders = file("orders.bin");
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, store);
            app[0].openPath(orders);
            app[0].grid().controls().setRecordWidth(16);
            app[0].menuItem("レイアウトを保存").doClick(); // first save, no prompt
        });
        assertEquals(0, dialogs.overwriteAsks);
        assertEquals(16, store.find("orders.bin").orElseThrow().width());

        // change and re-save; user cancels the overwrite
        onEdt(() -> {
            app[0].grid().controls().setRecordWidth(24);
            GridTestAccess.setColumnName(app[0].grid(), 0, "ID");
            app[0].menuItem("レイアウトを保存").doClick();
        });
        assertEquals(1, dialogs.overwriteAsks);
        // cancelled → old saved layout preserved (not dropped)
        SavedLayout afterCancel = store.find("orders.bin").orElseThrow();
        assertEquals(16, afterCancel.width());
        assertEquals("", afterCancel.name(0));

        // re-save again and confirm overwrite
        dialogs.confirmOverwriteLayout = true;
        onEdt(() -> app[0].menuItem("レイアウトを保存").doClick());
        assertEquals(2, dialogs.overwriteAsks);
        SavedLayout afterConfirm = store.find("orders.bin").orElseThrow();
        assertEquals(24, afterConfirm.width());
        assertEquals("ID", afterConfirm.name(0));
    }

    // default of dialogs used above: cancel. Track counts.
    // ---- re-selecting an already-open tab keeps working settings ----

    @Test
    void reSelectingExistingTabKeepsWorkingSettingsNotReApplied() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        java.util.TreeMap<Integer, String> names = new java.util.TreeMap<>(Map.of(0, "種別"));
        store.saveLayout(new SavedLayout("orders.bin", 16, names));

        Path orders = file("orders.bin");
        Path other = file("other.bin");
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(new ScriptLayoutDialogs(), store);
            app[0].openPath(orders);
        });
        onEdt(() -> assertEquals(16, app[0].grid().getColumnCount())); // auto-applied on open

        // user changes working settings in the tab
        onEdt(() -> {
            app[0].grid().controls().setRecordWidth(32);
            GridTestAccess.setColumnName(app[0].grid(), 0, "変更");
            app[0].openPath(other); // move away
        });
        // re-select existing tab: openPath finds existing; also re-select via select()
        onEdt(() -> app[0].openPath(orders));
        onEdt(() -> {
            assertEquals(32, app[0].grid().getColumnCount(), "not re-applied saved width");
            assertEquals("変更", GridTestAccess.columnName(app[0].grid(), 0), "working name kept");
        });
    }

    // ---- corrupted settings ----

    @Test
    void corruptedSettingsReportsReasonAndFileStillOpensWithCurrentSettings() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        Files.writeString(storeFile, "this is not a valid layouts file\nversion=oops\n");
        Path orders = file("orders.bin");
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, new LayoutStore(storeFile));
            app[0].openPath(orders); // must not throw
        });
        onEdt(() -> {
            assertEquals(1, app[0].tabCount(), "file opened anyway");
            assertNotNull(app[0].grid());
        });
        assertFalse(dialogs.notices.isEmpty(), "reason reported");
        // current view settings intact; nothing applied
        onEdt(() -> assertEquals("", GridTestAccess.columnName(app[0].grid(), 0)));
    }

    // ---- write failure ----

    @Test
    void layoutWriteFailureReportsAndKeepsExistingSettings() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore real = new LayoutStore(storeFile);
        real.saveLayout(SavedLayout.ofWidth("x.bin", 16));
        byte[] before = Files.readAllBytes(storeFile);

        LayoutStore failing = new LayoutStore(storeFile) {
            @Override
            protected void replace(Path temp, Path target) throws IOException {
                throw new IOException("injected write failure");
            }
        };
        Path orders = file("orders.bin");
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, failing);
            app[0].openPath(orders);
            app[0].menuItem("レイアウトを保存").doClick();
        });
        assertFalse(dialogs.errors.isEmpty(), "failure reported");
        assertArrayEquals(before, Files.readAllBytes(storeFile), "existing settings kept");
        // no stray temp files
        try (var stream = Files.list(storeFile.getParent())) {
            assertTrue(stream.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
        }
    }

    // ---- unnamed sample ----

    @Test
    void unnamedSampleCannotSaveUntilFileNameDetermined() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, store);
            app[0].openSample(); // no file name
            app[0].menuItem("レイアウトを保存").doClick();
        });
        assertFalse(dialogs.errors.isEmpty(), "reported");
        assertEquals(0, store.load().layouts().size());
        assertFalse(Files.exists(storeFile));
    }

    @Test
    void afterDataSaveAsUnnamedSampleGetsNameThenLayoutCanBeSaved() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        Path target = dir.resolve("named.bin");
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, store);
            app[0].openSample();
            app[0].session().save(target); // give the sample a file name
            app[0].menuItem("レイアウトを保存").doClick();
        });
        assertTrue(store.find("named.bin").isPresent(), "layout saved once name determined");
        // but saving data did not itself create a layout under any other key
        assertEquals(1, store.load().layouts().size());
    }

    // ---- data-save independence ----

    @Test
    void dataSaveAsDoesNotDuplicateOrChangeLayout() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        Path orders = file("orders.bin");
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, store);
            app[0].openPath(orders);
            app[0].grid().controls().setRecordWidth(16);
            app[0].menuItem("レイアウトを保存").doClick(); // layout saved under orders.bin
        });
        assertEquals(1, store.load().layouts().size());
        // data save-as to a different name must NOT create a layout for it
        Path copy = dir.resolve("copy.bin");
        onEdt(() -> app[0].session().save(copy));
        assertEquals(1, store.load().layouts().size(), "no layout duplicated on data save-as");
        assertTrue(store.find("orders.bin").isPresent());
        assertFalse(store.find("copy.bin").isPresent());
        assertEquals(16, store.find("orders.bin").orElseThrow().width());
    }

    // ---- layout ops never change data / unsaved / history ----

    @Test
    void layoutSaveAndApplyLeaveDataUnsavedAndHistoryUntouched() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        Path orders = file("orders.bin");
        byte[] original = Files.readAllBytes(orders);
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(dialogs, store);
            app[0].openPath(orders);
            // make an edit so unsaved + history are non-trivial
            GridTestAccess.reveal(app[0].grid(), 0);
            GridTestAccess.inputHexDigit(app[0].grid(), 4);
            GridTestAccess.inputHexDigit(app[0].grid(), 1);
        });
        onEdt(() -> {
            assertTrue(app[0].session().dirty());
            long revision = app[0].session().revision();
            long size = app[0].session().size();
            GridTestAccess.setColumnName(app[0].grid(), 4, "種別");
            app[0].menuItem("レイアウトを保存").doClick(); // save layout
            assertEquals(revision, app[0].session().revision());
            assertEquals(size, app[0].session().size());
            assertTrue(app[0].session().dirty(), "still unsaved after layout save");
            // data file untouched by layout save
            // apply a saved layout
            dialogs.chooseSavedLayout = layouts -> layouts.get(0);
            app[0].menuItem("保存済みレイアウト").doClick();
            assertEquals(revision, app[0].session().revision());
            assertTrue(app[0].session().dirty());
            // one undo reverts exactly the single byte edit, not any layout op
            app[0].session().undo();
            assertFalse(app[0].session().dirty());
        });
        assertArrayEquals(original, Files.readAllBytes(orders), "data file on disk unchanged");
    }

    // ---- only names inside saved width are persisted; retained out-of-range not saved ----

    @Test
    void savedLayoutKeepsOnlyNamesWithinSavedWidth() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        Path orders = file("orders.bin");
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(new ScriptLayoutDialogs(), store);
            app[0].openPath(orders);
            app[0].grid().controls().setRecordWidth(80);
            GridTestAccess.setColumnName(app[0].grid(), 3, "keep");
            GridTestAccess.setColumnName(app[0].grid(), 70, "outside");
            app[0].grid().controls().setRecordWidth(8); // shrink: col3 in range; col70 retained in tab...
            assertEquals("outside", GridTestAccess.columnName(app[0].grid(), 70));
            app[0].menuItem("レイアウトを保存").doClick(); // ...but saved width is 8
        });
        SavedLayout saved = store.find("orders.bin").orElseThrow();
        assertEquals(8, saved.width());
        assertEquals(1, saved.names().size());
        assertEquals("keep", saved.name(3));
        assertFalse(saved.names().containsKey(70));
    }

    // ---- existing open entries integration: DnD + startup-style openPath ----

    @Test
    void autoApplyUsesSameDecisionForMenuStartupAndDnD() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        store.saveLayout(new SavedLayout("orders.bin", 16, new java.util.TreeMap<>(Map.of(0, "ID"))));

        Path folder = dir.resolve("dnd");
        Files.createDirectories(folder);
        Path orders = folder.resolve("orders.bin");
        Files.write(orders, new byte[64]);

        MainWindowFixture[] app = new MainWindowFixture[1];
        ScriptLayoutDialogs dialogs = new ScriptLayoutDialogs();
        onEdt(() -> app[0] = app(dialogs, store));

        // startup-style / menu openPath
        onEdt(() -> app[0].openPath(orders));
        onEdt(() -> assertEquals(16, app[0].grid().getColumnCount()));
        // re-select existing (not a new tab) leaves it; close it then DnD-open it
        onEdt(() -> app[0].closeAll());
        onEdt(() -> app[0].openDropped(List.of(orders)));
        onEdt(() -> {
            assertEquals(16, app[0].grid().getColumnCount());
            assertEquals("ID", GridTestAccess.columnName(app[0].grid(), 0));
        });
    }

    // ---- saved layout overrides inherited record length for a new tab ----

    @Test
    void savedLayoutOverridesInheritedWidthAndDefault() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 16));

        Path existing = file("existing.bin");
        Path orders = file("orders.bin");
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(new ScriptLayoutDialogs(), store);
            app[0].openPath(existing);
            app[0].grid().controls().setRecordWidth(33); // current tab width 33; new orders tab would inherit 33
        });
        onEdt(() -> app[0].openPath(orders));
        onEdt(() -> assertEquals(16, app[0].grid().getColumnCount(), "saved layout wins over inherited"));
    }

    // ---- no saved match → existing open behaviour ----

    @Test
    void noMatchKeepsExistingOpenBehaviour() throws Exception {
        Path storeFile = dir.resolve("layouts.properties");
        LayoutStore store = new LayoutStore(storeFile);
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 16));
        Path orders = file("orders.bin");
        Path plain = file("plain.bin");
        MainWindowFixture[] app = new MainWindowFixture[1];
        onEdt(() -> {
            app[0] = app(new ScriptLayoutDialogs(), store);
            app[0].openPath(orders); // applies saved 16
            app[0].grid().controls().setRecordWidth(33); // current tab 33
        });
        onEdt(() -> app[0].openPath(plain)); // no match for plain.bin → inherit current (33)
        onEdt(() -> assertEquals(33, app[0].grid().getColumnCount()));
    }

    // ---- dialogs stand-in ----

    static final class ScriptLayoutDialogs implements AppDialogs, LayoutDialogs {
        final List<String> errors = new ArrayList<>();
        final List<String> notices = new ArrayList<>();
        int overwriteAsks;
        boolean confirmOverwriteLayout = false; // cancel overwrite by default for the cancel test
        java.util.function.Function<List<SavedLayout>, SavedLayout> chooseSavedLayout = layouts -> null;

        public Path chooseOpen() { return null; }

        public Path chooseSave(Path suggested) { return null; }

        public boolean confirmOverwrite(Path target) { return true; }

        public CloseChoice confirmClose(String name) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) { errors.add(title + " " + message); }

        public void notice(String title, String message, boolean warning) { notices.add(title + " " + message); }

        public String editColumnName(int column, String current) { return null; }

        @Override
        public boolean confirmLayoutOverwrite(String key) { overwriteAsks++; return confirmOverwriteLayout; }

        @Override
        public SavedLayout chooseSavedLayout(List<SavedLayout> layouts) { return chooseSavedLayout.apply(layouts); }
    }
}
