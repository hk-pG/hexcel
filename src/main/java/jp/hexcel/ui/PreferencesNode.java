package jp.hexcel.ui;

import java.util.HashMap;
import java.util.Map;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/** Shares the per-user UI node and migrates its keys before either store uses it. */
final class PreferencesNode {
    private static final String CURRENT = "jp/hexcel/ui";
    private static final String LEGACY = "jp/recordhex/ui";

    private PreferencesNode() {}

    static synchronized Preferences open(Preferences root) throws BackingStoreException {
        if (root.nodeExists(CURRENT) || !root.nodeExists(LEGACY)) return root.node(CURRENT);

        Preferences legacy = root.node(LEGACY);
        Map<String, String> values = new HashMap<>();
        for (String key : legacy.keys()) {
            String value = legacy.get(key, null);
            if (value != null) values.put(key, value);
        }

        Preferences current = root.node(CURRENT);
        try {
            copyMissing(current, values);
            current.flush();
            return current;
        } catch (BackingStoreException | RuntimeException failure) {
            try {
                current.removeNode();
                root.flush();
            } catch (BackingStoreException | RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    static void copyMissing(Preferences current, Map<String, String> values) {
        values.forEach((key, value) -> {
            if (current.get(key, null) == null) current.put(key, value);
        });
    }
}
