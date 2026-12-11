package jp.hexcel.ui;

import java.util.function.Supplier;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/** Per-user setting; injected in tests and independent of saved file layouts. */
interface ThemeStore {
    String read() throws Exception;

    void write(String value) throws Exception;

    static ThemeStore preferences() {
        return preferences(Preferences::userRoot);
    }

    static ThemeStore preferences(Supplier<Preferences> root) {
        return new ThemeStore() {
            private Preferences node() throws BackingStoreException {
                return PreferencesNode.open(root.get());
            }

            public String read() throws BackingStoreException { return node().get("theme", "light"); }

            public void write(String value) throws Exception {
                SettingsPersistence.write(node(), "theme", value);
            }
        };
    }

    static AppTheme load(ThemeStore store) {
        try {
            return AppTheme.parse(store.read());
        } catch (Exception ex) {
            return AppTheme.LIGHT;
        }
    }
}
