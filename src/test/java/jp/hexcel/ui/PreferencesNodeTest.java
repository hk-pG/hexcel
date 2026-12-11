package jp.hexcel.ui;

import jp.hexcel.ui.grid.GridDisplay;
import jp.hexcel.ui.grid.GridTestAccess;
import java.util.Map;
import java.util.UUID;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreferencesNodeTest {
    private final Preferences root = Preferences.userRoot().node("hexcel-test-" + UUID.randomUUID());
    private final ThemeStore theme = ThemeStore.preferences(() -> root);
    private final GridDisplayStore display = GridDisplayStore.preferences(() -> root);

    @AfterEach
    void removeTestNode() throws BackingStoreException {
        Preferences parent = root.parent();
        root.removeNode();
        parent.flush();
    }

    @Test
    void copiesAllLegacyValuesAndPreservesLegacyNode() throws BackingStoreException {
        Preferences legacy = root.node("jp/recordhex/ui");
        legacy.put("theme", "dark");
        legacy.put("gridDisplay", "height=manual:32");
        legacy.put("extra", "preserved");

        assertEquals(32, GridTestAccess.displayHeight(GridDisplayStore.load(display)));
        assertEquals(AppTheme.DARK, ThemeStore.load(theme));
        assertTrue(root.nodeExists("jp/hexcel/ui"));
        Preferences current = root.node("jp/hexcel/ui");
        assertEquals("dark", current.get("theme", null));
        assertEquals("height=manual:32", current.get("gridDisplay", null));
        assertEquals("preserved", current.get("extra", null));
        assertTrue(root.nodeExists("jp/recordhex/ui"));
        assertEquals("dark", legacy.get("theme", null));
        assertEquals("height=manual:32", legacy.get("gridDisplay", null));
        assertEquals("preserved", legacy.get("extra", null));
    }

    @Test
    void usesExistingNodeWithoutMergingLegacyValues() {
        Preferences legacy = root.node("jp/recordhex/ui");
        legacy.put("theme", "dark");
        legacy.put("gridDisplay", "height=manual:32");
        legacy.put("extra", "legacy");
        Preferences current = root.node("jp/hexcel/ui");
        current.put("theme", "light");
        current.put("gridDisplay", "height=manual:24");

        assertEquals(AppTheme.LIGHT, ThemeStore.load(theme));
        assertEquals(24, GridTestAccess.displayHeight(GridDisplayStore.load(display)));
        assertNull(current.get("extra", null));
        assertEquals("dark", legacy.get("theme", null));
        assertEquals("height=manual:32", legacy.get("gridDisplay", null));
        assertEquals("legacy", legacy.get("extra", null));
    }

    @Test
    void keepsValuesWrittenAfterTheInitialNodeCheck() throws BackingStoreException {
        assertFalse(root.nodeExists("jp/hexcel/ui"));
        Map<String, String> legacyValues = Map.of("theme", "dark", "gridDisplay", "height=manual:32");
        Preferences current = root.node("jp/hexcel/ui");
        current.put("theme", "light");

        PreferencesNode.copyMissing(current, legacyValues);

        assertEquals("light", current.get("theme", null));
        assertEquals("height=manual:32", current.get("gridDisplay", null));
    }

    @Test
    void usesDefaultsWhenBothNodesAreMissing() {
        assertEquals(AppTheme.LIGHT, ThemeStore.load(theme));
        assertEquals(GridDisplay.SYSTEM, GridDisplayStore.load(display));
    }
}
