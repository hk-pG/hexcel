package jp.hexcel.ui;

import jp.hexcel.ui.grid.GridDisplay;

import java.util.function.Supplier;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/** Per-user grid display setting; injected in tests and independent of saved file layouts. */
interface GridDisplayStore {
    String read() throws Exception;

    void write(String value) throws Exception;

    static GridDisplayStore preferences() {
        return preferences(Preferences::userRoot);
    }

    static GridDisplayStore preferences(Supplier<Preferences> root) {
        return new GridDisplayStore() {
            private Preferences node() throws BackingStoreException {
                return PreferencesNode.open(root.get());
            }

            public String read() throws BackingStoreException { return node().get("gridDisplay", null); }

            public void write(String value) throws Exception {
                SettingsPersistence.write(node(), "gridDisplay", value);
            }
        };
    }

    static GridDisplay load(GridDisplayStore store) {
        try {
            return GridDisplay.parse(store.read());
        } catch (Exception ex) {
            return GridDisplay.SYSTEM;
        }
    }
}
