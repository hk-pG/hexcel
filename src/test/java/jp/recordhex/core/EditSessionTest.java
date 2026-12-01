package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.io.IOException;
import java.io.UncheckedIOException;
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

    private static byte[] bytes(EditSession session) {
        byte[] out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++) out[i] = session.get(i);
        return out;
    }
}
