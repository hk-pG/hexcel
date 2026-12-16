package jp.hexcel.core.edit;

import java.util.HexFormat;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RectangularPasteTest {
    @Test
    void tilesTwoByTwoIntoFourBySixFromAnOffsetWithoutTouchingNeighboringBytes() throws Exception {
        byte[] original = new byte[48];
        java.util.Arrays.fill(original, (byte) 0x7E);
        var clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(original), clipboard)) {
            clipboard.setText("00\tA1\r\nB2\t\r\n");
            PasteResult result = session.paste(1, 1, 8, 4, 6);
            assertEquals("4行×6列に貼り付けました。", result.message());
            String rowA = "7E00A100A100A17E";
            String rowB = "7EB27EB27EB27E7E";
            String guard = "7E".repeat(8);
            String expected = guard + rowA + rowB + rowA + rowB + guard;
            assertEquals(expected, hex(session));
            assertEquals(9, session.undo());
            assertEquals(guard.repeat(6), hex(session));
            assertFalse(session.dirty());
            assertEquals(-1, session.undo());
            assertEquals(9, session.redo());
            assertEquals(expected, hex(session));
            assertEquals(-1, session.redo());
        }
    }

    @Test
    void fillsSingleByteAcrossASelectionAndKeepsNoOpRedo() throws Exception {
        var clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(new byte[12]), clipboard)) {
            clipboard.setText("A0");
            assertEquals(PasteResult.Kind.APPLIED, session.paste(0, 1, 4, 3, 2).kind());
            assertEquals("00A0A000".repeat(3), hex(session));
            assertEquals(1, session.undo());
            long rev = session.revision();
            clipboard.setText("00");
            assertEquals(PasteResult.Kind.APPLIED, session.paste(0, 1, 4, 3, 2).kind());
            clipboard.setText("\t\n\t");
            assertEquals(PasteResult.Kind.APPLIED, session.paste(0, 1, 4, 2, 2).kind());
            assertEquals(rev, session.revision());
            assertFalse(session.dirty());
            assertEquals(1, session.redo());
        }
    }

    @Test
    void incompatibilityRightEdgeEofInvalidAndRaggedInputNeverWriteOrLoseRedo() throws Exception {
        var clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(new byte[10]), clipboard)) {
            session.overwrite(0, (byte) 1);
            assertEquals(0, session.undo());
            long rev = session.revision();

            clipboard.setText("11\t22\n33\t44");
            PasteResult mismatch = session.paste(0, 0, 4, 1, 3);
            assertEquals(PasteResult.Kind.INCOMPATIBLE_SELECTION, mismatch.kind());
            assertTrue(mismatch.message().contains("2行×2列"));
            assertTrue(mismatch.message().contains("1行×3列"));
            assertTrue(mismatch.message().contains("先頭1セル"));

            clipboard.setText("11\t22");
            assertEquals(PasteResult.Kind.OUT_OF_BOUNDS, session.paste(0, 3, 4, 2, 1).kind());
            assertEquals(PasteResult.Kind.OUT_OF_BOUNDS, session.paste(1, 1, 4, 2, 1).kind());

            clipboard.setText("11\t22\n33");
            PasteResult ragged = session.paste(0, 0, 4, 2, 2);
            assertEquals(PasteResult.Kind.INCOMPATIBLE_SELECTION, ragged.kind());
            assertTrue(ragged.message().contains("列数が異なります"));

            clipboard.setText("11\t22\n33\tZZ");
            PasteResult invalid = session.paste(0, 3, 4, 1, 3);
            assertEquals(PasteResult.Kind.INVALID_CELL, invalid.kind());
            assertEquals("2行2列の値が不正です: ZZ", invalid.message());
            assertEquals(rev, session.revision());
            assertFalse(session.dirty());
            assertEquals("00".repeat(10), hex(session));
            assertEquals(0, session.redo());
        }
    }

    @Test
    void partialLastRowAcceptsBlankPaddingButNeverWrapsAValue() throws Exception {
        var clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(new byte[9]), clipboard)) {
            clipboard.setText("42\t");
            assertEquals("3行×2列に貼り付けました。", session.paste(0, 0, 4, 3, 1).message());
            assertEquals("42000000".repeat(2) + "42", hex(session));
            session.undo();
            clipboard.setText("42\t00");
            assertEquals(PasteResult.Kind.OUT_OF_BOUNDS, session.paste(0, 0, 4, 3, 1).kind());
            assertFalse(session.dirty());
            clipboard.setText("42\t00");
            PasteResult anchor = session.paste(2, 0, 4, 1, 1);
            assertEquals(PasteResult.Kind.APPLIED, anchor.kind());
            assertTrue(anchor.trimmedEnd());
            assertEquals("ファイルの末尾を超えた部分を切り捨てました。", anchor.message());
            assertEquals("00".repeat(8) + "42", hex(session));
        }
    }

    @Test
    void repeatSizeAndLongOffsetAreCheckedBeforeAllocationAndBlankTilesCanBeHuge() {
        assertEquals(PasteResult.Kind.TOO_LARGE,
                TsvPaste.plan("00", 0, 0, 8, Long.MAX_VALUE, Integer.MAX_VALUE, 8).result().kind());
        assertEquals(PasteResult.Kind.OUT_OF_BOUNDS,
                TsvPaste.plan("00", Long.MAX_VALUE - 1, 0, 1, Long.MAX_VALUE, 2, 1).result().kind());
        var blank = TsvPaste.plan("\t", 0, 0, 8, Long.MAX_VALUE, Integer.MAX_VALUE, 8);
        assertEquals(PasteResult.Kind.APPLIED, blank.result().kind());
        assertEquals(0, blank.indexes().length);
    }

    @Test
    void oversizedNoOpRepeatKeepsHistoryBeforeAllocatingAndExactlyTheLimitIsAllowed() throws Exception {
        var clipboard = new MemoryClipboard();
        try (var session = new EditSession(ByteSource.of(new byte[5_000_000]), clipboard)) {
            session.overwrite(0, (byte) 1);
            assertEquals(0, session.undo());
            long revision = session.revision();
            clipboard.setText("00");
            PasteResult rejected = session.paste(0, 0, 1_000, 5_000, 1_000);
            assertEquals(PasteResult.Kind.TOO_LARGE, rejected.kind());
            assertTrue(rejected.message().contains("250000セル"));
            assertEquals(revision, session.revision());
            assertFalse(session.dirty());
            assertEquals(0, session.get(4_999_999));
            assertEquals(0, session.redo());
        }

        TsvPaste.Plan accepted = TsvPaste.plan("01", 0, 0, 1_000, 250_000, 250, 1_000);
        assertEquals(PasteResult.Kind.APPLIED, accepted.result().kind());
        assertEquals(250_000, accepted.indexes().length);
        assertEquals(249_999, accepted.indexes()[249_999]);
        TsvPaste.Plan rejected = TsvPaste.plan("01", 0, 0, 1_000, 251_000, 251, 1_000);
        assertEquals(PasteResult.Kind.TOO_LARGE, rejected.result().kind());
        assertEquals(0, rejected.indexes().length);
    }

    @Test
    void trailingSingleColumnBlankFromInternalCopyKeepsShapeForRepeat() throws Exception {
        var clipboard = new MemoryClipboard();
        byte[] original = HexFormat.of().parseHex("102030405060707F7C");
        try (var session = new EditSession(ByteSource.of(original), clipboard)) {
            session.copyRegion(1, 1, 2, 1, 4);
            assertEquals("60\n\n", clipboard.text());
            assertEquals(PasteResult.Kind.APPLIED, session.paste(0, 1, 4, 2, 2).kind());
            assertEquals("106060405060707F7C", hex(session));
            session.undo();
            clipboard.setText("60\r\n");
            assertEquals(PasteResult.Kind.APPLIED, session.paste(0, 1, 4, 2, 2).kind());
            assertEquals("106060405060607F7C", hex(session));
        }
    }

    private static String hex(EditSession session) {
        var bytes = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < bytes.length; i++)
            bytes[i] = session.get(i);
        return HexFormat.of().withUpperCase().formatHex(bytes);
    }
}
