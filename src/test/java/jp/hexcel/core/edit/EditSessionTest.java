package jp.hexcel.core.edit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class EditSessionTest {
    @Test
    void confirmedOperationsMatchReferenceSnapshots() throws Exception {
        byte[] initial = { 0, 1, 2, 3, 4, 5 };
        List<byte[]> snapshots = new ArrayList<>();
        snapshots.add(initial);
        int step = 0;
        Random rng = new Random(202512);
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard())) {
            for (int i = 0; i < 2000; i++) {
                switch (rng.nextInt(4)) {
                case 0 -> {
                    session.undo();
                    if (step > 0) step--;
                }
                case 1 -> {
                    session.redo();
                    if (step + 1 < snapshots.size()) step++;
                }
                default -> {
                    int index = rng.nextInt(initial.length);
                    byte value = (byte) rng.nextInt(6);
                    session.overwrite(index, value);
                    byte[] next = snapshots.get(step).clone();
                    if (next[index] != value) {
                        next[index] = value;
                        snapshots.subList(++step, snapshots.size()).clear();
                        snapshots.add(next);
                    }
                }
                }
                for (int n = 0; n < initial.length; n++) {
                    assertEquals(snapshots.get(step)[n], session.get(n));
                    assertEquals(initial[n] != snapshots.get(step)[n], session.changed(n));
                }
                assertEquals(!Arrays.equals(initial, snapshots.get(step)), session.dirty());
            }
        }
    }

    @Test
    void openAndEditAcrossBlockBoundaryLeaveOriginalIntact(@TempDir Path temp) throws Exception {
        byte[] bytes = new byte[65537];
        bytes[65535] = (byte) 0xff;
        Path path = Files.write(temp.resolve("sample.bin"), bytes);
        MemoryClipboard clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.open(path), clipboard)) {
            session.overwrite(65536, (byte) 0x4a);
            session.copyByte(65536);
            assertEquals("4A", clipboard.text());
            assertEquals((byte) 0xff, session.get(65535));
            assertEquals(65536L, session.undo());
            assertFalse(session.dirty());
            session.overwrite(65536, (byte) 0);
            assertEquals(65536L, session.redo());
        }
        assertArrayEquals(bytes, Files.readAllBytes(path));
    }

    @Test
    void multiSiteEditsMatchReferenceSnapshots() throws Exception {
        byte[] initial = { 0, 1, 2, 3, 4, 5, 6, 7 };
        List<byte[]> snapshots = new ArrayList<>();
        snapshots.add(initial);
        int step = 0;
        Random rng = new Random(202612);
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard())) {
            for (int i = 0; i < 1000; i++) {
                switch (rng.nextInt(4)) {
                case 0 -> {
                    session.undo();
                    if (step > 0) step--;
                }
                case 1 -> {
                    session.redo();
                    if (step + 1 < snapshots.size()) step++;
                }
                default -> {
                    int count = 1 + rng.nextInt(4);
                    long[] indexes = new long[count];
                    byte[] values = new byte[count];
                    var used = new HashSet<Integer>();
                    for (int n = 0; n < count; n++) {
                        int index;
                        do
                            index = rng.nextInt(initial.length);
                        while (!used.add(index));
                        indexes[n] = index;
                        values[n] = (byte) rng.nextInt(6);
                    }
                    session.edit(indexes, values);
                    byte[] next = snapshots.get(step).clone();
                    boolean changed = false;
                    for (int n = 0; n < count; n++) {
                        int index = (int) indexes[n];
                        if (next[index] != values[n]) {
                            next[index] = values[n];
                            changed = true;
                        }
                    }
                    if (changed) {
                        snapshots.subList(++step, snapshots.size()).clear();
                        snapshots.add(next);
                    }
                }
                }
                byte[] expected = snapshots.get(step);
                for (int n = 0; n < initial.length; n++) {
                    assertEquals(expected[n], session.get(n));
                    assertEquals(initial[n] != expected[n], session.changed(n));
                }
                assertEquals(!Arrays.equals(initial, expected), session.dirty());
            }
        }
    }

    @Test
    void multiByteEditIsOneUndoStep() throws Exception {
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3 }), new MemoryClipboard())) {
            session.edit(new long[] { 0, 1, 2 }, new byte[] { 0, 5, 6 });
            assertFalse(session.changed(0));
            assertTrue(session.changed(1));
            assertTrue(session.changed(2));
            assertEquals(1L, session.undo());
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());

            session.edit(new long[] { 0, 2 }, new byte[] { 9, 8 });
            session.undo();
            session.edit(new long[] { 0, 2 }, new byte[] { 0, 2 });
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] { 9, 1, 8, 3 }, bytes(session));
            session.undo();
            session.overwrite(1, (byte) 7);
            assertEquals(-1L, session.redo());
            assertArrayEquals(new byte[] { 0, 7, 2, 3 }, bytes(session));
            assertTrue(session.changed(1));
            assertFalse(session.changed(0));

            session.overwrite(1, (byte) 1);
            assertFalse(session.dirty());
            assertEquals(1L, session.undo());
            assertEquals(7, session.get(1));
            assertTrue(session.dirty());
        }
    }

    @Test
    void rejectedEditKeepsRedo() throws Exception {
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3 }), new MemoryClipboard())) {
            session.edit(new long[] { 0, 3 }, new byte[] { 4, 5 });
            assertEquals(0L, session.undo());
            session.edit(new long[0], new byte[0]);
            assertThrows(IllegalArgumentException.class, () -> session.edit(new long[] { 1 }, new byte[0]));
            assertThrows(IllegalArgumentException.class, () -> session.edit(new long[] { 1, 1 }, new byte[] { 6, 7 }));
            assertThrows(IndexOutOfBoundsException.class,
                    () -> session.edit(new long[] { 1, 99 }, new byte[] { 6, 7 }));
            assertThrows(IndexOutOfBoundsException.class, () -> session.edit(new long[] { -1 }, new byte[] { 6 }));
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] { 4, 1, 2, 5 }, bytes(session));
            assertTrue(session.dirty());
        }
    }

    @Test
    void spillFailureKeepsContentAndRedo(@TempDir Path temp) throws Exception {
        Path blocker = Files.write(temp.resolve("not-dir"), new byte[] { 1 });
        Path spill = blocker.resolve("history");
        int one = EditPayload.encodedSize(1);
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3 }), new MemoryClipboard(),
                one, Integer.MAX_VALUE, spill)) {
            session.overwrite(0, (byte) 4);
            UncheckedIOException older = assertThrows(UncheckedIOException.class,
                    () -> session.overwrite(1, (byte) 5));
            assertInstanceOf(IOException.class, older.getCause());
            assertArrayEquals(new byte[] { 4, 1, 2, 3 }, bytes(session));
            assertTrue(session.dirty());
            assertFalse(Files.exists(spill));
            assertEquals(0L, session.undo());
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertEquals(0L, session.redo());
            assertEquals(4, session.get(0));
            assertEquals(-1L, session.redo());

            session.undo();
            UncheckedIOException branch = assertThrows(UncheckedIOException.class,
                    () -> session.edit(new long[] { 1, 2 }, new byte[] { 8, 9 }));
            assertInstanceOf(IOException.class, branch.getCause());
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] { 4, 1, 2, 3 }, bytes(session));
        }
    }

    @Test
    void spilledHistoryHasNoCountLimit(@TempDir Path temp) throws Exception {
        byte[] initial = { 0, 1, 2, 3, 4, 5, 6, 7 };
        byte[] expected = initial.clone();
        Path spill = temp.resolve("history");
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard(),
                EditPayload.encodedSize(1), Integer.MAX_VALUE, spill)) {
            for (int i = 0; i < 40; i++) {
                expected[i % initial.length] = (byte) (10 + i);
                session.overwrite(i % initial.length, (byte) (10 + i));
            }
            try (var files = Files.list(spill)) {
                assertEquals(39, files.count());
            }
            for (int i = 0; i < 40; i++)
                assertNotEquals(-1L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            for (int i = 0; i < 40; i++)
                assertNotEquals(-1L, session.redo());
            assertEquals(-1L, session.redo());
            assertArrayEquals(expected, bytes(session));
            for (int n = 0; n < initial.length; n++)
                assertTrue(session.changed(n));
        }
        assertFalse(Files.exists(spill));
    }

    @Test
    void commandOverInlineLimitSpillsUntilClose(@TempDir Path temp) throws Exception {
        Path spill = temp.resolve("history");
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3 }), new MemoryClipboard(),
                Integer.MAX_VALUE, EditPayload.encodedSize(1) - 1, spill)) {
            session.edit(new long[] { 0, 1 }, new byte[] { 8, 9 });
            try (var files = Files.list(spill)) {
                assertEquals(1, files.count());
            }
            assertEquals(0L, session.undo());
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] { 8, 9, 2, 3 }, bytes(session));
        }
        assertFalse(Files.exists(spill));
    }

    @Test
    void rectangularTsvRoundTripSkipsBlanksAndKeepsZeros() throws Exception {
        byte[] initial = { 0x01, 0x00, (byte) 0xFF, 0x10, 0x20, 0x30 };
        MemoryClipboard clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(initial), clipboard)) {
            session.copyRegion(0, 0, 2, 4, 4);
            assertEquals("01\t00\tFF\t10\n20\t30\t\t", clipboard.text());
            clipboard.setText("4a\t\t0b\r\nff\t");
            PasteResult pasted = session.paste(0, 0, 4);
            assertNull(pasted.message());
            assertArrayEquals(new byte[] { 0x4a, 0x00, 0x0b, 0x10, (byte) 0xff, 0x30 }, bytes(session));
            assertFalse(session.changed(1));
            assertEquals(0L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertEquals(-1L, session.undo());
            assertFalse(session.dirty());

            clipboard.setText("ab\r\n");
            assertNull(session.paste(1, 0, 4).message());
            assertEquals((byte) 0xab, session.get(4));
            session.undo();
        }
    }

    @Test
    void pasteDistinguishesAbsentTextFromEmptyText() throws IOException {
        MemoryClipboard clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(new byte[] { 1 }), clipboard)) {
            assertEquals(PasteResult.Kind.NO_TEXT, session.paste(0, 0, 1).kind());
            clipboard.setText("");
            assertEquals(PasteResult.Kind.APPLIED, session.paste(0, 0, 1).kind());
            assertFalse(session.dirty());
        }
    }

    @Test
    void pasteReturnsNoTextWhenApplyingTheEditThrowsIllegalStateException() {
        MemoryClipboard clipboard = new MemoryClipboard();
        clipboard.setText("AB");
        SessionClipboard sessionClipboard = new SessionClipboard(clipboard, () -> 1, index -> (byte) 0,
                (indexes, values) -> {
                    throw new IllegalStateException("edit unavailable");
                });
        assertEquals(PasteResult.Kind.NO_TEXT, sessionClipboard.paste(0, 0, 1).kind());
    }

    @Test
    void invalidPasteReportsTheSourceCellAndKeepsRedo() throws Exception {
        MemoryClipboard clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3 }), clipboard)) {
            assertEquals("クリップボードに貼り付けられる文字列がありません。", session.paste(0, 0, 4).message());
            session.overwrite(0, (byte) 9);
            assertEquals(0L, session.undo());

            clipboard.setText("41\t42\tGG");
            PasteResult rejected = session.paste(0, 2, 4);
            assertEquals(PasteResult.Kind.INVALID_CELL, rejected.kind());
            assertEquals("1行3列の値が不正です: GG", rejected.message());
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] { 9, 1, 2, 3 }, bytes(session));
            session.undo();

            clipboard.setText("00");
            assertNull(session.paste(0, 0, 4).message());
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
            session.undo();

            clipboard.setText("4\t4A ");
            assertEquals("1行1列の値が不正です: 4", session.paste(0, 0, 4).message());
            clipboard.setText("41\t4A ");
            assertEquals("1行2列の値が不正です: 4A ", session.paste(0, 0, 4).message());
            clipboard.setText("41\t42\nGG");
            assertEquals("2行1列の値が不正です: GG", session.paste(0, 0, 2).message());
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
        }
    }

    @Test
    void overflowIsValidatedBeforeTrimAndUndoneOnce() throws Exception {
        MemoryClipboard clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3, 4, 5 }), clipboard)) {
            clipboard.setText("41\t42\tGG");
            PasteResult hidden = session.paste(0, 2, 4);
            assertEquals("1行3列の値が不正です: GG", hidden.message());
            assertArrayEquals(new byte[] { 0, 1, 2, 3, 4, 5 }, bytes(session));
            assertEquals(-1L, session.undo());

            clipboard.setText("41\t42\t43");
            PasteResult right = session.paste(0, 2, 4);
            assertEquals("レコードの右端を超えた部分を切り捨てました。", right.message());
            assertTrue(right.trimmedRight());
            assertFalse(right.trimmedEnd());
            assertArrayEquals(new byte[] { 0, 1, 0x41, 0x42, 4, 5 }, bytes(session));
            assertEquals(2L, session.undo());
            assertArrayEquals(new byte[] { 0, 1, 2, 3, 4, 5 }, bytes(session));
            assertEquals(-1L, session.undo());

            clipboard.setText("11\t22\t33\t44");
            PasteResult end = session.paste(1, 0, 4);
            assertEquals("ファイルの末尾を超えた部分を切り捨てました。", end.message());
            assertTrue(end.trimmedEnd());
            assertFalse(end.trimmedRight());
            assertArrayEquals(new byte[] { 0, 1, 2, 3, 0x11, 0x22 }, bytes(session));
            session.undo();

            clipboard.setText("7A\t");
            PasteResult trailingTab = session.paste(0, 3, 4);
            assertEquals("レコードの右端を超えた部分を切り捨てました。", trailingTab.message());
            assertEquals((byte) 0x7a, session.get(3));
            assertEquals(1, session.get(1));
            session.undo();

            assertEquals(-1L, session.undo());
        }
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3, 4, 5, 6, 7 }), clipboard)) {
            clipboard.setText("11\t22\n33\t44");
            PasteResult both = session.paste(1, 3, 4);
            assertEquals("レコードの右端とファイルの末尾を超えた部分を切り捨てました。", both.message());
            assertTrue(both.trimmedRight() && both.trimmedEnd());
            assertEquals((byte) 0x11, session.get(7));
            assertEquals(5, session.get(5));
            assertEquals(7L, session.undo());
            assertEquals(7, session.get(7));
            assertEquals(-1L, session.undo());
        }
    }

    @Test
    void invalidCellPastTheFileKeepsRedoAndCrBreaksApply() throws Exception {
        MemoryClipboard clipboard = new MemoryClipboard();
        byte[] six = { 0, 1, 2, 3, 4, 5 };
        try (var session = new EditSession(ByteSource.of(six), clipboard)) {
            session.overwrite(0, (byte) 9);
            assertEquals(0L, session.undo());

            // Last row has two cells. The third field is past the file, and the fourth is also invalid.
            clipboard.setText("11\t22\tGG\tZZ");
            PasteResult pastEnd = session.paste(1, 0, 4);
            assertEquals(PasteResult.Kind.INVALID_CELL, pastEnd.kind());
            assertEquals(1, pastEnd.row());
            assertEquals(3, pastEnd.column());
            assertEquals("GG", pastEnd.value());
            assertEquals("1行3列の値が不正です: GG", pastEnd.message());
            assertArrayEquals(six, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
            session.undo();

            // The second row of the paste does not exist in the file.
            clipboard.setText("41\nGG");
            assertEquals("2行1列の値が不正です: GG", session.paste(1, 0, 4).message());
            assertArrayEquals(six, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
            session.undo();

            clipboard.setText("\t");
            assertNull(session.paste(0, 0, 4).message());
            assertArrayEquals(six, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
            session.undo();
        }
        byte[] eight = { 0, 1, 2, 3, 4, 5, 6, 7 };
        try (var session = new EditSession(ByteSource.of(eight), clipboard)) {
            clipboard.setText("aA\rBb\r");
            PasteResult cr = session.paste(0, 0, 4);
            assertNull(cr.message());
            assertFalse(cr.trimmedRight());
            assertFalse(cr.trimmedEnd());
            assertEquals((byte) 0xaa, session.get(0));
            assertEquals(1, session.get(1));
            assertEquals((byte) 0xbb, session.get(4));
            assertEquals(5, session.get(5));
            assertEquals(0L, session.undo());
            assertEquals(0, session.get(0));
            assertEquals(4, session.get(4));

            clipboard.setText("Cc\n5d\n");
            assertNull(session.paste(0, 1, 4).message());
            assertEquals((byte) 0xcc, session.get(1));
            assertEquals((byte) 0x5d, session.get(5));
            assertEquals(2, session.get(2));
            assertEquals(1L, session.undo());
            assertEquals(1, session.get(1));
            assertEquals(5, session.get(5));

            clipboard.setText("dD\r\nEe\r\n");
            PasteResult crlf = session.paste(0, 2, 4);
            assertNull(crlf.message());
            assertFalse(crlf.trimmedRight());
            assertFalse(crlf.trimmedEnd());
            assertEquals((byte) 0xdd, session.get(2));
            assertEquals((byte) 0xee, session.get(6));
            assertEquals(3, session.get(3));
            assertEquals(7, session.get(7));
            assertEquals(2L, session.undo());
            assertEquals(2, session.get(2));
            assertEquals(6, session.get(6));
            assertEquals(-1L, session.undo());
        }
    }

    @Test
    void textCommitIsOneUndoAndRejectsTheWholeString() throws Exception {
        Charset ms932 = Charset.forName("MS932");
        byte[] initial = { 0, 1, 2, 3, 4, 5, 6, 7 };
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard())) {
            TextCommit written = session.commitText(0, 4, ms932, "あ");
            assertEquals(TextCommit.Status.APPLIED, written.status());
            assertEquals(2, written.byteLength());
            assertEquals((byte) 0x82, session.get(0));
            assertEquals((byte) 0xA0, session.get(1));
            assertEquals(2, session.get(2));
            assertTrue(session.changed(0));
            assertTrue(session.changed(1));
            assertFalse(session.changed(2));
            assertEquals(0L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());

            TextCommit pair = session.commitText(0, 8, ms932, "あい");
            assertEquals(TextCommit.Status.APPLIED, pair.status());
            assertEquals(4, pair.byteLength());
            assertEquals((byte) 0x82, session.get(0));
            assertEquals((byte) 0x82, session.get(2));
            assertEquals(0L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertEquals(-1L, session.undo());

            session.overwrite(0, (byte) 9);
            assertEquals(0L, session.undo());
            assertEquals(TextCommit.Status.REJECTED, session.commitText(3, 4, ms932, "あ").status());
            assertEquals(TextCommit.Status.REJECTED,
                    session.commitText(0, 8, ms932, "あ" + new String(Character.toChars(0x1F600))).status());
            assertEquals(TextCommit.Status.REJECTED, session.commitText(-1, 4, ms932, "A").status());
            assertEquals(TextCommit.Status.REJECTED, session.commitText(8, 4, ms932, "A").status());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(TextCommit.Status.UNCHANGED, session.commitText(1, 4, ms932, "").status());
            assertEquals(TextCommit.Status.UNCHANGED, session.commitText(1, 4, ms932, "\u0001").status());
            assertArrayEquals(initial, bytes(session));
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
            assertEquals(0L, session.undo());
            assertEquals(0, session.get(0));
        }
    }

    @Test
    void textCommitStopsAtEndOfFileAndAcceptsUtf8AsOneStep() throws Exception {
        Charset ms932 = Charset.forName("MS932");
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3, 4 }), new MemoryClipboard())) {
            assertEquals(TextCommit.Status.REJECTED, session.commitText(4, 8, ms932, "あ").status());
            assertArrayEquals(new byte[] { 0, 1, 2, 3, 4 }, bytes(session));
            assertEquals(TextCommit.Status.APPLIED, session.commitText(3, 8, ms932, "あ").status());
            assertEquals((byte) 0x82, session.get(3));
            assertEquals((byte) 0xA0, session.get(4));
            assertEquals(3L, session.undo());
            assertArrayEquals(new byte[] { 0, 1, 2, 3, 4 }, bytes(session));
        }
        String ext = new String(Character.toChars(0x20BB7));
        try (var session = new EditSession(ByteSource.of(new byte[8]), new MemoryClipboard())) {
            assertEquals(TextCommit.Status.REJECTED, session.commitText(5, 8, StandardCharsets.UTF_8, ext).status());
            assertFalse(session.dirty());
            TextCommit written = session.commitText(4, 8, StandardCharsets.UTF_8, ext);
            assertEquals(TextCommit.Status.APPLIED, written.status());
            assertEquals(4, written.byteLength());
            assertEquals((byte) 0xF0, session.get(4));
            assertEquals((byte) 0xA0, session.get(5));
            assertEquals((byte) 0xAE, session.get(6));
            assertEquals((byte) 0xB7, session.get(7));
            assertEquals(4L, session.undo());
            assertArrayEquals(new byte[8], bytes(session));
            assertEquals(-1L, session.undo());
        }
        ByteSource huge = new ByteSource() {
            public long size() { return Long.MAX_VALUE; }

            public byte get(long index) { return 0; }
        };
        try (var session = new EditSession(huge, new MemoryClipboard())) {
            assertEquals(TextCommit.Status.REJECTED,
                    session.commitText(Long.MAX_VALUE - 1, 4, ms932, "あ").status());
            assertFalse(session.dirty());
            assertEquals(TextCommit.Status.APPLIED,
                    session.commitText(Long.MAX_VALUE - 1, 8, ms932, "A").status());
            assertEquals((byte) 'A', session.get(Long.MAX_VALUE - 1));
            assertEquals(Long.MAX_VALUE - 1, session.undo());
            assertFalse(session.dirty());
        }
    }

    @Test
    void partialLastRowAddsSixBytesAndOneUndoRestoresTheFile(@TempDir Path temp) throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6 };
        Path path = Files.write(temp.resolve("partial.bin"), initial);
        try (var session = new EditSession(ByteSource.open(path), new MemoryClipboard())) {
            session.overwrite(0, (byte) 9);
            assertEquals(8L, session.insertRecord(1, 4));
            assertArrayEquals(new byte[] { 9, 2, 3, 4, 5, 6, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20 }, bytes(session));
            for (int i = 1; i < 6; i++)
                assertFalse(session.changed(i));
            for (int i = 6; i < 12; i++)
                assertTrue(session.changed(i));
            assertTrue(session.changed(0));
            assertEquals(5L, session.undo());
            assertArrayEquals(new byte[] { 9, 2, 3, 4, 5, 6 }, bytes(session));
            assertTrue(session.dirty());
            assertEquals(0L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
            assertEquals(0L, session.redo());
            assertEquals(8L, session.redo());
            assertEquals(12, session.size());
            assertEquals(-1L, session.redo());
        }
        assertArrayEquals(initial, Files.readAllBytes(path));
    }

    @Test
    void insertAtStartMiddleEndAndEmptyKeepsMovedBytesUnchanged() throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard())) {
            assertEquals(4L, session.insertRecord(0, 4));
            assertMovedTail(session, initial, 4, 4);
            session.undo();
            assertEquals(8L, session.insertRecord(1, 4));
            assertMovedTail(session, initial, 8, 4);
            session.undo();
            assertEquals(12L, session.insertRecord(2, 4));
            assertEquals(16, session.size());
            assertArrayEquals(initial, Arrays.copyOf(bytes(session), 12));
            for (int i = 12; i < 16; i++) {
                assertEquals(0x20, session.get(i));
                assertTrue(session.changed(i));
            }
            for (int i = 0; i < 12; i++)
                assertFalse(session.changed(i));
            session.undo();
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
        }
        try (var session = new EditSession(ByteSource.of(new byte[0]), new MemoryClipboard())) {
            assertEquals(0L, session.insertRecord(99, 4));
            assertEquals(4, session.size());
            for (int i = 0; i < 4; i++) {
                assertEquals(0x20, session.get(i));
                assertTrue(session.changed(i));
            }
            assertTrue(session.dirty());
            assertEquals(-1L, session.undo());
            assertEquals(0, session.size());
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
        }
    }

    @Test
    void consecutiveInsertsAndARetypedMoveUndoIndependently() throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8 };
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard())) {
            session.overwrite(6, (byte) 0x2a);
            assertEquals(4L, session.insertRecord(0, 4));
            assertEquals(8L, session.insertRecord(1, 4));
            assertArrayEquals(new byte[] {
                    1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 5, 6, 0x2a, 8
            }, bytes(session));
            assertTrue(session.changed(14));
            assertFalse(session.changed(12));
            assertFalse(session.changed(13));
            assertFalse(session.changed(15));
            session.overwrite(14, (byte) 7);
            assertFalse(session.changed(14));
            assertTrue(session.dirty());
            assertEquals(14L, session.undo());
            assertEquals((byte) 0x2a, session.get(14));
            assertEquals(8L, session.undo());
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20, 5, 6, 0x2a, 8 }, bytes(session));
            assertEquals(4L, session.undo());
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 5, 6, 0x2a, 8 }, bytes(session));
            assertEquals(6L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(6L, session.redo());
            assertEquals(4L, session.redo());
            assertEquals(8L, session.redo());
            assertEquals(14L, session.redo());
            assertFalse(session.changed(14));
            assertEquals(7, session.get(14));
        }
    }

    @Test
    void widthChangeBetweenInsertsRejoinsTheDividedSpan() throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8 };
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard())) {
            session.insertRecord(0, 4);
            assertEquals(6L, session.insertRecord(2, 2));
            assertArrayEquals(new byte[] {
                    1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 5, 6, 7, 8
            }, bytes(session));
            assertFalse(session.changed(10));
            assertEquals(5, session.get(10));
            assertEquals(6L, session.undo());
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20, 5, 6, 7, 8 }, bytes(session));
            assertEquals(4L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(4L, session.redo());
            assertEquals(6L, session.redo());
            assertEquals(5, session.get(10));
            assertFalse(session.changed(13));
        }
    }

    @Test
    void undoDeleteWithinCombinedInsertThenUndoEachInsertAcrossSave(@TempDir Path temp) throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6 };
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard())) {
            session.insertRecord(1, 4); // pads bytes 6–7 and adds bytes 8–11
            session.insertRecord(2, 4);
            session.deleteRecords(4, 4, 2); // cuts bytes 8–9 out of the first insertion

            assertEquals(8L, session.undo());
            assertEquals(16, session.size());
            assertTrue(session.changed(6));
            assertTrue(session.changed(8));
            assertTrue(session.changed(15));
            assertFalse(session.changed(5));

            assertEquals(11L, session.undo());
            assertEquals(12, session.size());
            assertEquals(5L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());

            assertEquals(8L, session.redo());
            assertEquals(12L, session.redo());
            byte[] saved = bytes(session);
            session.save(temp.resolve("inserts.bin"));
            assertFalse(session.dirty());

            assertEquals(11L, session.undo());
            assertEquals(12, session.size());
            assertFalse(session.changed(8));
            assertEquals(5L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertTrue(session.dirty());
            assertEquals(8L, session.redo());
            assertEquals(12L, session.redo());
            assertArrayEquals(saved, bytes(session));
            assertFalse(session.changed(6));
            assertFalse(session.changed(15));
            assertFalse(session.dirty());
        }
    }

    @Test
    void insertsAndOverwritesMatchAReferenceTape() throws Exception {
        byte[] source = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9 };
        int width = 4;
        var snaps = new ArrayList<Image>();
        snaps.add(Image.identity(source));
        int step = 0;
        Random rng = new Random(20261205);
        try (var session = new EditSession(ByteSource.of(source), new MemoryClipboard())) {
            for (int i = 0; i < 500; i++) {
                Image current = snaps.get(step);
                switch (rng.nextInt(5)) {
                case 0 -> {
                    session.undo();
                    if (step > 0) step--;
                }
                case 1 -> {
                    session.redo();
                    if (step + 1 < snaps.size()) step++;
                }
                case 2 -> {
                    int rows = (current.value.length + width - 1) / width;
                    int row = rng.nextInt(rows);
                    session.insertRecord(row, width);
                    snaps.subList(++step, snaps.size()).clear();
                    snaps.add(current.insert(row, width));
                }
                default -> {
                    int index = rng.nextInt(current.value.length);
                    byte value = (byte) rng.nextInt(8);
                    session.overwrite(index, value);
                    if (current.value[index] != value) {
                        snaps.subList(++step, snaps.size()).clear();
                        snaps.add(current.with(index, value));
                    }
                }
                }
                Image expected = snaps.get(step);
                assertEquals(expected.value.length, session.size());
                boolean dirty = false;
                for (int n = 0; n < expected.value.length; n++) {
                    assertEquals(expected.value[n], session.get(n));
                    boolean changed = expected.changed(n, source);
                    assertEquals(changed, session.changed(n));
                    dirty |= changed;
                }
                assertEquals(dirty, session.dirty());
            }
        }
    }

    @Test
    void rejectedInsertKeepsRedoAndNearMaxLengthIsNotSpliced() throws Exception {
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3 }), new MemoryClipboard())) {
            session.overwrite(0, (byte) 9);
            assertEquals(0L, session.undo());
            assertThrows(IndexOutOfBoundsException.class, () -> session.insertRecord(-1, 4));
            assertThrows(IndexOutOfBoundsException.class, () -> session.insertRecord(1, 4));
            assertThrows(IllegalArgumentException.class, () -> session.insertRecord(0, 0));
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
        }
        ByteSource huge = new ByteSource() {
            public long size() { return Long.MAX_VALUE - 2; }

            public byte get(long index) {
                if (index < 0 || index >= size()) throw new IndexOutOfBoundsException();
                return 1;
            }
        };
        try (var session = new EditSession(huge, new MemoryClipboard())) {
            session.overwrite(0, (byte) 2);
            assertEquals(0L, session.undo());
            assertThrows(ArithmeticException.class, () -> session.insertRecord(0, 4));
            assertEquals(1, session.get(0));
            assertFalse(session.dirty());
            assertEquals(Long.MAX_VALUE - 2, session.size());
            assertEquals(0L, session.redo());
            assertEquals(2, session.get(0));
        }
    }

    @Test
    void spilledInsertRestoresMovedBytes(@TempDir Path temp) throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8 };
        Path spill = temp.resolve("history");
        try (var session = new EditSession(ByteSource.of(initial), new MemoryClipboard(),
                0, Integer.MAX_VALUE, spill)) {
            session.overwrite(6, (byte) 0x2a);
            session.insertRecord(0, 4);
            try (var files = Files.list(spill)) {
                assertEquals(2, files.count());
            }
            assertEquals((byte) 0x2a, session.get(10));
            assertTrue(session.changed(10));
            assertFalse(session.changed(11));
            assertEquals(4L, session.undo());
            assertEquals((byte) 0x2a, session.get(6));
            assertEquals(6L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            assertEquals(6L, session.redo());
            assertEquals(4L, session.redo());
            assertEquals((byte) 0x2a, session.get(10));
            assertEquals(8, session.get(11));
        }
        assertFalse(Files.exists(spill));
    }

    @Test
    void insertSpillFailureKeepsContentAndRedo(@TempDir Path temp) throws Exception {
        Path blocker = Files.write(temp.resolve("not-dir"), new byte[] { 1 });
        Path spill = blocker.resolve("history");
        int one = EditPayload.encodedSize(1);
        try (var session = new EditSession(ByteSource.of(new byte[] { 0, 1, 2, 3 }), new MemoryClipboard(),
                one, Integer.MAX_VALUE, spill)) {
            session.overwrite(0, (byte) 4);
            assertEquals(0L, session.undo());
            UncheckedIOException failed = assertThrows(UncheckedIOException.class, () -> session.insertRecord(0, 4));
            assertInstanceOf(IOException.class, failed.getCause());
            assertArrayEquals(new byte[] { 0, 1, 2, 3 }, bytes(session));
            assertFalse(session.dirty());
            assertFalse(Files.exists(spill));
            assertEquals(0L, session.redo());
            assertEquals(4, session.get(0));
        }
    }

    @Test
    void textAndPasteAfterInsertAreSeparateUndoSteps() throws Exception {
        byte[] initial = { 0x41, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48 };
        MemoryClipboard clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(initial), clipboard)) {
            session.insertRecord(0, 4);
            TextCommit written = session.commitText(8, 4, StandardCharsets.US_ASCII, "Z");
            assertEquals(TextCommit.Status.APPLIED, written.status());
            assertEquals((byte) 'Z', session.get(8));
            assertTrue(session.changed(8));
            assertFalse(session.changed(9));
            assertEquals(8L, session.undo());
            assertEquals(0x45, session.get(8));
            assertFalse(session.changed(8));

            clipboard.setText("61\t62");
            assertNull(session.paste(1, 0, 4).message());
            assertEquals(0x61, session.get(4));
            assertEquals(0x62, session.get(5));
            assertEquals(0x20, session.get(6));
            assertTrue(session.changed(4));
            assertEquals(4L, session.undo());
            assertEquals(0x20, session.get(4));
            assertTrue(session.changed(4));
            assertFalse(session.changed(8));
            assertEquals(4L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
        }
    }

    private static void assertMovedTail(EditSession session, byte[] initial, int at, int width) {
        assertEquals(initial.length + width, session.size());
        for (int i = 0; i < at; i++) {
            assertEquals(initial[i], session.get(i));
            assertFalse(session.changed(i));
        }
        for (int i = 0; i < width; i++) {
            assertEquals(0x20, session.get(at + i));
            assertTrue(session.changed(at + i));
        }
        for (int i = at; i < initial.length; i++) {
            assertEquals(initial[i], session.get(i + width));
            assertFalse(session.changed(i + width));
        }
        assertTrue(session.dirty());
    }

    private static byte[] bytes(EditSession session) {
        byte[] out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++)
            out[i] = session.get(i);
        return out;
    }

    /** Reference tape. {@code origin} is the source index, or -1 when the byte was inserted. */
    private record Image(byte[] value, int[] origin) {
        static Image identity(byte[] source) {
            int[] origin = new int[source.length];
            for (int i = 0; i < origin.length; i++)
                origin[i] = i;
            return new Image(source.clone(), origin);
        }

        boolean changed(int index, byte[] source) {
            return origin[index] < 0 || value[index] != source[origin[index]];
        }

        Image with(int index, byte next) {
            byte[] copy = value.clone();
            copy[index] = next;
            return new Image(copy, origin.clone());
        }

        Image insert(int row, int width) {
            int start = row * width;
            int end = Math.min(start + width, value.length);
            int count = start + width - end + width;
            int at = end;
            byte[] next = new byte[value.length + count];
            int[] from = new int[next.length];
            System.arraycopy(value, 0, next, 0, at);
            System.arraycopy(origin, 0, from, 0, at);
            Arrays.fill(next, at, at + count, (byte) 0x20);
            Arrays.fill(from, at, at + count, -1);
            System.arraycopy(value, at, next, at + count, value.length - at);
            System.arraycopy(origin, at, from, at + count, origin.length - at);
            return new Image(next, from);
        }
    }
}
