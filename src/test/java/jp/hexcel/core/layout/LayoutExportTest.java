package jp.hexcel.core.layout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.testing.TestFileLinks;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static jp.hexcel.core.layout.LayoutField.Type.*;
import static org.junit.jupiter.api.Assertions.*;

class LayoutExportTest {
    @TempDir
    Path dir;

    private static LayoutField text(String name, int start, int length) {
        return new LayoutField(name, start, length, TEXT, 0, 0);
    }

    private static SavedLayout layout(int width, LayoutField... fields) {
        return new SavedLayout("input.bin", width, new TreeMap<>(), List.of(fields));
    }

    private static ByteSource bytes(String hex) {
        return ByteSource.of(HexFormat.of().parseHex(hex.replace(" ", "")));
    }

    private LayoutExport.Result export(String hex, SavedLayout layout, Charset charset) throws IOException {
        return LayoutExport.write(bytes(hex), layout, charset, dir.resolve("out.tsv"), List.of(),
                () -> false, (done, total) -> {
                });
    }

    private String output() throws IOException {
        return Files.readString(dir.resolve("out.tsv"));
    }

    @Test
    void disambiguatesDuplicateAndReservedNamesOnlyInTheTsvAndPreservesLaterLiteralLabels() throws IOException {
        var fields = List.of(text("氏名", 0, 4), text("氏名", 4, 1), text("氏名 (2)", 5, 1),
                text("レコード番号", 6, 1), text("氏名", 7, 1));
        var layout = new SavedLayout("input.bin", 8, new TreeMap<>(), fields);
        export("8E52 9363 41 42 43 44", layout, Charset.forName("MS932"));
        assertEquals("レコード番号\t行種別\t氏名\t氏名 (3)\t氏名 (2)\tレコード番号 (2)\t氏名 (4)\n"
                + "1\t文字\t山田\tA\tB\tC\tD\n1\tHEX\t8E 52 93 63\t41\t42\t43\t44\n", output());
        assertEquals(fields, layout.fields());
        assertThrows(IllegalArgumentException.class, () -> LayoutField.validate(8, fields));
    }

    @Test
    void preservesRowTypeLabelsInTheLayoutAndReservesTheFilterHeaderOnlyInTheTsv() throws IOException {
        var layout = layout(3, text("行種別", 0, 1), text("行種別", 1, 1), text("行種別 (2)", 2, 1));
        export("414243", layout, UTF_8);
        assertEquals("レコード番号\t行種別\t行種別 (3)\t行種別 (4)\t行種別 (2)\n"
                + "1\t文字\tA\tB\tC\n1\tHEX\t41\t42\t43\n", output());
        assertEquals("行種別", layout.fields().getFirst().name());
        assertThrows(IllegalArgumentException.class, () -> LayoutField.validate(1, List.of(text("行種別", 0, 1))));
    }

    @Test
    void emptyInputWritesOnlyTheUtf8HeaderWithoutABomAndEmptySelectionIsStillRejected() throws IOException {
        export("", layout(1, text("種別", 0, 1)), UTF_8);
        byte[] header = "レコード番号\t行種別\t種別\n".getBytes(UTF_8);
        assertArrayEquals(header, Files.readAllBytes(dir.resolve("out.tsv")));
        assertThrows(IllegalArgumentException.class, () -> export("41", layout(1), UTF_8));
        assertArrayEquals(header, Files.readAllBytes(dir.resolve("out.tsv")));
    }

    @Test
    void exampleAndPartialRecordPreserveRowsAndColumns() throws IOException {
        SavedLayout layout = layout(6, new LayoutField("金額", 3, 2, PACKED, 3, 2),
                text("種別", 0, 3), new LayoutField("残り", 5, 1, HEX, 0, 0));
        assertEquals(new LayoutExport.Result(0, 0, 1), export("414243123D FF 444546123C", layout, UTF_8));
        assertEquals("レコード番号\t行種別\t種別\t金額\t残り\n"
                + "1\t文字\tABC\t-1.23\t\n1\tHEX\t41 42 43\t12 3D\tFF\n"
                + "2\t文字\tDEF\t1.23\t[TRUNCATED]\n2\tHEX\t44 45 46\t12 3C\t\n", output());
        for (String row : output().lines().toList())
            assertEquals(5, row.split("\t", -1).length);

        assertEquals(new LayoutExport.Result(0, 0, 2), export("41424312", layout, UTF_8));
        assertTrue(output().contains("1\t文字\tABC\t[TRUNCATED]\t[TRUNCATED]\n1\tHEX\t41 42 43\t12\t\n"));

        var example = layout(5, text("種別", 0, 3), new LayoutField("金額", 3, 2, PACKED, 3, 2));
        assertEquals(new LayoutExport.Result(0, 0, 0), export("414243123D", example, UTF_8));
        assertEquals("レコード番号\t行種別\t種別\t金額\n1\t文字\tABC\t-1.23\n1\tHEX\t41 42 43\t12 3D\n", output());
    }

