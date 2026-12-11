package jp.hexcel.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.datatransfer.Clipboard;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.ui.AppDialogs.CloseChoice;
import jp.hexcel.ui.grid.GridDisplay;
import jp.hexcel.ui.grid.GridDisplayDialogs;
import jp.hexcel.ui.grid.GridFonts;
import jp.hexcel.ui.grid.GridTestAccess;
import org.junit.jupiter.api.Test;

class WindowGridDisplayTest {
    private static GridDisplay manual(int px) {
        return GridTestAccess.manualDisplay(px, null, 0f);
    }

    @Test
    void storeDefaultsInvalidReadFailureAndRoundTrip() throws Exception {
        MemoryStore store = new MemoryStore();
        assertEquals(GridDisplay.SYSTEM, GridDisplayStore.load(store));
        store.value = "garbage";
        assertEquals(GridDisplay.SYSTEM, GridDisplayStore.load(store));
        store.failRead = true;
        assertEquals(GridDisplay.SYSTEM, GridDisplayStore.load(store));
        store.failRead = false;
        store.write(manual(48).serialize());
        assertEquals(manual(48), GridDisplayStore.load(store));
    }

    @Test
    void appAppliesSettingsOnEdtWhileWritesAreSerializedOffEdt() throws Exception {
        DisplayDialogs dialogs = new DisplayDialogs();
        var entered = new CountDownLatch(1);
        var finishFirst = new CountDownLatch(1);
        var writes = new LinkedBlockingQueue<String>();
        var store = new MemoryStore() {
            @Override
            public void write(String value) throws Exception {
                assertFalse(SwingUtilities.isEventDispatchThread());
                if (value.equals(manual(48).serialize())) {
                    entered.countDown();
                    assertTrue(finishFirst.await(10, TimeUnit.SECONDS));
                }
                if (value.equals(manual(60).serialize())) throw new Exception("read only");
                super.write(value);
                writes.add(value);
            }
        };
        MainWindowFixture[] apps = new MainWindowFixture[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                MainWindowFixture app = new MainWindowFixture(new JPanel(), dialogs, LayoutDialogs.NONE, dialogs,
                        new Clipboard("d"),
                        LayoutStore.inMemory());
                apps[0] = app;
                app.configureDisplay(store);
                app.openSource(ByteSource.of(new byte[32]), null, "one");
                app.openSource(ByteSource.of(new byte[32]), null, "two");
                app.menuItem("グリッド表示設定…").doClick();
                assertEquals(GridDisplay.SYSTEM, app.display());
                assertNull(store.value);
                dialogs.next = manual(48);
                app.menuItem("グリッド表示設定…").doClick();
                assertEquals(manual(48), app.display());
                assertEquals(48, GridTestAccess.bandHeight(app.gridAt(0)));
                assertEquals(48, GridTestAccess.bandHeight(app.gridAt(1)));
                app.openSource(ByteSource.of(new byte[32]), null, "three");
                assertEquals(48, GridTestAccess.bandHeight(app.grid()));
            });
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                apps[0].applyDisplay(manual(50));
                assertEquals(50, GridTestAccess.bandHeight(apps[0].gridAt(0)));
            });
            assertTrue(writes.isEmpty(), "the second write waits for the first");
            finishFirst.countDown();
            assertEquals(manual(48).serialize(), writes.poll(10, TimeUnit.SECONDS));
            assertEquals(manual(50).serialize(), writes.poll(10, TimeUnit.SECONDS));
            assertEquals(manual(50), GridDisplayStore.load(store));

            SwingUtilities.invokeAndWait(() -> apps[0].applyDisplay(manual(60)));
            assertTrue(dialogs.notice.await(10, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(60, GridTestAccess.bandHeight(apps[0].gridAt(0)));
                assertEquals(1, dialogs.notices);
                apps[0].applyDisplay(manual(72));
            });
            assertEquals(manual(72).serialize(), writes.poll(10, TimeUnit.SECONDS));
            assertEquals(manual(72), GridDisplayStore.load(store));
        } finally {
            finishFirst.countDown();
            SwingUtilities.invokeAndWait(() -> {
                if (apps[0] != null) apps[0].closeAll();
            });
        }
    }

    @Test
    void failureFlushesThePreviousValueAndReportsAnUnconfirmedRollback() throws Exception {
        var prefs = new FailingPreferences();
        SettingsPersistence.write(prefs, "display", "old");
        prefs.failures = 1;
        assertThrows(java.util.prefs.BackingStoreException.class,
                () -> SettingsPersistence.write(prefs, "display", "new"));
        assertEquals("old", prefs.durable);
        assertEquals(3, prefs.flushes);
        prefs.failures = 2;
        var failure = assertThrows(IllegalStateException.class,
                () -> SettingsPersistence.write(prefs, "display", "new"));
        assertInstanceOf(java.util.prefs.BackingStoreException.class, failure.getCause());
        assertEquals(1, failure.getCause().getSuppressed().length);
        SettingsPersistence.write(prefs, "display", "latest");
        assertEquals("latest", prefs.durable);
    }

    private static final class FailingPreferences extends java.util.prefs.AbstractPreferences {
        private String pending;
        private String durable;
        private int failures;
        private int flushes;

        FailingPreferences() { super(null, ""); }

        @Override
        protected void putSpi(String key, String value) { pending = value; }

        @Override
        protected String getSpi(String key) { return pending; }

        @Override
        protected void removeSpi(String key) { pending = null; }

        @Override
        protected void flushSpi() throws java.util.prefs.BackingStoreException {
            flushes++;
            if (failures > 0) {
                failures--;
                throw new java.util.prefs.BackingStoreException("write failed");
            }
            durable = pending;
        }

        @Override
        protected void removeNodeSpi() {}

        @Override
        protected String[] keysSpi() { return new String[0]; }

        @Override
        protected String[] childrenNamesSpi() { return new String[0]; }

        @Override
        protected java.util.prefs.AbstractPreferences childSpi(String name) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected void syncSpi() {}
    }

    private static class MemoryStore implements GridDisplayStore {
        String value;
        boolean failRead, failWrite;

        public String read() throws Exception {
            if (failRead) throw new Exception("unavailable");
            return value;
        }

        public void write(String next) throws Exception {
            if (failWrite) throw new Exception("read only");
            value = next;
        }
    }

    private static final class DisplayDialogs implements AppDialogs, GridDisplayDialogs {
        GridDisplay next;
        int notices;
        final CountDownLatch notice = new CountDownLatch(1);

        public Path chooseOpen() { return null; }

        public Path chooseSave(Path path) { return null; }

        public boolean confirmOverwrite(Path path) { return false; }

        public CloseChoice confirmClose(String name) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) {}

        public void notice(String title, String message, boolean warning) {
            assertTrue(SwingUtilities.isEventDispatchThread());
            notices++;
            notice.countDown();
        }

        @Override
        public GridDisplay chooseGridDisplay(GridDisplay current, GridFonts fonts) { return next; }
    }
}
