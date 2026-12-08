package jp.recordhex.ui;

import java.util.prefs.Preferences;

/** Per-user grid display setting; injected in tests and independent of saved file layouts. */
interface GridDisplayStore {
    String read() throws Exception;

    void write(String value) throws Exception;

    static GridDisplayStore preferences() {
        return new GridDisplayStore() {
            private Preferences node() { return Preferences.userNodeForPackage(ReviewApp.class); }

            public String read() { return node().get("gridDisplay", null); }

            public void write(String value) throws Exception {
                Preferences prefs = node();
                String previous = prefs.get("gridDisplay", null);
                prefs.put("gridDisplay", value);
                try {
                    prefs.flush();
                } catch (Exception ex) {
                    if (previous == null)
                        prefs.remove("gridDisplay");
                    else
                        prefs.put("gridDisplay", previous);
                    throw ex;
                }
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
