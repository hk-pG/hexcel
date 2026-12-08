package jp.recordhex.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Point;
import java.awt.datatransfer.Clipboard;
import java.nio.file.Path;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import jp.recordhex.core.LayoutStore;
import jp.recordhex.ui.ReviewDialogs.CloseChoice;
import org.junit.jupiter.api.Test;

/** Grid display settings: band height, square hex cells, shared column width, persistence. */
class GridDisplayTest {
    private static GridDisplay manual(int px) {
        return new GridDisplay(GridDisplay.HeightMode.MANUAL, px, null, 0f);
    }

    @Test
    void serializeParseRoundTripAndInvalidValues() {
        GridDisplay custom = new GridDisplay(GridDisplay.HeightMode.MANUAL, 32, "MS Gothic", 12f);
        assertEquals(custom, GridDisplay.parse(custom.serialize()));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse(null));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse(""));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("garbage"));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("height=manual:0;font=;;;"));
        assertEquals(GridDisplay.SYSTEM, GridDisplay.parse("height=manual:x"));
        GridDisplay auto = GridDisplay.parse("height=auto;font=default");
        assertEquals(GridDisplay.HeightMode.AUTO, auto.heightMode);
        assertFalse(auto.customFont());
        // A family containing the separator characters still round-trips.
        GridDisplay tricky = new GridDisplay(GridDisplay.HeightMode.AUTO, 0, "A;B@C", 9.5f);
        assertEquals(tricky, GridDisplay.parse(tricky.serialize()));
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
    void manualHeightStacksTwoBandsAndKeepsHexCellsSquare() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[64]), new Clipboard("d"))) {
                    HexGrid grid = new HexGrid(session, 8, () -> {
                    });
                    int autoBand = grid.bandHeight();
                    int autoWidth = grid.getColumnModel().getColumn(0).getWidth();
                    int autoHeight = grid.getRowHeight();
                    assertEquals(2 * autoBand + grid.getRowMargin(), autoHeight);

                    grid.applyDisplay(manual(40));
                    assertEquals(40, grid.bandHeight());
                    // Shared column width grows so the hex-only cell stays square.
                    assertEquals(Math.max(autoWidth, 40), grid.getColumnModel().getColumn(0).getWidth());
                    int sharedWidth = grid.getColumnModel().getColumn(0).getWidth();
                    assertEquals(2 * 40 + grid.getRowMargin(), grid.getRowHeight());

                    grid.setPreviewVisible(false);
                    assertEquals(sharedWidth, grid.getRowHeight(), "hex-only cell is square");
                    grid.setPreviewVisible(true);
                    assertEquals(sharedWidth, grid.getColumnModel().getColumn(0).getWidth(),
                            "column width is shared between preview modes");
                    assertEquals(2 * 40 + grid.getRowMargin(), grid.getRowHeight());

                    // Back to automatic restores the computed size.
                    grid.applyDisplay(GridDisplay.SYSTEM);
                    assertEquals(autoBand, grid.bandHeight());
                    assertEquals(autoWidth, grid.getColumnModel().getColumn(0).getWidth());
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void manualHeightBelowMinimumAppliesTheMinimum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                try (EditSession session = new EditSession(ByteSource.of(new byte[16]), new Clipboard("d"))) {
                    HexGrid grid = new HexGrid(session, 4, () -> {
                    });
                    int floor = grid.minBandHeight();
                    grid.applyDisplay(manual(4));
                    assertEquals(floor, grid.bandHeight(), "band height clamps to the text/frame minimum");
                    assertEquals(2 * floor + grid.getRowMargin(), grid.getRowHeight());
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void applyDisplayKeepsByteCaretRectangleWidthAndHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            byte[] data = new byte[400];
            for (int i = 0; i < data.length; i++)
                data[i] = (byte) i;
            try {
                try (EditSession session = new EditSession(ByteSource.of(data), new Clipboard("d"))) {
                    HexGrid grid = new HexGrid(session, 16, () -> {
                    });
                    JScrollPane scroll = new JScrollPane(grid);
                    scroll.setSize(400, 200);
                    scroll.doLayout();
                    session.edit(new long[] { 3 }, new byte[] { 0x55 });
                    grid.reveal(100);
                    grid.changeSelection(5, 2, false, false);
                    grid.changeSelection(6, 9, false, true);
                    long caret = grid.selectedIndex();
                    long firstRow = grid.firstLogicalRow();
                    long selTop = grid.rowNumber(grid.getSelectedRows()[0]);
                    long selBottom = grid.rowNumber(grid.getSelectedRows()[grid.getSelectedRows().length - 1]);
                    int selLeft = grid.getSelectedColumns()[0];
                    int selRight = grid.getSelectedColumns()[grid.getSelectedColumns().length - 1];
                    scroll.getViewport().setViewPosition(new Point(120, 80));
                    int firstColumn = grid.columnAtPoint(scroll.getViewport().getViewPosition());

                    grid.applyDisplay(manual(64));

                    assertEquals(caret, grid.selectedIndex(), "caret stays on the same byte");
                    assertEquals(firstRow, grid.firstLogicalRow(), "first visible logical row is preserved");
                    assertEquals(firstColumn, grid.columnAtPoint(scroll.getViewport().getViewPosition()),
                            "first visible column is preserved");
                    assertEquals(16, grid.getColumnCount(), "record width is unchanged");
                    assertEquals(0x55, session.get(3), "edited byte is unchanged");
                    assertTrue(session.dirty());
                    int[] rows = grid.getSelectedRows();
                    assertEquals(2, rows.length);
                    assertEquals(selTop, grid.rowNumber(rows[0]), "selection top keeps its logical row");
                    assertEquals(selBottom, grid.rowNumber(rows[rows.length - 1]),
                            "selection bottom keeps its logical row");
                    int[] cols = grid.getSelectedColumns();
                    assertEquals(selLeft, cols[0]);
                    assertEquals(selRight, cols[cols.length - 1]);
                    session.undo();
                    assertEquals((byte) 3, session.get(3), "undo still restores the edit");
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });
    }

    @Test
    void appAppliesSettingsToAllTabsFutureTabsAndPersists() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DisplayDialogs dialogs = new DisplayDialogs();
            MemoryStore store = new MemoryStore();
            ReviewApp app = new ReviewApp(new JPanel(), dialogs, new Clipboard("d"), LayoutStore.inMemory());
            app.configureDisplay(store);
            try {
                app.openSource(ByteSource.of(new byte[32]), null, "one");
                app.openSource(ByteSource.of(new byte[32]), null, "two");
                int before = app.gridAt(0).getRowHeight();

                // Cancel leaves everything untouched.
                dialogs.next = null;
                app.menuItem("グリッド表示設定…").doClick();
                assertEquals(GridDisplay.SYSTEM, app.display());
                assertEquals(before, app.gridAt(0).getRowHeight());
                assertNull(store.value);

                // Confirm applies to every open tab, persists, and reaches new tabs.
                dialogs.next = manual(48);
                app.menuItem("グリッド表示設定…").doClick();
                assertEquals(manual(48), app.display());
                assertEquals(manual(48).serialize(), store.value);
                for (int i = 0; i < app.tabCount(); i++) {
                    assertEquals(48, app.gridAt(i).bandHeight());
                }
                app.openSource(ByteSource.of(new byte[32]), null, "three");
                assertEquals(48, app.grid().bandHeight(), "new tabs inherit the setting");

                // A failed write still applies for this run and reports once.
                store.failWrite = true;
                dialogs.next = manual(60);
                app.menuItem("グリッド表示設定…").doClick();
                assertEquals(60, app.gridAt(0).bandHeight());
                assertEquals(manual(48).serialize(), store.value, "failed write keeps the old stored value");
                assertEquals(1, dialogs.notices);
            } finally {
                app.closeAll();
            }
        });
    }

    private static final class MemoryStore implements GridDisplayStore {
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

    private static final class DisplayDialogs implements ReviewDialogs {
        GridDisplay next;
        int notices;

        public Path chooseOpen() { return null; }

        public Path chooseSave(Path path) { return null; }

        public boolean confirmOverwrite(Path path) { return false; }

        public CloseChoice confirmClose(String name) { return CloseChoice.DISCARD; }

        public boolean offerAlternateSave() { return false; }

        public void error(String title, String message) {}

        public void notice(String title, String message, boolean warning) { notices++; }

        @Override
        public GridDisplay chooseGridDisplay(GridDisplay current, GridFonts fonts) { return next; }
    }
}
