package jp.hexcel.core.edit;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.Stream;
import jp.hexcel.core.AtomicReplaceException;
import jp.hexcel.core.WrapLayout;
import jp.hexcel.testing.TestFileLinks;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class SaveTest {
    @Test
    void savedFileInheritsOriginalMode(@TempDir Path dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Path original = Files.write(dir.resolve("original"), new byte[] { 1 });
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
        assertEquals(originalMode, Files.getPosixFilePermissions(existing));

        Path loose = Files.createFile(dir.resolve("loose"));
        Files.setPosixFilePermissions(loose, destinationMode);
        try (var session = new EditSession(ByteSource.of(new byte[] { 1 }),
                new MemoryClipboard())) {
            session.overwrite(0, (byte) 2);
            session.save(loose);
        }
        assertEquals(destinationMode, Files.getPosixFilePermissions(loose));
    }

    @Test
    void saveUpdatesBaselineAndKeepsUndo(@TempDir Path temp) throws Exception {
        byte[] initial = { 0, 1, 2, 3 };
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            session.overwrite(1, (byte) 0x41);
            session.overwrite(1, (byte) 0x42);
            session.save(path);
            assertEquals(path.toAbsolutePath().normalize(), session.file());
            assertArrayEquals(new byte[] { 0, 0x42, 2, 3 }, Files.readAllBytes(path));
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
            assertArrayEquals(new byte[] { 0, 0x42, 2, 3 }, Files.readAllBytes(path));
        }
        try (var again = open(path)) {
            assertArrayEquals(new byte[] { 0, 0x42, 2, 3 }, bytes(again));
            assertFalse(again.dirty());
            again.overwrite(1, (byte) 0x42);
            assertFalse(again.dirty());
        }
    }

    @Test
    void secondSaveMovesTheBaseline(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] { 0, 1 });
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

    @Test
    void failedWriteAndReplaceLeaveTheFileAndHistory(@TempDir Path temp) throws Exception {
        byte[] initial = { 9, 8, 7, 6, 5 };
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            session.overwrite(0, (byte) 1);
            session.undo();
            session.overwrite(2, (byte) 3);
            byte[] edited = bytes(session);

            IOException write = assertThrows(IOException.class, () -> session.save(path, new SaveIo() {
                @Override
                void write(Path file, LogicalBytes bytes) throws IOException {
                    assertEquals(path.getParent().toAbsolutePath().normalize(), file.getParent());
                    Files.write(file, new byte[] { 1, 2, 3 });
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
                @Override
                void replace(Path file, Path target) throws IOException {
                    assertArrayEquals(edited, Files.readAllBytes(file));
                    assertEquals(target.getParent(), file.getParent());
                    throw new IOException("置換に失敗");
                }
            }));
            assertEquals("置換に失敗", replace.getMessage());
            assertHeld(path, initial, session, edited);

            AtomicReplaceException unsupported = assertThrows(AtomicReplaceException.class,
                    () -> session.save(path, new SaveIo() {
                        @Override
                        void replace(Path file, Path target) throws IOException {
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

    @Test
    void saveAfterInsertThenUndoRedoAndReopen(@TempDir Path temp) throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6 };
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            assertEquals(4L, session.insertRecord(0, 4));
            assertEquals(4L, session.insertRecord(0, 4));
            session.undo();
            byte[] once = bytes(session);
            session.save(path);
            assertArrayEquals(once, Files.readAllBytes(path));
            assertFalse(session.dirty());
            for (int i = 0; i < once.length; i++)
                assertFalse(session.changed(i));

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
            for (int i = 0; i < initial.length; i++)
                assertFalse(session.changed(i), Integer.toString(i));
            assertEquals(4L, session.redo());
            assertArrayEquals(once, bytes(session));
            assertFalse(session.dirty());
        }
        try (var again = open(path)) {
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20, 5, 6 }, bytes(again));
            assertFalse(again.dirty());
        }
    }

    @Test
    void savedInsertRestoresUndoneEditsBeforeTheyAreRedone(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] { 1, 2, 3, 4 });
        try (var session = open(path)) {
            session.insertRecord(0, 4);
            session.overwrite(4, (byte) 0x41);
            session.save(path);
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 0x41, 0x20, 0x20, 0x20 }, Files.readAllBytes(path));

            session.undo();
            assertEquals(0x20, session.get(4));
            assertTrue(session.changed(4));
            assertFalse(session.changed(5));
            session.undo();
            assertArrayEquals(new byte[] { 1, 2, 3, 4 }, bytes(session));
            assertTrue(session.dirty());
            session.redo();
            assertArrayEquals(new byte[] { 1, 2, 3, 4, 0x20, 0x20, 0x20, 0x20 }, bytes(session));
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

    @Test
    void insertAfterSaveDoesNotColorMovedBytes(@TempDir Path temp) throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8 };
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

    @Test
    void shortRowSaveAgreesWithReopen(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] { 1, 2 });
        try (var session = open(path)) {
            session.insertRecord(0, 4);
            assertEquals(8, session.size());
            session.save(path);
            assertArrayEquals(new byte[] { 1, 2, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20 }, Files.readAllBytes(path));
        }
        try (var again = open(path)) {
            assertEquals(8, again.size());
            assertFalse(again.dirty());
        }
    }

    @Test
    void undoneInsertKeepsItsPlaceAfterALaterSave(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] { 1, 2, 3, 4 });
        try (var session = open(path)) {
            session.insertRecord(0, 2);
            session.insertRecord(0, 2);
            session.undo();
            session.save(path);
            assertArrayEquals(new byte[] { 1, 2, 0x20, 0x20, 3, 4 }, bytes(session));
            session.redo();
            assertArrayEquals(new byte[] { 1, 2, 0x20, 0x20, 0x20, 0x20, 3, 4 }, bytes(session));
            assertTrue(session.changed(2));
            assertFalse(session.changed(0));
            assertFalse(session.changed(6));
            session.undo();
            assertFalse(session.dirty());
        }
    }

    @Test
    void saveAsLeavesTheOriginalAndRetryReplacesAnotherFile(@TempDir Path temp) throws Exception {
        byte[] original = { 1, 2, 3 };
        byte[] other = { 9, 9 };
        Path source = Files.write(temp.resolve("a.bin"), original);
        Path otherFile = Files.write(temp.resolve("b.bin"), other);
        try (var session = open(source)) {
            session.overwrite(0, (byte) 7);
            assertThrows(IOException.class, () -> session.save(otherFile, new SaveIo() {
                @Override
                void replace(Path file, Path target) throws IOException {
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
            assertArrayEquals(new byte[] { 7, 2, 3 }, Files.readAllBytes(created));
            assertEquals(created.toAbsolutePath().normalize(), session.file());
            assertFalse(session.dirty());

            session.overwrite(1, (byte) 8);
            session.save(otherFile);
            assertArrayEquals(original, Files.readAllBytes(source));
            assertArrayEquals(new byte[] { 7, 8, 3 }, Files.readAllBytes(otherFile));
            assertFalse(session.dirty());
            session.undo();
            assertEquals(2, session.get(1));
            assertTrue(session.dirty());
            assertArrayEquals(new byte[] { 7, 8, 3 }, Files.readAllBytes(otherFile));
        }
    }

    @Test
    void emptyInsertAndBlockSizedEditRoundTrip(@TempDir Path temp) throws Exception {
        Path empty = temp.resolve("empty.bin");
        Files.write(empty, new byte[0]);
        try (var session = open(empty)) {
            session.insertRecord(0, 4);
            session.save(empty);
            assertArrayEquals(new byte[] { 0x20, 0x20, 0x20, 0x20 }, Files.readAllBytes(empty));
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

    @Test
    void spilledHistorySurvivesSave(@TempDir Path temp) throws Exception {
        Path spill = temp.resolve("history");
        Path path = Files.write(temp.resolve("a.bin"), new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 });
        try (var session = new EditSession(ByteSource.open(path), new MemoryClipboard(),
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

    @Test
    void saveThroughASymbolicLinkReplacesTheTarget(@TempDir Path temp) throws Exception {
        Path real = Files.write(temp.resolve("real.bin"), new byte[] { 1, 2, 3, 4 });
        Path linkDir = Files.createDirectory(temp.resolve("links"));
        Path link = linkDir.resolve("link.bin");
        TestFileLinks.createOrSkip(link, real);
        try (var session = open(link)) {
            session.overwrite(0, (byte) 9);
            session.save(link);
            assertTrue(Files.isSymbolicLink(link));
            assertArrayEquals(new byte[] { 9, 2, 3, 4 }, Files.readAllBytes(real));
            assertArrayEquals(new byte[] { 9, 2, 3, 4 }, bytes(session));
            assertFalse(session.dirty());
            assertFalse(session.changed(0));
            assertEquals(link.toAbsolutePath().normalize(), session.file());
        }
        assertNoTemps(temp);
        assertNoTemps(linkDir);
    }

    @Test
    void reopenFailureAfterReplaceStillInstallsTheBaseline(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] { 1, 2, 3, 4 });
        try (var session = open(path)) {
            session.overwrite(0, (byte) 9);
            session.save(path, new SaveIo() {
                private int opens;

                @Override
                ByteSource open(Path file) throws IOException {
                    if (opens++ == 0) throw new IOException("開き直し");
                    return super.open(file);
                }
            });
            assertArrayEquals(new byte[] { 9, 2, 3, 4 }, Files.readAllBytes(path));
            assertEquals(9, session.get(0));
            assertFalse(session.dirty());
        }
    }

    @Test
    void closingThePreviousSourceDoesNotUndoAFinishedReplace(@TempDir Path temp) throws Exception {
        byte[] original = { 1, 2, 3, 4 };
        Path source = Files.write(temp.resolve("a.bin"), original);
        Path other = temp.resolve("b.bin");
        ByteSource raw = ByteSource.open(source);
        ByteSource closing = new ByteSource() {
            public long size() { return raw.size(); }

            public byte get(long index) { return raw.get(index); }

            public void close() throws IOException { throw new IOException("close"); }
        };
        try (var session = new EditSession(closing, new MemoryClipboard())) {
            session.bind(source);
            session.overwrite(0, (byte) 9);
            session.save(other);
            assertArrayEquals(original, Files.readAllBytes(source));
            assertArrayEquals(new byte[] { 9, 2, 3, 4 }, Files.readAllBytes(other));
            assertEquals(9, session.get(0));
            assertFalse(session.dirty());
            assertEquals(other.toAbsolutePath().normalize(), session.file());
        } finally {
            raw.close();
        }
    }

    @Test
    void repeatingASavedInsertClearsTheUnsavedMark(@TempDir Path temp) throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8 };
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
            for (int i = 0; i < saved.length; i++)
                assertFalse(session.changed(i), Integer.toString(i));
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

    @Test
    void firstUndoAfterSaveRestoresTheEditWhenAnInsertWasUndone(@TempDir Path temp) throws Exception {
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

    @Test
    void repeatingAnEditedInsertDoesNotMatchTheSavedBytes(@TempDir Path temp) throws Exception {
        Path path = Files.write(temp.resolve("a.bin"), new byte[] { 1, 2, 3, 4 });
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

    @Test
    void failedSaveKeepsOriginalFileAndRedo(@TempDir Path temp) throws Exception {
        byte[] initial = { 4, 5, 6, 7 };
        Path path = Files.write(temp.resolve("a.bin"), initial);
        try (var session = open(path)) {
            session.overwrite(1, (byte) 0x11);
            session.insertRecord(0, 2);
            assertEquals(2L, session.undo());
            assertEquals(4, session.size());
            assertEquals(0x11, session.get(1));
            assertEquals(6, session.get(2));
            assertEquals(7, session.get(3));

            assertThrows(IOException.class, () -> session.save(path, writeFails()));
            assertRedoSurvives(path, initial, session);
            assertThrows(IOException.class, () -> session.save(path, replaceFails()));
            assertRedoSurvives(path, initial, session);
            assertThrows(AtomicReplaceException.class, () -> session.save(path, atomicReplaceFails()));
            assertRedoSurvives(path, initial, session);
            assertNoTemps(temp);
        }
    }

    @Test
    void saveUndoAndMovedBytesMatchReferenceTape(@TempDir Path temp) throws Exception {
        byte[] initial = { 1, 2, 3, 4, 5, 6, 7, 8 };
        Path path = Files.write(temp.resolve("a.bin"), initial);
        var tape = new Tape(initial);
        var trace = new ArrayList<String>();
        try (var session = open(path)) {
            int step = 0;
            step = edit(trace, session, tape, step, "overwrite 1 to 9", () -> {
                session.overwrite(1, (byte) 9);
                tape.overwrite(1, (byte) 9);
            });
            step = edit(trace, session, tape, step, "insert row below 0", () -> {
                session.insertRecord(0, 4);
                tape.insertRecord(0, 4);
            });
            assertFalse(session.changed(8), "moved tail");
            assertTrue(session.changed(4), "inserted byte");
            assertEquals(5, session.get(8));

            step = edit(trace, session, tape, step, "save insert", () -> saveBoth(session, tape, path));
            assertFalse(session.dirty());
            assertFalse(session.changed(8));
            step = edit(trace, session, tape, step, "undo saved insert", () -> {
                session.undo();
                tape.undo();
            });
            assertTrue(session.dirty());
            for (int i = 0; i < 8; i++)
                assertFalse(session.changed(i), "moved back " + i);
            step = edit(trace, session, tape, step, "undo saved overwrite", () -> {
                session.undo();
                tape.undo();
            });
            assertEquals(2, session.get(1));
            assertTrue(session.changed(1));
            step = edit(trace, session, tape, step, "redo overwrite", () -> {
                session.redo();
                tape.redo();
            });
            step = edit(trace, session, tape, step, "redo insert", () -> {
                session.redo();
                tape.redo();
            });
            assertFalse(session.dirty());
            assertFalse(session.changed(8));

            step = edit(trace, session, tape, step, "overwrite inserted byte", () -> {
                session.overwrite(4, (byte) 0x41);
                tape.overwrite(4, (byte) 0x41);
            });
            step = edit(trace, session, tape, step, "save edited insert", () -> saveBoth(session, tape, path));
            step = edit(trace, session, tape, step, "undo value on saved insert", () -> {
                session.undo();
                tape.undo();
            });
            assertEquals(0x20, session.get(4));
            assertTrue(session.changed(4));
            assertFalse(session.changed(7));
            step = edit(trace, session, tape, step, "undo saved insert with parked value", () -> {
                session.undo();
                tape.undo();
            });
            step = edit(trace, session, tape, step, "redo insert restores parked value", () -> {
                session.redo();
                tape.redo();
            });
            assertEquals(0x20, session.get(4));
            assertTrue(session.changed(4));
            assertFalse(session.changed(7));
            step = edit(trace, session, tape, step, "redo value", () -> {
                session.redo();
                tape.redo();
            });
            assertEquals(0x41, session.get(4));
            assertFalse(session.dirty());

            step = edit(trace, session, tape, step, "undo to leave redo", () -> {
                session.undo();
                tape.undo();
            });
            byte[] disk = Files.readAllBytes(path);
            assertThrows(IOException.class, () -> session.save(path, writeFails()));
            assertArrayEquals(disk, Files.readAllBytes(path));
            tape.assertSame(session, step, trace);
            step = edit(trace, session, tape, step, "redo after failed save", () -> {
                session.redo();
                tape.redo();
            });
            assertEquals(0x41, session.get(4));
            assertFalse(session.changed(8));

            Random rng = new Random(20261202);
            for (int i = 0; i < 200; i++) {
                int mark = step;
                String label = randomStep(rng, session, tape, path);
                trace.add(mark + ":" + label);
                if (label.startsWith("fail")) assertArrayEquals(tape.baseline(), Files.readAllBytes(path));
                tape.assertSame(session, mark, trace);
                step = mark + 1;
            }
        }
    }

    private static int edit(ArrayList<String> trace, EditSession session, Tape tape, int step, String label,
            Step action)
            throws Exception {
        trace.add(step + ":" + label);
        action.run();
        tape.assertSame(session, step, trace);
        return step + 1;
    }

    private static void saveBoth(EditSession session, Tape tape, Path path) throws IOException {
        session.save(path);
        tape.save();
        assertArrayEquals(tape.baseline(), Files.readAllBytes(path));
    }

    private static String randomStep(Random rng, EditSession session, Tape tape, Path path) throws IOException {
        return switch (rng.nextInt(6)) {
        case 0 -> {
            session.undo();
            tape.undo();
            yield "undo";
        }
        case 1 -> {
            session.redo();
            tape.redo();
            yield "redo";
        }
        case 2 -> {
            if (session.size() == 0) yield "skip";
            int index = rng.nextInt((int) session.size());
            byte value = (byte) rng.nextInt(6);
            session.overwrite(index, value);
            tape.overwrite(index, value);
            yield "overwrite " + index + " " + value;
        }
        case 3 -> {
            int width = 4;
            long rows = session.size() == 0 ? 1 : (session.size() + width - 1) / width;
            long row = session.size() == 0 ? 0 : rng.nextInt((int) rows);
            session.insertRecord(row, width);
            tape.insertRecord(row, width);
            yield "insert " + row;
        }
        case 4 -> {
            session.save(path);
            tape.save();
            yield "save";
        }
        default -> {
            assertThrows(IOException.class, () -> session.save(path, writeFails()));
            yield "fail";
        }
        };
    }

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
                        new AtomicMoveNotSupportedException(file.toString(), target.toString(), "test"));
            }
        };
    }

    /** Redo of the undone insert still shifts the tail without marking those bytes changed. */
    private static void assertRedoSurvives(Path path, byte[] original, EditSession session) throws IOException {
        assertArrayEquals(original, Files.readAllBytes(path));
        assertEquals(4, session.size());
        assertEquals(0x11, session.get(1));
        assertEquals(6, session.get(2));
        assertEquals(2L, session.redo());
        assertEquals(6, session.size());
        assertEquals(0x20, session.get(2));
        assertTrue(session.changed(2));
        assertEquals(6, session.get(4));
        assertFalse(session.changed(4));
        assertEquals(7, session.get(5));
        assertFalse(session.changed(5));
        assertEquals(2L, session.undo());
        assertEquals(4, session.size());
        assertEquals(1L, session.undo());
        assertEquals(5, session.get(1));
        assertEquals(1L, session.redo());
        assertEquals(0x11, session.get(1));
        assertEquals(2L, session.redo());
        assertEquals(2L, session.undo());
    }

    private static EditSession open(Path path) throws IOException {
        var session = new EditSession(ByteSource.open(path), new MemoryClipboard());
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
        for (int i = 0; i < out.length; i++)
            out[i] = session.get(i);
        return out;
    }

    @FunctionalInterface
    private interface Step {
        void run() throws Exception;
    }

    /**
     * Independent byte tape. A negative source index is an unsaved insert. Save makes the current
     * bytes the baseline. Undo of a saved insert leaves a hole, so the document is dirty even when
     * no displayed byte differs from the baseline byte it still shows.
     */
    private static final class Tape {
        private byte[] baseline;
        private byte[] value;
        private int[] source;
        private final ArrayDeque<Op> undo = new ArrayDeque<>();
        private final ArrayDeque<Op> redo = new ArrayDeque<>();

        private Tape(byte[] initial) {
            baseline = initial.clone();
            value = initial.clone();
            source = new int[initial.length];
            for (int i = 0; i < source.length; i++)
                source[i] = i;
        }

        private byte[] baseline() { return baseline.clone(); }

        private void overwrite(int index, byte next) {
            if (value[index] == next) return;
            undo.addFirst(new Put(index, value[index], next));
            value[index] = next;
            redo.clear();
        }

        private void insertRecord(long afterRow, int width) {
            int at;
            int count;
            if (value.length == 0) {
                at = 0;
                count = width;
            } else {
                var layout = new WrapLayout(width);
                long start = layout.index(afterRow, 0, value.length);
                if (start < 0) throw new IndexOutOfBoundsException();
                long rowEnd = Math.min(start + width, value.length);
                int pad = Math.toIntExact(start + width - rowEnd);
                at = Math.toIntExact(rowEnd);
                count = pad + width;
            }
            var op = new Ins(at, count);
            undo.addFirst(op);
            redo.clear();
            insertFresh(op);
        }

        private void undo() {
            if (undo.isEmpty()) return;
            Op op = undo.removeFirst();
            op.undo(this);
            redo.addFirst(op);
        }

        private void redo() {
            if (redo.isEmpty()) return;
            Op op = redo.removeFirst();
            op.redo(this);
            undo.addFirst(op);
        }

        private void save() {
            baseline = value.clone();
            source = new int[value.length];
            for (int i = 0; i < source.length; i++)
                source[i] = i;
            for (Op op : undo)
                op.acceptSaved();
            for (Op op : redo)
                op.releaseSaved();
        }

        private void assertSame(EditSession session, int step, ArrayList<String> trace) {
            String where = "step " + step + " " + trace;
            assertEquals(value.length, session.size(), where);
            boolean dirty = false;
            var seen = new boolean[baseline.length];
            for (int i = 0; i < value.length; i++) {
                assertEquals(value[i], session.get(i), where + " value " + i);
                boolean changed = source[i] < 0 || value[i] != baseline[source[i]];
                assertEquals(changed, session.changed(i), where + " changed " + i);
                dirty |= changed;
                if (source[i] >= 0) seen[source[i]] = true;
            }
            for (boolean covered : seen)
                dirty |= !covered;
            assertEquals(dirty, session.dirty(), where);
        }

        private void insertFresh(Ins op) {
            int[] hole = baselineHole(op.at, op.count);
            if (hole != null) {
                op.baked = true;
                var vals = new byte[op.count];
                for (int i = 0; i < op.count; i++)
                    vals[i] = baseline[hole[i]];
                insertBytes(op.at, hole, vals);
                return;
            }
            var none = new int[op.count];
            Arrays.fill(none, -1);
            var vals = new byte[op.count];
            Arrays.fill(vals, (byte) 0x20);
            insertBytes(op.at, none, vals);
        }

        private void restore(int at, int[] indexes, int[] offsets, byte[] parked) {
            var vals = new byte[indexes.length];
            for (int i = 0; i < indexes.length; i++)
                vals[i] = baseline[indexes[i]];
            insertBytes(at, indexes, vals);
            if (offsets == null) return;
            for (int i = 0; i < offsets.length; i++)
                value[at + offsets[i]] = parked[i];
        }

        private int[] baselineHole(int at, int count) {
            if (count < 1 || at < 0 || at > value.length) return null;
            int holeStart;
            int holeEnd;
            if (value.length == 0) {
                if (at != 0) return null;
                holeStart = 0;
                holeEnd = baseline.length;
            } else if (at == value.length) {
                if (source[value.length - 1] < 0) return null;
                holeStart = source[value.length - 1] + 1;
                holeEnd = baseline.length;
            } else if (source[at] < 0 || insideSpan(at) || (at > 0 && source[at - 1] < 0)) {
                return null;
            } else {
                holeStart = at == 0 ? 0 : source[at - 1] + 1;
                holeEnd = source[at];
            }
            if (holeStart < 0 || holeEnd - holeStart != count) return null;
            for (int i = 0; i < count; i++)
                if (baseline[holeStart + i] != 0x20) return null;
            var hole = new int[count];
            for (int i = 0; i < count; i++)
                hole[i] = holeStart + i;
            return hole;
        }

        private boolean insideSpan(int at) {
            return at > 0 && source[at] >= 0 && source[at - 1] >= 0 && source[at] == source[at - 1] + 1;
        }

        private void insertBytes(int at, int[] src, byte[] vals) {
            var nextValue = new byte[value.length + vals.length];
            var nextSource = new int[source.length + src.length];
            System.arraycopy(value, 0, nextValue, 0, at);
            System.arraycopy(source, 0, nextSource, 0, at);
            System.arraycopy(vals, 0, nextValue, at, vals.length);
            System.arraycopy(src, 0, nextSource, at, src.length);
            System.arraycopy(value, at, nextValue, at + vals.length, value.length - at);
            System.arraycopy(source, at, nextSource, at + src.length, source.length - at);
            value = nextValue;
            source = nextSource;
        }

        private void removeRange(int at, int count) {
            var nextValue = new byte[value.length - count];
            var nextSource = new int[source.length - count];
            System.arraycopy(value, 0, nextValue, 0, at);
            System.arraycopy(source, 0, nextSource, 0, at);
            System.arraycopy(value, at + count, nextValue, at, value.length - at - count);
            System.arraycopy(source, at + count, nextSource, at, source.length - at - count);
            value = nextValue;
            source = nextSource;
        }

        private int[] parkedOffsets(int at, int count) {
            var offsets = new ArrayList<Integer>();
            for (int i = 0; i < count; i++) {
                int src = source[at + i];
                if (src < 0) throw new IllegalStateException("saved range contains an unsaved insert");
                if (value[at + i] != baseline[src]) offsets.add(i);
            }
            return offsets.stream().mapToInt(Integer::intValue).toArray();
        }

        private byte[] parkedValues(int at, int[] offsets) {
            var parked = new byte[offsets.length];
            for (int i = 0; i < offsets.length; i++)
                parked[i] = value[at + offsets[i]];
            return parked;
        }

        private interface Op {
            void undo(Tape tape);

            void redo(Tape tape);

            void acceptSaved();

            void releaseSaved();
        }

        private static final class Put implements Op {
            private final int index;
            private final byte before;
            private final byte after;

            private Put(int index, byte before, byte after) {
                this.index = index;
                this.before = before;
                this.after = after;
            }

            public void undo(Tape tape) { tape.value[index] = before; }

            public void redo(Tape tape) { tape.value[index] = after; }

            public void acceptSaved() {}

            public void releaseSaved() {}
        }

        private static final class Ins implements Op {
            private final int at;
            private final int count;
            private boolean baked;
            private int[] removedSource;
            private int[] parkedOffsets;
            private byte[] parkedValues;

            private Ins(int at, int count) {
                this.at = at;
                this.count = count;
            }

            public void undo(Tape tape) {
                if (!baked) {
                    tape.removeRange(at, count);
                    return;
                }
                parkedOffsets = tape.parkedOffsets(at, count);
                parkedValues = tape.parkedValues(at, parkedOffsets);
                removedSource = Arrays.copyOfRange(tape.source, at, at + count);
                tape.removeRange(at, count);
            }

            public void redo(Tape tape) {
                if (!baked) {
                    tape.insertFresh(this);
                    return;
                }
                tape.restore(at, removedSource, parkedOffsets, parkedValues);
            }

            public void acceptSaved() {
                baked = true;
                removedSource = null;
                parkedOffsets = null;
                parkedValues = null;
            }

            public void releaseSaved() {
                baked = false;
                removedSource = null;
                parkedOffsets = null;
                parkedValues = null;
            }
        }
    }
}
