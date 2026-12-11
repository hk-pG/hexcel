package jp.hexcel.core.edit;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import jp.hexcel.core.AtomicReplaceException;
import jp.hexcel.core.WrapLayout;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Small reference file, fixed expectations. Width 4 over
 * {@code 01 02 03 04 | 05 06 07 08 | 09 0A}; deleting the middle row leaves
 * {@code 01 02 03 04 | 09 0A}. One delete is one undo step; history is byte-position based.
 */
class DeleteRecordsTest {
    private static final byte[] REFERENCE = { 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A };
    private static final int WIDTH = 4;

    private static EditSession session(byte[] bytes) {
        return new EditSession(ByteSource.of(bytes), new MemoryClipboard());
    }

    private static byte[] bytes(EditSession session) {
        byte[] out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++)
            out[i] = session.get(i);
        return out;
    }

    // --- byte range in WrapLayout -------------------------------------------------

    @Test
    void recordRangeCoversWholeRowsRegardlessOfColumn() {
        WrapLayout layout = new WrapLayout(WIDTH);
        long length = REFERENCE.length;
        // middle row
        assertEquals(new WrapLayout.Range(4, 8), layout.recordRange(1, 1, length));
        // rectangle across two full rows
        assertEquals(new WrapLayout.Range(4, 10), layout.recordRange(1, 2, length));
        // first row
        assertEquals(new WrapLayout.Range(0, 4), layout.recordRange(0, 0, length));
        // short final row contributes only existing bytes
        assertEquals(new WrapLayout.Range(8, 10), layout.recordRange(2, 2, length));
        // everything
        assertEquals(new WrapLayout.Range(0, length), layout.recordRange(0, 2, length));
        // width 1 degenerate
        assertEquals(new WrapLayout.Range(3, 4), new WrapLayout(1).recordRange(3, 3, length));
    }

    @Test
    void recordRangeRejectsBadRows() {
        WrapLayout layout = new WrapLayout(WIDTH);
        assertThrows(IndexOutOfBoundsException.class, () -> layout.recordRange(-1, 0, REFERENCE.length));
        assertThrows(IndexOutOfBoundsException.class, () -> layout.recordRange(1, 0, REFERENCE.length));
        assertThrows(IndexOutOfBoundsException.class, () -> layout.recordRange(0, 3, REFERENCE.length));
        assertThrows(IndexOutOfBoundsException.class, () -> layout.recordRange(0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> layout.recordRange(0, 0, -1));
    }

    @Test
    void recordRangeHandlesLongBoundaries() {
        WrapLayout layout = new WrapLayout(4);
        long huge = Long.MAX_VALUE;
        long rows = layout.rows(huge);
        long lastRow = rows - 1;
        WrapLayout.Range range = layout.recordRange(lastRow, lastRow, huge);
        assertEquals(huge - 3, range.start());
        assertEquals(huge, range.end());
        // large logical position, small range
        WrapLayout.Range mid = layout.recordRange(lastRow - 1, lastRow - 1, huge);
        assertEquals(huge - 7, mid.start());
        assertEquals(huge - 3, mid.end());
    }

    // --- single row, multi-row, edges --------------------------------------------

    @Test
    void deletesMiddleRowAndPullsTailForward() throws Exception {
        try (var session = session(REFERENCE)) {
            long cursor = session.deleteRecords(1, 1, WIDTH);
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A }, bytes(session));
            assertEquals(4L, cursor);
            assertTrue(session.dirty());
            // shifted-only bytes are not marked changed
            for (int i = 0; i < 4; i++)
                assertFalse(session.changed(i), "byte " + i);
            assertFalse(session.changed(4));
            assertFalse(session.changed(5));
            assertEquals(0x09, session.get(4));
            assertEquals(0x0A, session.get(5));
        }
    }

    @Test
    void deletesRectangleAllRowsInRangeRegardlessOfColumn() throws Exception {
        try (var session = session(REFERENCE)) {
            // select any column; whole rows 1..2 are removed
            long cursor = session.deleteRecords(1, 2, WIDTH);
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04 }, bytes(session));
            assertEquals(0L, cursor); // nothing follows, last remaining row start (row 0, col 0)
            assertTrue(session.dirty());
            for (int i = 0; i < 4; i++)
                assertFalse(session.changed(i));
        }
    }

    @Test
    void deletesFirstRow() throws Exception {
        try (var session = session(REFERENCE)) {
            long cursor = session.deleteRecords(0, 0, WIDTH);
            assertArrayEquals(new byte[] { 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A }, bytes(session));
            assertEquals(0L, cursor);
            for (int i = 0; i < 6; i++)
                assertFalse(session.changed(i));
        }
    }

    @Test
    void deletesShortFinalRowRemovingOnlyExistingBytes() throws Exception {
        try (var session = session(REFERENCE)) {
            long before = session.size();
            long cursor = session.deleteRecords(2, 2, WIDTH);
            // last row has only 2 bytes; size drops by 2
            assertEquals(8L, session.size());
            assertEquals(before - 2, session.size());
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08 }, bytes(session));
            // tail deletion: cursor to last remaining row, first column
            assertEquals(4L, cursor);
            // undo restores the two bytes
            assertEquals(8L, session.undo());
            assertArrayEquals(REFERENCE, bytes(session));
            assertFalse(session.dirty());
        }
    }

    @Test
    void deletesEverythingToZeroBytes() throws Exception {
        try (var session = session(REFERENCE)) {
            long cursor = session.deleteRecords(0, 2, WIDTH);
            assertEquals(0L, session.size());
            assertEquals(-1L, cursor);
            assertTrue(session.dirty());
            // one undo restores all
            assertEquals(0L, session.undo());
            assertArrayEquals(REFERENCE, bytes(session));
            assertFalse(session.dirty());
            // redo deletes again to empty
            assertEquals(-1L, session.redo());
            assertEquals(0L, session.size());
            assertTrue(session.dirty());
        }
    }

    // --- history -----------------------------------------------------------------

    @Test
    void oneUndoRestoresAndOneRedoDeletesSameRange() throws Exception {
        try (var session = session(REFERENCE)) {
            session.deleteRecords(1, 1, WIDTH);
            assertEquals(6, session.size());
            // undo restores original position and moves to restored first row
            assertEquals(4L, session.undo());
            assertArrayEquals(REFERENCE, bytes(session));
            assertFalse(session.dirty());
            // redo deletes the same byte range
            long redoCursor = session.redo();
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A }, bytes(session));
            assertEquals(4L, redoCursor);
            assertTrue(session.dirty());
        }
    }

    @Test
    void redoRangeIsBytePositionNotRecomputedFromWidth() throws Exception {
        try (var session = session(REFERENCE)) {
            session.deleteRecords(1, 1, WIDTH); // delete bytes [4,8)
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A }, bytes(session));
            session.undo();
            assertArrayEquals(REFERENCE, bytes(session));
            // width is not part of history; redo still deletes exactly [4,8)
            assertEquals(4L, session.redo());
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A }, bytes(session));
        }
    }

    @Test
    void deletingOverwrittenBytesRestoresThemWithOneUndo() throws Exception {
        try (var session = session(REFERENCE)) {
            session.overwrite(5, (byte) 0x99); // overwritten byte inside the range
            session.overwrite(9, (byte) 0x88); // overwritten retained byte outside the range
            byte[] before = bytes(session);
            session.deleteRecords(1, 1, WIDTH);
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x09, (byte) 0x88 }, bytes(session));
            // retained overwritten byte keeps its change mark after the shift
            assertTrue(session.changed(5));
            assertFalse(session.changed(4));
            // one undo restores both the range and its internal override
            session.undo();
            assertArrayEquals(before, bytes(session));
            assertTrue(session.changed(5));
            assertTrue(session.changed(9));
            // retained overwritten byte survived
            assertEquals((byte) 0x88, session.get(9));
        }
    }

    @Test
    void deletingInsertedBytesRestoresThemWithOneUndo() throws Exception {
        try (var session = session(REFERENCE)) {
            session.insertRecord(0, WIDTH); // inserted row 1 below row 0
            byte[] before = bytes(session);
            boolean changedBefore4 = session.changed(4);
            session.deleteRecords(1, 1, WIDTH); // delete the inserted row
            assertArrayEquals(REFERENCE, bytes(session));
            assertFalse(session.dirty()); // inserted row removed; original restored
            session.undo(); // undo delete -> restore inserted row
            assertArrayEquals(before, bytes(session));
            assertEquals(changedBefore4, session.changed(4));
            assertTrue(session.changed(4));
            session.redo(); // redo delete removes it again
            assertArrayEquals(REFERENCE, bytes(session));
        }
    }

    @Test
    void deletingRangeMixingSourceOverwrittenAndInsertedRestoresExactly() throws Exception {
        try (var session = session(REFERENCE)) {
            session.overwrite(1, (byte) 0xAA); // overwritten original byte
            session.insertRecord(0, WIDTH); // inserted span at 0; original shifts to 4
            session.overwrite(5, (byte) 0xBB); // overwritten original (was 0x01 at index1->5)
            session.overwrite(6, (byte) 0xCC); // overwritten original (was 0xAA at index5->6? no, shifted)
            byte[] before = bytes(session);
            int n = before.length;
            boolean[] changedBefore = new boolean[n];
            for (int i = 0; i < n; i++)
                changedBefore[i] = session.changed(i);

            // delete a range spanning inserted + original + overwritten bytes
            long rows = (n + WIDTH - 1) / WIDTH;
            long firstRow = 0;
            long lastRow = Math.min(rows - 1, 1);
            session.deleteRecords(firstRow, lastRow, WIDTH);

            session.undo(); // one undo restores everything exactly
            assertArrayEquals(before, bytes(session));
            for (int i = 0; i < n; i++)
                assertEquals(changedBefore[i], session.changed(i), "byte " + i);
            assertEquals(n, session.size());
        }
    }

    @Test
    void retainedOverwrittenBytesKeepMarksShiftedOnlyBytesDoNot() throws Exception {
        try (var session = session(REFERENCE)) {
            session.overwrite(8, (byte) 0x77); // overwritten retained byte after the range
            session.deleteRecords(0, 0, WIDTH);
            // byte formerly at 8 (0x77) now at 4, still changed
            assertTrue(session.changed(4));
            assertEquals((byte) 0x77, session.get(4));
            // shifted-only bytes not changed
            assertFalse(session.changed(0));
            assertFalse(session.changed(1));
            // undo returns to exactly previous state
            session.undo();
            assertTrue(session.changed(8));
            assertFalse(session.changed(0));
        }
    }

    @Test
    void randomMixOfEditsInsertsDeletesUndoRedoMatchesReferenceContent() throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        int width = 4;
        var snaps = new java.util.ArrayList<byte[]>();
        snaps.add(initial.clone());
        int step = 0;
        var rng = new java.util.Random(54054);
        try (var session = session(initial)) {
            for (int i = 0; i < 800; i++) {
                byte[] current = snaps.get(step);
                switch (rng.nextInt(6)) {
                case 0 -> {
                    session.undo();
                    if (step > 0) step--;
                }
                case 1 -> {
                    session.redo();
                    if (step + 1 < snaps.size()) step++;
                }
                case 2 -> { // overwrite
                    if (current.length == 0) {
                        /* skip */ } else {
                        int index = rng.nextInt(current.length);
                        byte value = (byte) rng.nextInt(8);
                        session.overwrite(index, value);
                        byte[] next = current.clone();
                        if (next[index] != value) {
                            next[index] = value;
                            snaps.subList(++step, snaps.size()).clear();
                            snaps.add(next);
                        }
                    }
                }
                case 3 -> { // insert
                    long rows = current.length == 0 ? 1 : (current.length + width - 1) / width;
                    long row = current.length == 0 ? 0 : rng.nextInt((int) rows);
                    session.insertRecord(row, width);
                    snaps.subList(++step, snaps.size()).clear();
                    snaps.add(refInsert(current, row, width));
                }
                default -> { // delete a random row range
                    if (current.length == 0) {
                        /* skip */ } else {
                        long rows = (current.length + width - 1) / width;
                        long first = rng.nextInt((int) rows);
                        long last = first + rng.nextInt((int) (rows - first));
                        session.deleteRecords(first, last, width);
                        snaps.subList(++step, snaps.size()).clear();
                        snaps.add(refDelete(current, first, last, width));
                    }
                }
                }
                byte[] expected = snaps.get(step);
                assertEquals(expected.length, session.size(), "size at step " + i);
                for (int n = 0; n < expected.length; n++)
                    assertEquals(expected[n], session.get(n), "byte " + n + " at step " + i);
            }
        }
    }

    private static byte[] refInsert(byte[] current, long row, int width) {
        if (current.length == 0) {
            byte[] next = new byte[width];
            java.util.Arrays.fill(next, (byte) 0x20);
            return next;
        }
        int start = (int) (row * width);
        int end = Math.min(start + width, current.length);
        int pad = start + width - end;
        byte[] next = new byte[current.length + pad + width];
        System.arraycopy(current, 0, next, 0, end);
        java.util.Arrays.fill(next, end, end + pad + width, (byte) 0x20);
        System.arraycopy(current, end, next, end + pad + width, current.length - end);
        return next;
    }

    private static byte[] refDelete(byte[] current, long firstRow, long lastRow, int width) {
        int start = (int) (firstRow * width);
        int end = (int) Math.min(current.length, (lastRow + 1) * width);
        byte[] next = new byte[current.length - (end - start)];
        System.arraycopy(current, 0, next, 0, start);
        System.arraycopy(current, end, next, start, current.length - end);
        return next;
    }

    // --- history spill failure ---------------------------------------------------

    @Test
    void spillFailureKeepsContentChangeAndHistory(@TempDir Path temp) throws Exception {
        Path blocker = Files.write(temp.resolve("not-dir"), new byte[] { 1 });
        Path spill = blocker.resolve("history");
        int one = EditPayload.encodedSize(1);
        try (var session = new EditSession(ByteSource.of(REFERENCE), new MemoryClipboard(),
                one, Integer.MAX_VALUE, spill)) {
            session.overwrite(0, (byte) 9);
            session.undo(); // earlier edit sits on redo; undo stack empty
            byte[] before = bytes(session);
            boolean dirtyBefore = session.dirty();
            boolean changed0 = session.changed(0);

            UncheckedIOException failed = assertThrows(UncheckedIOException.class,
                    () -> session.deleteRecords(1, 1, WIDTH));
            assertInstanceOf(IOException.class, failed.getCause());
            // content, change state unchanged
            assertArrayEquals(before, bytes(session));
            assertEquals(dirtyBefore, session.dirty());
            assertEquals(changed0, session.changed(0));
            assertEquals(REFERENCE.length, session.size());
            assertFalse(Files.exists(spill));
            // existing undo/redo unaffected: no delete pushed; the earlier redo still works
            assertEquals(-1L, session.undo()); // undo stack empty
            assertEquals(0L, session.redo()); // redo the overwrite
            assertEquals((byte) 9, session.get(0));
            // the failed delete did not clear redo nor add an undo
            assertEquals(-1L, session.redo());
            session.undo(); // undo overwrite again
            assertArrayEquals(REFERENCE, bytes(session));
        }
    }

    @Test
    void spilledDeleteRestoresExactly(@TempDir Path temp) throws Exception {
        byte[] initial = REFERENCE;
        Path spill = temp.resolve("history");
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard(),
                0, Integer.MAX_VALUE, spill)) {
            session.overwrite(5, (byte) 0x99);
            session.deleteRecords(1, 1, WIDTH);
            byte[] afterDelete = bytes(session);
            session.undo(); // undo delete (spilled)
            session.undo(); // undo overwrite (spilled)
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            session.redo();
            session.redo();
            assertArrayEquals(afterDelete, bytes(session));
        }
        assertFalse(Files.exists(spill));
    }

    // --- large logical positions -------------------------------------------------

    @Test
    void hugeLogicalPositionSmallRange() throws Exception {
        ByteSource huge = new ByteSource() {
            public long size() { return Long.MAX_VALUE; }

            public byte get(long index) { return (byte) (index & 0xFF); }
        };
        try (var session = new EditSession(huge, new MemoryClipboard())) {
            long rows = new WrapLayout(WIDTH).rows(Long.MAX_VALUE);
            long lastRow = rows - 1;
            long lastRowStart = lastRow * WIDTH;
            long cursor = session.deleteRecords(lastRow, lastRow, WIDTH);
            // only the trailing fragment at the very end is removed
            assertEquals(lastRowStart, session.size());
            // tail deletion cursor on last remaining row start
            assertEquals(new WrapLayout(WIDTH).index(new WrapLayout(WIDTH).row(session.size() - 1), 0, session.size()),
                    cursor);
            assertTrue(session.dirty());
            // undo restores exactly
            assertEquals(lastRowStart, session.undo());
            assertEquals(Long.MAX_VALUE, session.size());
            assertFalse(session.dirty());
        }
    }

    // --- save before/after: failure and restoration ------------------------------

    @Test
    void deleteThenSaveThenReopenMatchesExpectedBytes(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("ref.bin"), REFERENCE);
        byte[] expected = { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A };
        try (var session = new EditSession(ByteSource.open(path), new MemoryClipboard())) {
            session.bind(path);
            session.deleteRecords(1, 1, WIDTH);
            session.save(path);
            assertArrayEquals(expected, Files.readAllBytes(path));
            assertFalse(session.dirty());
        }
        try (var again = new EditSession(ByteSource.open(path), new MemoryClipboard())) {
            assertArrayEquals(expected, bytes(again));
            assertFalse(again.dirty());
        }
    }

    @Test
    void historyUsableAfterSaveAndBaselineIsLastSave(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("ref.bin"), REFERENCE);
        byte[] saved = { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A };
        try (var session = new EditSession(ByteSource.open(path), new MemoryClipboard())) {
            session.bind(path);
            session.deleteRecords(1, 1, WIDTH);
            session.save(path);
            assertArrayEquals(saved, bytes(session));
            assertFalse(session.dirty());
            assertFalse(session.changed(4));

            // undo after save restores removed bytes; baseline is the saved file
            session.undo();
            assertArrayEquals(REFERENCE, bytes(session));
            assertTrue(session.dirty());
            // original-file bytes restored are not "changed" against... they are not in saved baseline -> changed
            // restored shifted-only bytes are not marked changed beyond restoration needs; content differs from saved
            // redo after save removes the same byte range again and clears unsaved mark
            session.redo();
            assertArrayEquals(saved, bytes(session));
            assertFalse(session.dirty());
            assertFalse(session.changed(4));
            // saved file on disk untouched by history
            assertArrayEquals(saved, Files.readAllBytes(path));
        }
    }

    @Test
    void restoredContentEqualsSavedClearsUnsavedMark(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("ref.bin"), REFERENCE);
        try (var session = new EditSession(ByteSource.open(path), new MemoryClipboard())) {
            session.bind(path);
            session.deleteRecords(1, 1, WIDTH);
            session.save(path);
            session.undo(); // back to pre-save content -> dirty vs saved
            assertTrue(session.dirty());
            session.redo(); // back to saved content -> clean
            assertFalse(session.dirty());
            // manually restore saved bytes by redoing; unsaved clears
            assertArrayEquals(new byte[] { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A }, bytes(session));
        }
    }

    @Test
    void failedSaveKeepsOriginalFileSessionAndHistory(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("ref.bin"), REFERENCE);
        byte[] edited = { 0x01, 0x02, 0x03, 0x04, 0x09, 0x0A };
        try (var session = new EditSession(ByteSource.open(path), new MemoryClipboard())) {
            session.bind(path);
            session.deleteRecords(1, 1, WIDTH);
            byte[] inMemory = bytes(session);

            // failure while writing the temp file (before replacement)
            assertThrows(IOException.class, () -> session.save(path, writeFails()));
            assertArrayEquals(REFERENCE, Files.readAllBytes(path)); // original file intact
            assertArrayEquals(inMemory, bytes(session));
            assertTrue(session.dirty());
            assertNoTemps(temp);

            // failure at replacement (after temp written, before/at replace)
            assertThrows(IOException.class, () -> session.save(path, replaceFails()));
            assertArrayEquals(REFERENCE, Files.readAllBytes(path));
            assertArrayEquals(inMemory, bytes(session));
            assertTrue(session.dirty());
            assertNoTemps(temp);

            // atomic replace unsupported
            assertThrows(AtomicReplaceException.class, () -> session.save(path, atomicReplaceFails()));
            assertArrayEquals(REFERENCE, Files.readAllBytes(path));
            assertArrayEquals(inMemory, bytes(session));
            assertTrue(session.dirty());
            assertNoTemps(temp);

            // history still works after failed saves
            session.undo();
            assertArrayEquals(REFERENCE, bytes(session));
            session.redo();
            assertArrayEquals(edited, bytes(session));
            assertTrue(session.dirty());

            // a real save afterwards succeeds
            session.save(path);
            assertArrayEquals(edited, Files.readAllBytes(path));
            assertFalse(session.dirty());
        }
    }

    // --- helpers -----------------------------------------------------------------

    private static SaveIo writeFails() {
        return new SaveIo() {
            @Override
            void write(Path file, LogicalBytes bytes) throws IOException {
                Files.write(file, new byte[] { 1 });
                throw new IOException("書き込み途中");
            }
        };
    }

    private static SaveIo replaceFails() {
        return new SaveIo() {
            @Override
            void replace(Path file, Path target) throws IOException {
                throw new IOException("置換に失敗");
            }
        };
    }

    private static SaveIo atomicReplaceFails() {
        return new SaveIo() {
            @Override
            void replace(Path file, Path target) throws IOException {
                throw new AtomicReplaceException(
                        new java.nio.file.AtomicMoveNotSupportedException(file.toString(), target.toString(), "test"));
            }
        };
    }

    private static void assertNoTemps(Path dir) throws IOException {
        try (var list = Files.list(dir)) {
            assertTrue(list.noneMatch(p -> p.getFileName().toString().contains(".tmp")));
        }
    }
}
