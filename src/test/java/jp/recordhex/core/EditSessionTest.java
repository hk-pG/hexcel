package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class EditSessionTest {
    @Test void confirmedOperationsMatchReferenceSnapshots() throws Exception {
        byte[] initial = {0, 1, 2, 3, 4, 5};
        List<byte[]> snapshots = new ArrayList<>();
        snapshots.add(initial);
        int step = 0;
        Random rng = new Random(202512);
        try (var session = new EditSession(ByteSource.of(initial), new Clipboard("test"))) {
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

    @Test void openAndEditAcrossBlockBoundaryLeaveOriginalIntact(@TempDir Path temp) throws Exception {
        byte[] bytes = new byte[65537];
        bytes[65535] = (byte) 0xff;
        Path path = Files.write(temp.resolve("sample.bin"), bytes);
        Clipboard clipboard = new Clipboard("test");
        try (var session = new EditSession(ByteSource.open(path), clipboard)) {
            session.overwrite(65536, (byte) 0x4a);
            session.copyByte(65536);
            assertEquals("4A", clipboard.getData(DataFlavor.stringFlavor));
            assertEquals((byte) 0xff, session.get(65535));
            assertEquals(65536L, session.undo());
            assertFalse(session.dirty());
            session.overwrite(65536, (byte) 0);
            assertEquals(65536L, session.redo());
        }
        assertArrayEquals(bytes, Files.readAllBytes(path));
    }

    @Test void multiSiteEditsMatchReferenceSnapshots() throws Exception {
        byte[] initial = {0, 1, 2, 3, 4, 5, 6, 7};
        List<byte[]> snapshots = new ArrayList<>();
        snapshots.add(initial);
        int step = 0;
        Random rng = new Random(202612);
        try (var session = new EditSession(ByteSource.of(initial), new Clipboard("test"))) {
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
                            do index = rng.nextInt(initial.length); while (!used.add(index));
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

    @Test void multiByteEditIsOneUndoStep() throws Exception {
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3}), new Clipboard("test"))) {
            session.edit(new long[] {0, 1, 2}, new byte[] {0, 5, 6});
            assertFalse(session.changed(0));
            assertTrue(session.changed(1));
            assertTrue(session.changed(2));
            assertEquals(1L, session.undo());
            assertArrayEquals(new byte[] {0, 1, 2, 3}, bytes(session));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());

            session.edit(new long[] {0, 2}, new byte[] {9, 8});
            session.undo();
            session.edit(new long[] {0, 2}, new byte[] {0, 2});
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] {9, 1, 8, 3}, bytes(session));
            session.undo();
            session.overwrite(1, (byte) 7);
            assertEquals(-1L, session.redo());
            assertArrayEquals(new byte[] {0, 7, 2, 3}, bytes(session));
            assertTrue(session.changed(1));
            assertFalse(session.changed(0));

            session.overwrite(1, (byte) 1);
            assertFalse(session.dirty());
            assertEquals(1L, session.undo());
            assertEquals(7, session.get(1));
            assertTrue(session.dirty());
        }
    }

    @Test void rejectedEditKeepsRedo() throws Exception {
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3}), new Clipboard("test"))) {
            session.edit(new long[] {0, 3}, new byte[] {4, 5});
            assertEquals(0L, session.undo());
            session.edit(new long[0], new byte[0]);
            assertThrows(IllegalArgumentException.class, () -> session.edit(new long[] {1}, new byte[0]));
            assertThrows(IllegalArgumentException.class, () -> session.edit(new long[] {1, 1}, new byte[] {6, 7}));
            assertThrows(IndexOutOfBoundsException.class, () -> session.edit(new long[] {1, 99}, new byte[] {6, 7}));
            assertThrows(IndexOutOfBoundsException.class, () -> session.edit(new long[] {-1}, new byte[] {6}));
            assertArrayEquals(new byte[] {0, 1, 2, 3}, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] {4, 1, 2, 5}, bytes(session));
            assertTrue(session.dirty());
        }
    }

    @Test void spillFailureKeepsContentAndRedo(@TempDir Path temp) throws Exception {
        Path blocker = Files.write(temp.resolve("not-dir"), new byte[] {1});
        Path spill = blocker.resolve("history");
        int one = EditCommand.encodedSize(1);
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3}), new Clipboard("test"),
                one, Integer.MAX_VALUE, spill)) {
            session.overwrite(0, (byte) 4);
            UncheckedIOException older = assertThrows(UncheckedIOException.class,
                    () -> session.overwrite(1, (byte) 5));
            assertInstanceOf(IOException.class, older.getCause());
            assertArrayEquals(new byte[] {4, 1, 2, 3}, bytes(session));
            assertTrue(session.dirty());
            assertFalse(Files.exists(spill));
            assertEquals(0L, session.undo());
            assertArrayEquals(new byte[] {0, 1, 2, 3}, bytes(session));
            assertEquals(0L, session.redo());
            assertEquals(4, session.get(0));
            assertEquals(-1L, session.redo());

            session.undo();
            UncheckedIOException branch = assertThrows(UncheckedIOException.class,
                    () -> session.edit(new long[] {1, 2}, new byte[] {8, 9}));
            assertInstanceOf(IOException.class, branch.getCause());
            assertArrayEquals(new byte[] {0, 1, 2, 3}, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] {4, 1, 2, 3}, bytes(session));
        }
    }

    @Test void spilledHistoryHasNoCountLimit(@TempDir Path temp) throws Exception {
        byte[] initial = {0, 1, 2, 3, 4, 5, 6, 7};
        byte[] expected = initial.clone();
        Path spill = temp.resolve("history");
        try (var session = new EditSession(ByteSource.of(initial), new Clipboard("test"),
                EditCommand.encodedSize(1), Integer.MAX_VALUE, spill)) {
            for (int i = 0; i < 40; i++) {
                expected[i % initial.length] = (byte) (10 + i);
                session.overwrite(i % initial.length, (byte) (10 + i));
            }
            try (var files = Files.list(spill)) {
                assertEquals(39, files.count());
            }
            for (int i = 0; i < 40; i++) assertNotEquals(-1L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertFalse(session.dirty());
            for (int i = 0; i < 40; i++) assertNotEquals(-1L, session.redo());
            assertEquals(-1L, session.redo());
            assertArrayEquals(expected, bytes(session));
            for (int n = 0; n < initial.length; n++) assertTrue(session.changed(n));
        }
        assertFalse(Files.exists(spill));
    }

    @Test void commandOverInlineLimitSpillsUntilClose(@TempDir Path temp) throws Exception {
        Path spill = temp.resolve("history");
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3}), new Clipboard("test"),
                Integer.MAX_VALUE, EditCommand.encodedSize(1) - 1, spill)) {
            session.edit(new long[] {0, 1}, new byte[] {8, 9});
            try (var files = Files.list(spill)) {
                assertEquals(1, files.count());
            }
            assertEquals(0L, session.undo());
            assertArrayEquals(new byte[] {0, 1, 2, 3}, bytes(session));
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] {8, 9, 2, 3}, bytes(session));
        }
        assertFalse(Files.exists(spill));
    }

    @Test void rectangularTsvRoundTripSkipsBlanksAndKeepsZeros() throws Exception {
        byte[] initial = {0x01, 0x00, (byte) 0xFF, 0x10, 0x20, 0x30};
        Clipboard clipboard = new Clipboard("test");
        try (var session = new EditSession(ByteSource.of(initial), clipboard)) {
            session.copyRegion(0, 0, 2, 4, 4);
            assertEquals("01\t00\tFF\t10\n20\t30\t\t", text(clipboard));
            clipboard.setContents(new StringSelection("4a\t\t0b\r\nff\t"), null);
            PasteResult pasted = session.paste(0, 0, 4);
            assertNull(pasted.message());
            assertArrayEquals(new byte[] {0x4a, 0x00, 0x0b, 0x10, (byte) 0xff, 0x30}, bytes(session));
            assertFalse(session.changed(1));
            assertEquals(0L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertEquals(-1L, session.undo());
            assertFalse(session.dirty());

            clipboard.setContents(new StringSelection("ab\r\n"), null);
            assertNull(session.paste(1, 0, 4).message());
            assertEquals((byte) 0xab, session.get(4));
            session.undo();
        }
    }

    @Test void invalidPasteReportsTheSourceCellAndKeepsRedo() throws Exception {
        Clipboard clipboard = new Clipboard("test");
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3}), clipboard)) {
            assertEquals("クリップボードに貼り付けられる文字列がありません。", session.paste(0, 0, 4).message());
            session.overwrite(0, (byte) 9);
            assertEquals(0L, session.undo());

            clipboard.setContents(new StringSelection("41\t42\tGG"), null);
            PasteResult rejected = session.paste(0, 2, 4);
            assertEquals(PasteResult.Kind.INVALID_CELL, rejected.kind());
            assertEquals("1行3列の値が不正です: GG", rejected.message());
            assertArrayEquals(new byte[] {0, 1, 2, 3}, bytes(session));
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertArrayEquals(new byte[] {9, 1, 2, 3}, bytes(session));
            session.undo();

            clipboard.setContents(new StringSelection("00"), null);
            assertNull(session.paste(0, 0, 4).message());
            assertFalse(session.dirty());
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
            session.undo();

            clipboard.setContents(new StringSelection("4\t4A "), null);
            assertEquals("1行1列の値が不正です: 4", session.paste(0, 0, 4).message());
            clipboard.setContents(new StringSelection("41\t4A "), null);
            assertEquals("1行2列の値が不正です: 4A ", session.paste(0, 0, 4).message());
            clipboard.setContents(new StringSelection("41\t42\nGG"), null);
            assertEquals("2行1列の値が不正です: GG", session.paste(0, 0, 2).message());
            assertArrayEquals(new byte[] {0, 1, 2, 3}, bytes(session));
            assertEquals(0L, session.redo());
            assertEquals(9, session.get(0));
        }
    }

    @Test void overflowIsValidatedBeforeTrimAndUndoneOnce() throws Exception {
        Clipboard clipboard = new Clipboard("test");
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3, 4, 5}), clipboard)) {
            clipboard.setContents(new StringSelection("41\t42\tGG"), null);
            PasteResult hidden = session.paste(0, 2, 4);
            assertEquals("1行3列の値が不正です: GG", hidden.message());
            assertArrayEquals(new byte[] {0, 1, 2, 3, 4, 5}, bytes(session));
            assertEquals(-1L, session.undo());

            clipboard.setContents(new StringSelection("41\t42\t43"), null);
            PasteResult right = session.paste(0, 2, 4);
            assertEquals("レコードの右端を超えた部分を切り捨てました。", right.message());
            assertTrue(right.trimmedRight());
            assertFalse(right.trimmedEnd());
            assertArrayEquals(new byte[] {0, 1, 0x41, 0x42, 4, 5}, bytes(session));
            assertEquals(2L, session.undo());
            assertArrayEquals(new byte[] {0, 1, 2, 3, 4, 5}, bytes(session));
            assertEquals(-1L, session.undo());

            clipboard.setContents(new StringSelection("11\t22\t33\t44"), null);
            PasteResult end = session.paste(1, 0, 4);
            assertEquals("ファイルの末尾を超えた部分を切り捨てました。", end.message());
            assertTrue(end.trimmedEnd());
            assertFalse(end.trimmedRight());
            assertArrayEquals(new byte[] {0, 1, 2, 3, 0x11, 0x22}, bytes(session));
            session.undo();

            clipboard.setContents(new StringSelection("7A\t"), null);
            PasteResult trailingTab = session.paste(0, 3, 4);
            assertEquals("レコードの右端を超えた部分を切り捨てました。", trailingTab.message());
            assertEquals((byte) 0x7a, session.get(3));
            assertEquals(1, session.get(1));
            session.undo();

            assertEquals(-1L, session.undo());
        }
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3, 4, 5, 6, 7}), clipboard)) {
            clipboard.setContents(new StringSelection("11\t22\n33\t44"), null);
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

    private static String text(Clipboard clipboard) throws Exception {
        return (String) clipboard.getData(DataFlavor.stringFlavor);
    }

    @Test void textCommitIsOneUndoAndRejectsTheWholeString() throws Exception {
        Charset ms932 = Charset.forName("MS932");
        byte[] initial = {0, 1, 2, 3, 4, 5, 6, 7};
        try (var session = new EditSession(ByteSource.of(initial), new Clipboard("test"))) {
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

    @Test void textCommitStopsAtEndOfFileAndAcceptsUtf8AsOneStep() throws Exception {
        Charset ms932 = Charset.forName("MS932");
        try (var session = new EditSession(ByteSource.of(new byte[] {0, 1, 2, 3, 4}), new Clipboard("test"))) {
            assertEquals(TextCommit.Status.REJECTED, session.commitText(4, 8, ms932, "あ").status());
            assertArrayEquals(new byte[] {0, 1, 2, 3, 4}, bytes(session));
            assertEquals(TextCommit.Status.APPLIED, session.commitText(3, 8, ms932, "あ").status());
            assertEquals((byte) 0x82, session.get(3));
            assertEquals((byte) 0xA0, session.get(4));
            assertEquals(3L, session.undo());
            assertArrayEquals(new byte[] {0, 1, 2, 3, 4}, bytes(session));
        }
        String ext = new String(Character.toChars(0x20BB7));
        try (var session = new EditSession(ByteSource.of(new byte[8]), new Clipboard("test"))) {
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
        try (var session = new EditSession(huge, new Clipboard("test"))) {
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

    private static byte[] bytes(EditSession session) {
        byte[] out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++) out[i] = session.get(i);
        return out;
    }
}