    @Test
    void strictlyDecodesUtf8AndEscapesControlsAndLiteralBackslashes() throws IOException {
        var layout = layout(12, text("先\t頭", 0, 9), text("後", 9, 3));
        var result = export("41 FF 42 43 44 45 46 47 48 E38182 "
                + "41 00 42 09 0D 0A 5C 7F 20 E38142", layout, UTF_8);
        assertEquals(new LayoutExport.Result(2, 0, 0), result);
        assertEquals("レコード番号\t行種別\t先\\t頭\t後\n"
                + "1\t文字\t[INVALID_TEXT]\tあ\n1\tHEX\t41 FF 42 43 44 45 46 47 48\tE3 81 82\n"
                + "2\t文字\tA\\u0000B\\t\\r\\n\\\\\\^? \t[INVALID_TEXT]\n"
                + "2\tHEX\t41 00 42 09 0D 0A 5C 7F 20\tE3 81 42\n", output());
        assertFalse(output().contains("\0"));
        assertEquals(new LayoutExport.Result(1, 0, 0),
                export("41 E3 81", layout(3, text("文字", 0, 3)), UTF_8));
        assertTrue(output().contains("1\t文字\t[INVALID_TEXT]\n1\tHEX\t41 E3 81\n"));
    }

    @Test
    void decodesMs932AndRejectsUnmappableAndIncompleteSequences() throws IOException {
        assertEquals(new LayoutExport.Result(2, 0, 0),
                export("82A0 81AD 4182", layout(2, text("文字", 0, 2)), Charset.forName("MS932")));
        assertTrue(output().endsWith("1\t文字\tあ\n1\tHEX\t82 A0\n2\t文字\t[INVALID_TEXT]\n2\tHEX\t81 AD\n"
                + "3\t文字\t[INVALID_TEXT]\n3\tHEX\t41 82\n"));
    }

    @Test
    void validatesPackedDigitsPaddingAndSignAndPreservesScale() throws IOException {
        var layout = layout(2, new LayoutField("額", 0, 2, PACKED, 2, 2));
        assertEquals(new LayoutExport.Result(0, 3, 0),
                export("012F 010D 000C 112F 01AF 012B", layout, UTF_8));
        assertTrue(output()
                .contains("1\t文字\t0.12\n1\tHEX\t01 2F\n2\t文字\t-0.10\n2\tHEX\t01 0D\n3\t文字\t0.00\n3\tHEX\t00 0C\n"));
        assertTrue(output().endsWith("4\t文字\t[INVALID_PACKED]\n4\tHEX\t11 2F\n"
                + "5\t文字\t[INVALID_PACKED]\n5\tHEX\t01 AF\n6\t文字\t[INVALID_PACKED]\n6\tHEX\t01 2B\n"));
    }

    @Test
    void cancelledOrFailedExportKeepsDestinationAndRemovesTemporaryFile() throws IOException {
        Path target = Files.writeString(dir.resolve("out.tsv"), "previous");
        var layout = layout(1, text("文字", 0, 1));
        long[] progress = { 0 };
        assertThrows(CancellationException.class, () -> LayoutExport.write(bytes("4142"), layout, UTF_8,
                target, List.of(), () -> progress[0] == 2, (done, total) -> progress[0] = done));
        assertEquals(2, progress[0]);
        assertEquals("previous", output());

        ByteSource broken = new ByteSource() {
            public long size() { return 2; }

            public byte get(long index) {
                if (index == 1) throw new UncheckedIOException(new IOException("read failure"));
                return 'A';
            }
        };
        assertThrows(IOException.class, () -> LayoutExport.write(broken, layout, UTF_8, target,
                List.of(), () -> false, (done, total) -> {
                }));
        assertEquals("previous", output());
        assertOnlyDestinationRemains(target);

        ExportIo noAtomicMove = new ExportIo() {
            @Override
            void replace(Path temp, Path output) throws IOException {
                throw new IOException("atomic move unsupported");
            }
        };
        assertThrows(IOException.class, () -> LayoutExport.write(bytes("41"), layout, UTF_8, target,
                List.of(), () -> false, (done, total) -> {
                }, noAtomicMove));
        assertEquals("previous", output());
        assertOnlyDestinationRemains(target);
    }

