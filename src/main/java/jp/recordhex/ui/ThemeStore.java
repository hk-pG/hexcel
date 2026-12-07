package jp.recordhex.ui;

import java.util.prefs.Preferences;

/** Per-user setting; injected in tests and independent of saved file layouts. */
interface ThemeStore {
    String read() throws Exception;

    void write(String value) throws Exception;

    static ThemeStore preferences() {
        return new ThemeStore() {
            private Preferences node() { return Preferences.userNodeForPackage(ReviewApp.class); }

            public String read() { return node().get("theme", "light"); }

            public void write(String value) throws Exception {
                Preferences prefs = node();
                String previous = prefs.get("theme", null);
                prefs.put("theme", value);
                try {
                    prefs.flush();
                } catch (Exception ex) {
                    if (previous == null)
                        prefs.remove("theme");
                    else
                        prefs.put("theme", previous);
                    throw ex;
                }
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
