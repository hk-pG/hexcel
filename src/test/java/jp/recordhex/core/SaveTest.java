package jp.recordhex.core;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class SaveTest {
    @Test void savesPreserveDestinationOrInheritSourceMode(@TempDir Path dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Path original = Files.write(dir.resolve("original"), new byte[]{1});
        Path copy = dir.resolve("copy");
        Path existing = Files.createFile(dir.resolve("existing"));
        var originalMode = java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--");
        var destinationMode = java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----");
        Files.setPosixFilePermissions(original, originalMode);
        Files.setPosixFilePermissions(existing, destinationMode);
        try (var session = open(original)) {
            session.overwrite(0, (byte) 2);
            session.save(original);
            session.save(copy);
            session.save(existing);
        }
        assertEquals(originalMode, Files.getPosixFilePermissions(original));
        assertEquals(originalMode, Files.getPosixFilePermissions(copy));
        assertEquals(destinationMode, Files.getPosixFilePermissions(existing));
    }

    @Test void saveUpdatesBaselineAndKeepsUndo(@TempDir Path temp) throws Exception {
        byte[] initial = {0, 1, 2, 3};
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            session.overwrite(1, (byte) 0x41);
            session.overwrite(1, (byte) 0x42);
            session.save(path);
            assertEquals(path.toAbsolutePath().normalize(), session.file());
            assertArrayEquals(new byte[] {0, 0x42, 2, 3}, Files.readAllBytes(path));
            assertFalse(session.dirty());
            assertFalse(session.changed(1));

            assertEquals(1L, session.undo());
            assertEquals(0x41, session.get(1));
            assertTrue(session.dirty());
            assertTrue(session.changed(1));
            assertEquals(1L, session.undo());
            assertEquals(1, session.get(1));
            assertTrue(session.dirty());
            session.overwrite(1, (byte) 0x42);
            assertFalse(session.dirty());
            assertFalse(session.changed(1));
            assertEquals(1L, session.undo());
            assertEquals(1L, session.redo());
            assertFalse(session.dirty());
            assertArrayEquals(new byte[] {0, 0x42, 2, 3}, Files.readAllBytes(path));
        }
        try (var again = open(path)) {
            assertArrayEquals(new byte[] {0, 0x42, 2, 3}, bytes(again));
            assertFalse(again.dirty());
            again.overwrite(1, (byte) 0x42);
            assertFalse(again.dirty());
        }
    }

    @Test void secondSaveMovesTheBaseline(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] {0, 1});
        try (var session = open(path)) {
            session.overwrite(0, (byte) 0x41);
            session.save(path);
            session.overwrite(0, (byte) 0x42);
            session.save(path);
            assertEquals(0x42, session.get(0));
            assertFalse(session.dirty());
            session.undo();
            assertEquals(0x41, session.get(0));
            assertTrue(session.changed(0));
            session.undo();
            assertEquals(0, session.get(0));
            assertTrue(session.dirty());
            session.redo();
            session.redo();
            assertEquals(0x42, session.get(0));
            assertFalse(session.dirty());
        }
    }

    @Test void failedWriteAndReplaceLeaveTheFileAndHistory(@TempDir Path temp) throws Exception {
        byte[] initial = {9, 8, 7, 6, 5};
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            session.overwrite(0, (byte) 1);
            session.undo();
            session.overwrite(2, (byte) 3);
            byte[] edited = bytes(session);

            IOException write = assertThrows(IOException.class, () -> session.save(path, new SaveIo() {
                @Override void write(Path file, LogicalBytes bytes) throws IOException {
                    assertEquals(path.getParent().toAbsolutePath().normalize(), file.getParent());
                    Files.write(file, new byte[] {1, 2, 3});
                    throw new IOException("書き込み途中");
                }
            }));
            assertEquals("書き込み途中", write.getMessage());
            assertHeld(path, initial, session, edited);
            assertEquals(2L, session.undo());
            assertArrayEquals(initial, bytes(session));
            assertEquals(2L, session.redo());
            assertArrayEquals(edited, bytes(session));

            IOException replace = assertThrows(IOException.class, () -> session.save(path, new SaveIo() {
                @Override void replace(Path file, Path target) throws IOException {
                    assertArrayEquals(edited, Files.readAllBytes(file));
                    assertEquals(target.getParent(), file.getParent());
                    throw new IOException("置換に失敗");
                }
            }));
            assertEquals("置換に失敗", replace.getMessage());
            assertHeld(path, initial, session, edited);

            AtomicReplaceException unsupported = assertThrows(AtomicReplaceException.class,
                    () -> session.save(path, new SaveIo() {
                        @Override void replace(Path file, Path target) throws IOException {
                            throw new AtomicReplaceException(
                                    new AtomicMoveNotSupportedException(file.toString(), target.toString(), "test"));
                        }
                    }));
            assertNotNull(unsupported.getCause());
            assertHeld(path, initial, session, edited);

            session.save(path);
            assertArrayEquals(edited, Files.readAllBytes(path));
            assertFalse(session.dirty());
            assertFalse(session.changed(2));
            assertNoTemps(temp);
            try (var again = open(path)) {
                assertArrayEquals(edited, bytes(again));
            }
        }
    }

    @Test void saveAfterInsertThenUndoRedoAndReopen(@TempDir Path temp) throws Exception {
        byte[] initial = {1, 2, 3, 4, 5, 6};
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            assertEquals(4L, session.insertRecord(0, 4));
            assertEquals(4L, session.insertRecord(0, 4));
            session.undo();
            byte[] once = bytes(session);
            session.save(path);
            assertArrayEquals(once, Files.readAllBytes(path));
            assertFalse(session.dirty());
            for (int i = 0; i < once.length; i++) assertFalse(session.changed(i));

            assertEquals(4L, session.redo());
            assertTrue(session.dirty());
            assertEquals(0x20, session.get(4));
            assertTrue(session.changed(4));
            assertEquals(0x20, session.get(8));
            assertFalse(session.changed(8));
            assertEquals(5, session.get(12));
            assertFalse(session.changed(12));
            assertEquals(4L, session.undo());
            assertFalse(session.dirty());

            session.undo();
            assertArrayEquals(initial, bytes(session));
            assertTrue(session.dirty());
            for (int i = 0; i < initial.length; i++) assertFalse(session.changed(i), Integer.toString(i));
            assertEquals(4L, session.redo());
            assertArrayEquals(once, bytes(session));
            assertFalse(session.dirty());
        }
        try (var again = open(path)) {
            assertArrayEquals(new byte[] {1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20, 5, 6}, bytes(again));
            assertFalse(again.dirty());
        }
    }

    @Test void savedInsertRestoresUndoneEditsBeforeTheyAreRedone(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] {1, 2, 3, 4});
        try (var session = open(path)) {
            session.insertRecord(0, 4);
            session.overwrite(4, (byte) 0x41);
            session.save(path);
            assertArrayEquals(new byte[] {1, 2, 3, 4, 0x41, 0x20, 0x20, 0x20}, Files.readAllBytes(path));

            session.undo();
            assertEquals(0x20, session.get(4));
            assertTrue(session.changed(4));
            assertFalse(session.changed(5));
            session.undo();
            assertArrayEquals(new byte[] {1, 2, 3, 4}, bytes(session));
            assertTrue(session.dirty());
            session.redo();
            assertArrayEquals(new byte[] {1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20}, bytes(session));
            assertTrue(session.changed(4));
            assertFalse(session.changed(7));
            session.redo();
            assertEquals(0x41, session.get(4));
            assertFalse(session.dirty());

            session.overwrite(4, (byte) 0x42);
            assertTrue(session.dirty());
            session.overwrite(4, (byte) 0x41);
            assertFalse(session.dirty());
            assertFalse(session.changed(4));
        }
    }

    @Test void insertAfterSaveDoesNotColorMovedBytes(@TempDir Path temp) throws Exception {
        byte[] initial = {1, 2, 3, 4, 5, 6, 7, 8};
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            session.overwrite(1, (byte) 9);
            session.save(path);
            session.insertRecord(0, 4);
            for (int i = 0; i < 4; i++) {
                assertEquals(initial[i] == 2 ? 9 : initial[i], session.get(i));
                assertFalse(session.changed(i));
            }
            for (int i = 4; i < 8; i++) {
                assertEquals(0x20, session.get(i));
                assertTrue(session.changed(i));
            }
            assertEquals(5, session.get(8));
            assertFalse(session.changed(8));
            assertTrue(session.dirty());
            session.undo();
            assertFalse(session.dirty());
            assertEquals(9, session.get(1));
        }
    }

    @Test void shortRowSaveAgreesWithReopen(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] {1, 2});
        try (var session = open(path)) {
            session.insertRecord(0, 4);
            assertEquals(8, session.size());
            session.save(path);
            assertArrayEquals(new byte[] {1, 2, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20}, Files.readAllBytes(path));
        }
        try (var again = open(path)) {
            assertEquals(8, again.size());
            assertFalse(again.dirty());
        }
    }

    @Test void undoneInsertKeepsItsPlaceAfterALaterSave(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] {1, 2, 3, 4});
        try (var session = open(path)) {
            session.insertRecord(0, 2);
            session.insertRecord(0, 2);
            session.undo();
            session.save(path);
            assertArrayEquals(new byte[] {1, 2, 0x20, 0x20, 3, 4}, bytes(session));
            session.redo();
            assertArrayEquals(new byte[] {1, 2, 0x20, 0x20, 0x20, 0x20, 3, 4}, bytes(session));
            assertTrue(session.changed(2));
            assertFalse(session.changed(0));
            assertFalse(session.changed(6));
            session.undo();
            assertFalse(session.dirty());
        }
    }

    @Test void saveAsLeavesTheOriginalAndRetryReplacesAnotherFile(@TempDir Path temp) throws Exception {
        byte[] original = {1, 2, 3};
        byte[] other = {9, 9};
        Path source = Files.write(temp.resolve("a.bin"), original);
        Path otherFile = Files.write(temp.resolve("b.bin"), other);
        try (var session = open(source)) {
            session.overwrite(0, (byte) 7);
            assertThrows(IOException.class, () -> session.save(otherFile, new SaveIo() {
                @Override void replace(Path file, Path target) throws IOException {
                    throw new IOException("置換に失敗");
                }
            }));
            assertArrayEquals(original, Files.readAllBytes(source));
            assertArrayEquals(other, Files.readAllBytes(otherFile));
            assertEquals(source.toAbsolutePath().normalize(), session.file());
            assertEquals(7, session.get(0));

            Path created = temp.resolve("c.bin");
            session.save(created);
            assertArrayEquals(original, Files.readAllBytes(source));
            assertArrayEquals(new byte[] {7, 2, 3}, Files.readAllBytes(created));
            assertEquals(created.toAbsolutePath().normalize(), session.file());
            assertFalse(session.dirty());

            session.overwrite(1, (byte) 8);
            session.save(otherFile);
            assertArrayEquals(original, Files.readAllBytes(source));
            assertArrayEquals(new byte[] {7, 8, 3}, Files.readAllBytes(otherFile));
            assertFalse(session.dirty());
            session.undo();
            assertEquals(2, session.get(1));
            assertTrue(session.dirty());
            assertArrayEquals(new byte[] {7, 8, 3}, Files.readAllBytes(otherFile));
        }
    }

    @Test void emptyInsertAndBlockSizedEditRoundTrip(@TempDir Path temp) throws Exception {
        Path empty = temp.resolve("empty.bin");
        Files.write(empty, new byte[0]);
        try (var session = open(empty)) {
            session.insertRecord(0, 4);
            session.save(empty);
            assertArrayEquals(new byte[] {0x20, 0x20, 0x20, 0x20}, Files.readAllBytes(empty));
            session.undo();
            assertEquals(0, session.size());
            assertTrue(session.dirty());
            session.redo();
            assertFalse(session.dirty());
        }

        byte[] big = new byte[65537];
        big[65535] = 4;
        big[65536] = 5;
        Path wide = Files.write(temp.resolve("wide.bin"), big);
        try (var session = open(wide)) {
            session.overwrite(65536, (byte) 6);
            session.save(wide);
            big[65536] = 6;
            assertArrayEquals(big, Files.readAllBytes(wide));
            assertFalse(session.dirty());
            session.undo();
            assertEquals(5, session.get(65536));
            assertTrue(session.changed(65536));
            assertEquals(4, session.get(65535));
        }
    }

    @Test void spilledHistorySurvivesSave(@TempDir Path temp) throws Exception {
        Path spill = temp.resolve("history");
        Path path = Files.write(temp.resolve("a.bin"), new byte[] {1, 2, 3, 4, 5, 6, 7, 8});
        try (var session = new EditSession(ByteSource.open(path), new java.awt.datatransfer.Clipboard("test"),
                0, Integer.MAX_VALUE, spill)) {
            session.bind(path);
            session.overwrite(6, (byte) 0x2a);
            session.insertRecord(0, 4);
            session.save(path);
            assertFalse(session.dirty());
            assertEquals(0x2a, session.get(10));
            assertFalse(session.changed(10));
            session.undo();
            assertEquals(0x2a, session.get(6));
            assertTrue(session.dirty());
            assertFalse(session.changed(6));
            session.undo();
            assertEquals(1, session.get(0));
            session.redo();
            session.redo();
            assertEquals(0x2a, session.get(10));
            assertFalse(session.dirty());
        }
    }

    @Test void saveThroughASymbolicLinkReplacesTheTarget(@TempDir Path temp) throws Exception {
        Path real = Files.write(temp.resolve("real.bin"), new byte[] {1, 2, 3, 4});
        Path linkDir = Files.createDirectory(temp.resolve("links"));
        Path link = linkDir.resolve("link.bin");
        Files.createSymbolicLink(link, real);
        try (var session = open(link)) {
            session.overwrite(0, (byte) 9);
            session.save(link);
            assertTrue(Files.isSymbolicLink(link));
            assertArrayEquals(new byte[] {9, 2, 3, 4}, Files.readAllBytes(real));
            assertArrayEquals(new byte[] {9, 2, 3, 4}, bytes(session));
            assertFalse(session.dirty());
            assertFalse(session.changed(0));
            assertEquals(link.toAbsolutePath().normalize(), session.file());
        }
        assertNoTemps(temp);
        assertNoTemps(linkDir);
    }

    @Test void reopenFailureAfterReplaceStillInstallsTheBaseline(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] {1, 2, 3, 4});
        try (var session = open(path)) {
            session.overwrite(0, (byte) 9);
            session.save(path, new SaveIo() {
                private int opens;

                @Override ByteSource open(Path file) throws IOException {
                    if (opens++ == 0) throw new IOException("開き直し");
                    return super.open(file);
                }
            });
            assertArrayEquals(new byte[] {9, 2, 3, 4}, Files.readAllBytes(path));
            assertEquals(9, session.get(0));
            assertFalse(session.dirty());
        }
    }

    @Test void closingThePreviousSourceDoesNotUndoAFinishedReplace(@TempDir Path temp) throws Exception {
        byte[] original = {1, 2, 3, 4};
        Path source = Files.write(temp.resolve("a.bin"), original);
        Path other = temp.resolve("b.bin");
        ByteSource raw = ByteSource.open(source);
        ByteSource closing = new ByteSource() {
            public long size() { return raw.size(); }
            public byte get(long index) { return raw.get(index); }
            public void close() throws IOException { throw new IOException("close"); }
        };
        try (var session = new EditSession(closing, new java.awt.datatransfer.Clipboard("test"))) {
            session.bind(source);
            session.overwrite(0, (byte) 9);
            session.save(other);
            assertArrayEquals(original, Files.readAllBytes(source));
            assertArrayEquals(new byte[] {9, 2, 3, 4}, Files.readAllBytes(other));
            assertEquals(9, session.get(0));
            assertFalse(session.dirty());
            assertEquals(other.toAbsolutePath().normalize(), session.file());
        } finally {
            raw.close();
        }
    }

    @Test void repeatingASavedInsertClearsTheUnsavedMark(@TempDir Path temp) throws Exception {
        byte[] initial = {1, 2, 3, 4, 5, 6, 7, 8};
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            session.insertRecord(0, 4);
            byte[] saved = bytes(session);
            session.save(path);
            session.undo();
            assertArrayEquals(initial, bytes(session));
            assertTrue(session.dirty());
            session.insertRecord(0, 4);
            assertArrayEquals(saved, bytes(session));
            assertFalse(session.dirty());
            for (int i = 0; i < saved.length; i++) assertFalse(session.changed(i), Integer.toString(i));
            session.undo();
            assertArrayEquals(initial, bytes(session));
            assertTrue(session.dirty());
            session.redo();
            assertArrayEquals(saved, bytes(session));
            assertFalse(session.dirty());

            session.undo();
            session.insertRecord(1, 4);
            assertTrue(session.dirty());
            assertEquals(0x20, session.get(8));
            assertTrue(session.changed(8));
            assertFalse(session.changed(0));
        }
    }

    @Test void firstUndoAfterSaveRestoresTheEditWhenAnInsertWasUndone(@TempDir Path temp) throws Exception {
        byte[] initial = new byte[64];
        initial[3] = 0x30;
        Path path = Files.write(temp.resolve("sample.bin"), initial);
        Path copy = temp.resolve("copy.bin");
        try (var session = open(path)) {
            session.overwrite(3, (byte) 0x41);
            assertEquals(64L, session.insertRecord(0, 64));
            assertEquals(63L, session.undo());
            assertEquals(64L, session.redo());
            assertEquals(63L, session.undo());
            assertEquals(64, session.size());
            assertEquals(0x41, session.get(3));

            session.save(path);
            session.save(copy);
            assertFalse(session.dirty());
            assertFalse(session.changed(3));
            byte[] saved = bytes(session);
            assertArrayEquals(saved, Files.readAllBytes(path));
            assertArrayEquals(saved, Files.readAllBytes(copy));

            assertEquals(3L, session.undo());
            assertEquals(0x30, session.get(3));
            assertTrue(session.dirty());
            assertTrue(session.changed(3));
            assertEquals(64, session.size());
            assertArrayEquals(saved, Files.readAllBytes(copy));

            assertEquals(-1L, session.undo());
            assertEquals(0x30, session.get(3));
            assertTrue(session.dirty());

            assertEquals(3L, session.redo());
            assertEquals(0x41, session.get(3));
            assertFalse(session.dirty());
            assertFalse(session.changed(3));
            assertEquals(64L, session.redo());
            assertEquals(128, session.size());
            assertEquals(0x20, session.get(64));
            assertTrue(session.dirty());
            assertTrue(session.changed(64));
            assertFalse(session.changed(3));
        }
    }

    @Test void repeatingAnEditedInsertDoesNotMatchTheSavedBytes(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] {1, 2, 3, 4});
        try (var session = open(path)) {
            session.insertRecord(0, 4);
            session.overwrite(4, (byte) 0x41);
            session.save(path);
            session.undo();
            session.undo();
            session.insertRecord(0, 4);
            assertEquals(0x20, session.get(4));
            assertTrue(session.changed(4));
            assertTrue(session.dirty());
            assertFalse(session.changed(0));
        }
    }

    private static EditSession open(Path path) throws IOException {
        var session = new EditSession(ByteSource.open(path), new java.awt.datatransfer.Clipboard("test"));
        session.bind(path);
        return session;
    }

    private static void assertHeld(Path path, byte[] original, EditSession session, byte[] edited) throws IOException {
        assertArrayEquals(original, Files.readAllBytes(path));
        assertArrayEquals(edited, bytes(session));
        assertTrue(session.dirty());
        assertTrue(session.changed(2));
        assertEquals(path.toAbsolutePath().normalize(), session.file());
        assertNoTemps(path.getParent());
    }

    private static void assertNoTemps(Path dir) throws IOException {
        try (Stream<Path> list = Files.list(dir)) {
            assertTrue(list.noneMatch(path -> path.getFileName().toString().contains(".tmp")));
        }
    }

    private static byte[] bytes(EditSession session) {
        byte[] out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++) out[i] = session.get(i);
        return out;
    }
}
