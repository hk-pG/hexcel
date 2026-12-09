package jp.recordhex.ui;

import java.util.prefs.Preferences;

/** Per-user setting; injected in tests and independent of saved file layouts. */
interface ThemeStore {
    String read() throws Exception;

    void write(String value) throws Exception;

    static ThemeStore preferences() {
        return new ThemeStore() {
            private Preferences node() { return Preferences.userNodeForPackage(ThemeStore.class); }

            public String read() { return node().get("theme", "light"); }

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