    @Test
    void failedCleanupRetainsTemporaryPathAndOriginalFailure() throws IOException {
        Path target = Files.writeString(dir.resolve("out.tsv"), "previous");
        var layout = layout(1, text("文字", 0, 1));
        var locked = new IOException("locked");
        var moveFailure = new IOException("move failed");
        var io = new ExportIo() {
            Path leftover;

            @Override
            void deleteTemporary(Path temp) throws IOException {
                leftover = temp;
                throw locked;
            }

            @Override
            void replace(Path temp, Path destination) throws IOException {
                throw moveFailure;
            }
        };
        long[] progress = { 0 };
        var cancelled = assertThrows(CancellationException.class, () -> LayoutExport.write(bytes("4142"),
                layout, UTF_8, target, List.of(), () -> progress[0] == 1, (done, total) -> progress[0] = done, io));
        assertCleanupFailure(cancelled, io.leftover, locked);
        assertEquals("previous", output());

        var failed = assertThrows(IOException.class, () -> LayoutExport.write(bytes("41"), layout, UTF_8,
                target, List.of(), () -> false, (done, total) -> {
                }, io));
        assertSame(moveFailure, failed);
        assertCleanupFailure(failed, io.leftover, locked);
        assertEquals("previous", output());
    }

    private static void assertCleanupFailure(Exception original, Path temp, IOException cause) {
        assertTrue(Files.isRegularFile(temp));
        assertEquals(1, original.getSuppressed().length);
        var cleanup = assertInstanceOf(LayoutExport.CleanupException.class, original.getSuppressed()[0]);
        assertSame(cause, cleanup.getCause());
        assertTrue(cleanup.getMessage().contains(temp.toString()));
    }

    private void assertOnlyDestinationRemains(Path target) throws IOException {
        try (var files = Files.list(dir)) {
            assertEquals(List.of(target), files.toList());
        }
    }

    @Test
    void rejectsProtectedPathsIncludingHardLinksAndMissingSettings() throws IOException {
        Path source = Files.writeString(dir.resolve("input.bin"), "A");
        Path alias = Files.createLink(dir.resolve("hard-link.tsv"), source);
        Path settings = dir.resolve("layouts.properties");
        var layout = layout(1, text("文字", 0, 1));
        try (var session = new EditSession(ByteSource.open(source), new MemoryClipboard())) {
            session.bind(source);
            for (Path target : List.of(dir.resolve("./input.bin"), alias, settings)) {
                assertThrows(IOException.class, () -> LayoutExport.writeSession(session, layout, UTF_8, target,
                        List.of(settings), () -> false, (done, total) -> {
                        }));
            }
        }
        assertEquals("A", Files.readString(source));
        assertFalse(Files.exists(settings));
    }

    @Test
    void rejectsSymlinkToAnotherOpenFile() throws IOException {
        Path open = Files.writeString(dir.resolve("other.bin"), "B");
        Path symlink = dir.resolve("alias.tsv");
        TestFileLinks.createOrSkip(symlink, open);
        assertThrows(IOException.class, () -> LayoutExport.write(bytes("41"), layout(1, text("文字", 0, 1)),
                UTF_8, symlink, List.of(open), () -> false, (done, total) -> {
                }));
        assertEquals("B", Files.readString(open));
    }

    @Test
    void sessionExportIncludesEditsAndPreservesUndoAndRedo() throws IOException {
        Path source = Files.writeString(dir.resolve("input.bin"), "A");
        try (var session = new EditSession(ByteSource.open(source), new MemoryClipboard())) {
            session.bind(source);
            session.overwrite(0, (byte) 'B');
            session.overwrite(0, (byte) 'C');
            session.undo();
            LayoutExport.writeSession(session, layout(1, text("文字", 0, 1)), UTF_8,
                    dir.resolve("out.tsv"), List.of(), () -> false, (done, total) -> {
                    });
            assertTrue(output().endsWith("1\t文字\tB\n1\tHEX\t42\n"));
            assertEquals("A", Files.readString(source));
            assertTrue(session.dirty());
            assertEquals('B', session.get(0));
            session.redo();
            assertEquals('C', session.get(0));
            session.undo();
            session.undo();
            assertEquals('A', session.get(0));
            assertFalse(session.dirty());
        }
    }
}
