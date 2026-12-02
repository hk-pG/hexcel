package jp.recordhex.ui;

import java.awt.datatransfer.Clipboard;
import java.awt.event.ActionEvent;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import static org.junit.jupiter.api.Assertions.*;

/**
 * HexGrid search structure, checked in BOTH directions ({@link HexGrid#findNext} /
 * {@link HexGrid#findPrevious}).
 * <p>
 * Property: wrapping. Forward scans {@code [origin, size)} then wraps to scan {@code [0, origin)};
 * backward scans {@code [0, origin]} then wraps to scan {@code [origin + 1, size - 1]}. The second
 * phase is bounded so a hit is not applied twice; a full cycle with no hit clears the hit.
 * <p>
 * Property: a changed run applies nothing. One shared check {@code same(run)} re-tests
 * {@code runId}, session revision, width, needle identity and mode — re-tested after the scan,
 * again after {@code beforeFound}, and once more before applying; an aborted ({@link HexGrid#escape})
 * or stale run applies no hit.
 */
class HexGridSearchBoundaryTest {

    // ---------- wrapping, both directions ----------

    @Test void forwardWrapsEndToStart() throws Exception {
        // width=4; needle 01 02 only at record 0 (index 0)
        byte[] data = {0x01, 0x02, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09};
        try (EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {});
                box[0] = grid;
                grid.setSearch("01 02", true);
                grid.reveal(8); // caret past the only hit
            });
            SwingUtilities.invokeAndWait(box[0]::findNext);
            finishSearch(box[0]);
            // first phase [origin, size) has no hit; wrapped phase [0, origin) finds index 0
            assertEquals(0, onEdt(box[0], HexGrid::selectedIndex), "forward wraps end→start");
        }
    }

    @Test void backwardWrapsStartToEnd() throws Exception {
        // width=4; needle 01 02 only at record 2 (index 8)
        byte[] data = {0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x01, 0x02, 0x09, 0x09};
        try (EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {});
                box[0] = grid;
                grid.setSearch("01 02", true);
                grid.reveal(0); // caret before the only hit
            });
            SwingUtilities.invokeAndWait(box[0]::findPrevious);
            finishSearch(box[0]);
            // first phase [0, origin] has no hit; wrapped phase [origin + 1, size - 1] finds index 8
            assertEquals(8, onEdt(box[0], HexGrid::selectedIndex), "backward wraps start→end");
        }
    }

    @Test void searchWrapsAtBothEdgesInBothDirections() throws Exception {
        // width=4; needle 01 02 at record 0 (index 0) and record 2 (index 8); full cycle
        byte[] data = {0x01, 0x02, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x01, 0x02, 0x09, 0x09};
        try (EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {});
                box[0] = grid;
                grid.setSearch("01 02", true);
                grid.reveal(0);
            });

            // forward: 0 → 8 → wrap → 0
            SwingUtilities.invokeAndWait(box[0]::findNext);
            finishSearch(box[0]);
            assertEquals(0, onEdt(box[0], HexGrid::selectedIndex));
            SwingUtilities.invokeAndWait(box[0]::findNext);
            finishSearch(box[0]);
            assertEquals(8, onEdt(box[0], HexGrid::selectedIndex));
            SwingUtilities.invokeAndWait(box[0]::findNext);
            finishSearch(box[0]);
            assertEquals(0, onEdt(box[0], HexGrid::selectedIndex), "forward one full cycle");

            // backward: 0 → wrap → 8 → 0
            SwingUtilities.invokeAndWait(box[0]::findPrevious);
            finishSearch(box[0]);
            assertEquals(8, onEdt(box[0], HexGrid::selectedIndex), "backward wraps start→end");
            SwingUtilities.invokeAndWait(box[0]::findPrevious);
            finishSearch(box[0]);
            assertEquals(0, onEdt(box[0], HexGrid::selectedIndex), "backward one full cycle");
        }
    }

    @Test void aMissClearsTheHitInBothDirections() throws Exception {
        byte[] data = {0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09, 0x09};
        try (EditSession session = new EditSession(ByteSource.of(data), new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {});
                box[0] = grid;
                grid.setSearch("01", true);
            });
            SwingUtilities.invokeAndWait(box[0]::findNext);
            finishSearch(box[0]);
            assertEquals(-1, onEdt(box[0], HexGrid::currentHit));
            SwingUtilities.invokeAndWait(box[0]::findPrevious);
            finishSearch(box[0]);
            assertEquals(-1, onEdt(box[0], HexGrid::currentHit));
        }
    }

    // ---------- changed run applies nothing, both directions ----------

    @Test void findPreviousAppliesNothingAfterRevisionChange() throws Exception {
        long size = 80_000;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }
            public byte get(long index) { return index == 0 ? (byte) 0x5A : 0; } // hit at the very start
        }, new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            AtomicInteger chunks = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 64, () -> {});
                box[0] = grid;
                grid.searchBudget(500);
                grid.reveal(size - 1);
                grid.setSearch("5A", true);
                chunks.set(0);
                // bump revision mid-scan, before the scan reaches index 0
                grid.onSearchChunk(() -> {
                    if (chunks.incrementAndGet() == 2) session.overwrite(size - 1, (byte) 0x01);
                });
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                // stale match at index 0 must not be applied after the session changed
                assertEquals(-1, box[0].currentHit());
                assertNotEquals(0, box[0].selectedIndex());
                box[0].onSearchChunk(null);
            });
        }
    }

    @Test void findPreviousAppliesNothingAfterQueryChange() throws Exception {
        long size = 80_000;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }
            public byte get(long index) { return index == 0 ? (byte) 0x5A : 0; }
        }, new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            AtomicInteger chunks = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 64, () -> {});
                box[0] = grid;
                grid.searchBudget(500);
                grid.reveal(size - 1);
                grid.setSearch("5A", true);
                chunks.set(0);
                grid.onSearchChunk(() -> {
                    if (chunks.incrementAndGet() == 2) grid.setSearch("FF", true); // query change invalidates run
                });
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].currentHit());
                assertEquals("FF", box[0].searchQuery());
                box[0].onSearchChunk(null);
            });
        }
    }

    @Test void findPreviousAppliesNothingAfterWidthChange() throws Exception {
        long size = 80_000;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }
            public byte get(long index) { return index == 0 ? (byte) 0x5A : 0; }
        }, new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            AtomicInteger chunks = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 64, () -> {});
                box[0] = grid;
                grid.searchBudget(500);
                grid.reveal(size - 1);
                grid.setSearch("5A", true);
                chunks.set(0);
                grid.onSearchChunk(() -> {
                    if (chunks.incrementAndGet() == 2) grid.rewrap(32); // width change invalidates run
                });
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].currentHit());
                assertNotEquals(0, box[0].selectedIndex());
                box[0].onSearchChunk(null);
            });
        }
    }

    @Test void findPreviousAppliesNothingAfterAbort() throws Exception {
        long size = 80_000;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }
            public byte get(long index) { return index == 0 ? (byte) 0x5A : 0; }
        }, new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            AtomicInteger chunks = new AtomicInteger();
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 64, () -> {});
                box[0] = grid;
                grid.searchBudget(500);
                grid.reveal(size - 1);
                grid.setSearch("5A", true);
                chunks.set(0);
                grid.onSearchChunk(() -> {
                    if (chunks.incrementAndGet() == 2) press(grid, KeyStroke.getKeyStroke("ESCAPE")); // abort
                });
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].currentHit());
                assertNotEquals(0, box[0].selectedIndex());
                box[0].onSearchChunk(null);
            });
        }
    }

    @Test void findPreviousAppliesNothingWhenBeforeFoundInvalidates() throws Exception {
        // beforeFound fires after the match is known; the re-checked same(run) then rejects it
        byte[] data = {0x00, 0x00, 0x5A, 0x00};
        try (EditSession session = new EditSession(ByteSource.of(data.clone()), new Clipboard("test"))) {
            HexGrid[] box = new HexGrid[1];
            SwingUtilities.invokeAndWait(() -> {
                HexGrid grid = new HexGrid(session, 4, () -> {});
                box[0] = grid;
                grid.reveal(3);
                grid.setSearch("5A", true);
                grid.beforeSearchMatch(() -> session.overwrite(2, (byte) 0x02)); // mutate the match site
                grid.findPrevious();
            });
            finishSearch(box[0]);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(-1, box[0].currentHit());
                assertEquals(0x02, session.get(2));
                assertNotEquals(2, box[0].selectedIndex());
                box[0].beforeSearchMatch(null);
            });
        }
    }

    // ---------- helpers ----------

    private static void press(HexGrid grid, KeyStroke key) {
        for (int condition : new int[] {JComponent.WHEN_FOCUSED, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT}) {
            Object binding = grid.getInputMap(condition).get(key);
            if (binding != null) {
                var action = grid.getActionMap().get(binding);
                assertNotNull(action, binding.toString());
                action.actionPerformed(new ActionEvent(grid, 0, ""));
                return;
            }
        }
    }

    private static long onEdt(HexGrid grid, java.util.function.ToLongFunction<HexGrid> read) throws Exception {
        long[] value = new long[1];
        SwingUtilities.invokeAndWait(() -> value[0] = read.applyAsLong(grid));
        return value[0];
    }

    private static void finishSearch(HexGrid grid) throws Exception {
        for (int i = 0; i < 100_000 && grid.searchRunning(); i++) SwingUtilities.invokeAndWait(() -> {});
        assertFalse(grid.searchRunning(), "search still running");
        if (grid.searchFailure() != null) throw new AssertionError(grid.searchFailure());
    }
}
