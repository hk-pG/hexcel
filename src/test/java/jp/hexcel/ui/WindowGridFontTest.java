package jp.hexcel.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Font;
import java.awt.datatransfer.Clipboard;
import java.nio.file.Path;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.ui.AppDialogs.CloseChoice;
import jp.hexcel.testing.MemoryClipboard;
import jp.hexcel.ui.grid.GridDisplay;
import jp.hexcel.ui.grid.GridTestAccess;
import jp.hexcel.ui.grid.HexGrid;
import org.junit.jupiter.api.Test;

class WindowGridFontTest {
    private static GridDisplay font(String family, float size) {
        return GridTestAccess.automaticDisplay(family, size);
    }

    @Test
    void persistedFontSurvivesStoreRoundTripAndReapply() throws Exception {
        MemoryStore store = new MemoryStore();
        GridDisplay custom = font("Fake Mono", 24f);
        store.write(custom.serialize());
        GridDisplay loaded = GridDisplayStore.load(store);
        assertEquals(custom, loaded);
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[16]),
                        new MemoryClipboard())) {
                    HexGrid grid = GridTestAccess.newGrid(session, 4);
                    grid.controls().setFonts(GridTestAccess.testFonts());
                    grid.controls().setDisplay(loaded);
                    assertEquals("Monospaced", grid.getFont().getFamily());
                    assertEquals(24f, grid.getFont().getSize2D(), 0.01);
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void themeSwitchKeepsSpecifiedFontAndDefaultFollowsTheme() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var laf = UIManager.getLookAndFeel();
            var metal = javax.swing.plaf.metal.MetalLookAndFeel.getCurrentTheme();
            FontDialogs dialogs = new FontDialogs();
            MemoryThemeStore themeStore = new MemoryThemeStore();
            MainWindowFixture app = new MainWindowFixture(new JPanel(), dialogs, new Clipboard("font"),
                    LayoutStore.inMemory());
            app.configureFonts(GridTestAccess.testFonts());
            app.configureTheme(themeStore, AppTheme::install);
            try {
                app.openSource(ByteSource.of(new byte[256]), null, "one");
                HexGrid grid = app.gridAt(0);
                app.applyDisplay(font("Fake Serif", 28f));
                Font specified = grid.getFont();
                assertEquals("Serif", specified.getFamily());

                app.switchTheme(AppTheme.DARK);
                assertEquals(specified, grid.getFont(), "specified font survives the LAF reset");
                app.switchTheme(AppTheme.LIGHT);
                assertEquals(specified, grid.getFont());

                app.applyDisplay(GridDisplay.SYSTEM);
                assertEquals(UIManager.getFont("Table.font"), grid.getFont(),
                        "system default tracks the current theme");
                app.switchTheme(AppTheme.DARK);
                assertEquals(UIManager.getFont("Table.font"), grid.getFont());
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            } finally {
                app.closeAll();
                try {
                    javax.swing.plaf.metal.MetalLookAndFeel.setCurrentTheme(metal);
                    UIManager.setLookAndFeel(laf);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
        });
    }

    private static final class MemoryStore implements GridDisplayStore {
        String value;

        public String read() { return value; }

        public void write(String next) { value = next; }
    }

    private static final class MemoryThemeStore implements ThemeStore {
        public String read() { return "light"; }

        public void write(String value) {
        }
    }

    private static final class FontDialogs implements AppDialogs {
        public Path chooseOpen() { return null; }

        public Path chooseSave(Path path) { return null; }

        public boolean confirmOverwrite(Path path) { return false; }

        public CloseChoice confirmClose(String name) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) {}

        public void notice(String title, String message, boolean warning) {}
    }
}
