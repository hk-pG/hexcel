package jp.hexcel.core.edit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import jp.hexcel.core.edit.TextPasteInput.Format;
import jp.hexcel.core.edit.TextPastePlan.Tail;
import jp.hexcel.core.edit.TextPastePlan.Target;
import jp.hexcel.core.edit.TextPastePlan.Slot;

class TextPastePlanTest {
    private static final Charset MS932 = Charset.forName("MS932");

    @Test
    void literalQuotesAreNotTsvAndAreNotTrimmed() throws Exception {
        TextPasteInput literal = TextPasteInput.parse("\"A\" ", Format.LITERAL);
        assertEquals("\"A\" ", literal.cell(0, 0));

        TextPasteInput table = TextPasteInput.parse("\"a\"\"b\"\t\r\nc\tD\r\n", Format.TABLE);
        assertEquals(2, table.rowCount());
        assertEquals(2, table.columnCount());
        assertEquals("a\"b", table.cell(0, 0));
        assertEquals("", table.cell(0, 1));
        assertEquals("D", table.cell(1, 1));
        assertEquals("", TextPasteInput.parse("A\n\n", Format.TABLE).cell(1, 0));
    }

    @Test
    void rejectsRaggedMalformedAndQuotedControlsWithoutGuessingStructure() {
        assertCoordinates(2, 1, assertThrows(TextPasteException.class,
                () -> TextPasteInput.parse("A\tB\nC", Format.TABLE)));
        assertCoordinates(1, 2, assertThrows(TextPasteException.class,
                () -> TextPasteInput.parse("A\t\"B\nC\"\tD", Format.TABLE)));
        assertCoordinates(1, 1, assertThrows(TextPasteException.class,
                () -> TextPasteInput.parse("\"A\"b", Format.TABLE)));
        assertCoordinates(1, 1, assertThrows(TextPasteException.class,
                () -> TextPasteInput.parse("A\tB", Format.LITERAL)));
    }

    @Test
    void eachExcelRowOverwritesSameByteOffsetUsingTheCurrentCharset() throws Exception {
        byte[] old = filled(20);
        TextPasteInput input = TextPasteInput.parse("日本\r\nA\r\n", Format.TABLE);
        Target target = new Target(0, 2, 2, 1, 10, List.of());
        TextPastePlan ms = TextPastePlan.prepare(input, target, List.of(), Tail.KEEP, MS932, old.length,
                at -> old[(int) at]);
        assertArrayEquals(new long[] { 2, 3, 4, 5, 12 }, ms.indexes());
        assertArrayEquals(new byte[] { (byte) 0x93, (byte) 0xFA, (byte) 0x96, 0x7B, 0x41 }, ms.values());

        TextPastePlan utf = TextPastePlan.prepare(input, target, List.of(), Tail.KEEP, UTF_8, old.length,
                at -> old[(int) at]);
        assertArrayEquals(new long[] { 2, 3, 4, 5, 6, 7, 12 }, utf.indexes());
        assertArrayEquals("日本A".getBytes(UTF_8), utf.values());
        assertEquals(2, utf.affectedRecords());
    }

    @Test
    void matrixUsesOnlyExplicitUniqueTextFieldsAndPaddingIsExplicit() throws Exception {
        Slot name = new Slot("同じ名前", 0, 8, true);
        Slot code = new Slot("同じ名前", 10, 4, true);
        Slot packed = new Slot("別項目", 14, 2, false);
        List<Slot> fields = List.of(name, code, packed);
        var target = new Target(0, 0, 2, 14, 16, fields);
        TextPasteInput input = TextPasteInput.parse("青木\tA12\r\n佐藤\t\r\n", Format.TABLE);
        var old = filled(32);

        var retain = TextPastePlan.prepare(input, target, List.of(name, code), Tail.KEEP, MS932, 32,
                at -> old[(int) at]);
        assertEquals(11, retain.overwrittenBytes());
        assertArrayEquals(new long[] { 0, 1, 2, 3, 10, 11, 12, 16, 17, 18, 19 }, retain.indexes());
        var pad = TextPastePlan.prepare(input, target, List.of(name, code), Tail.SPACE, MS932, 32,
                at -> old[(int) at]);
        assertEquals(20, pad.overwrittenBytes());
        assertEquals(0x20, pad.values()[7]);
        assertEquals(0x20, pad.values()[11]);
        assertTrue(Arrays.stream(pad.indexes()).noneMatch(i -> i == 8 || i == 9 || i >= 24));
        assertThrows(TextPasteException.class,
                () -> TextPastePlan.prepare(input, target, List.of(name, name), Tail.KEEP, MS932, 32, at -> 0));
        assertThrows(TextPasteException.class,
                () -> TextPastePlan.prepare(input, target, List.of(name, packed), Tail.KEEP, MS932, 32, at -> 0));
        assertThrows(TextPasteException.class,
                () -> TextPastePlan.prepare(input, target, List.of(), Tail.KEEP, MS932, 32, at -> 0));
    }

    @Test
    void rejectsEntirePlanForUnrepresentableBytesAndShortLastRecord() throws Exception {
        Target t = new Target(0, 0, 1, 1, 8, List.of());
        TextPasteInput emoji = TextPasteInput.parse("A\n😀", Format.TABLE);
        assertCoordinates(2, 1, assertThrows(TextPasteException.class,
                () -> TextPastePlan.prepare(emoji, t, List.of(), Tail.KEEP, MS932, 16, at -> 0x20)));
        TextPasteInput oversize = TextPasteInput.parse("A\n日本", Format.TABLE);
        var shortRecord = assertThrows(TextPasteException.class,
                () -> TextPastePlan.prepare(oversize, t, List.of(), Tail.KEEP, UTF_8, 13, at -> 0x20));
        assertCoordinates(2, 1, shortRecord);
        assertTrue(shortRecord.getMessage().contains("必要 6 バイト、空き 5 バイト"));
    }

    @Test
    void rejectsStartingEndingOrCreatingAPartialCharacter() throws Exception {
        byte[] old = new byte[] { (byte) 0x93, (byte) 0xFA, 0x20 };
        TextPasteInput a = TextPasteInput.parse("A", Format.LITERAL);
        for (int col : new int[] { 0, 1 }) {
            Target inner = new Target(0, col, 1, 1, old.length, List.of());
            assertCoordinates(1, 1, assertThrows(TextPasteException.class,
                    () -> TextPastePlan.prepare(a, inner, List.of(), Tail.KEEP, MS932, old.length,
                            at -> old[(int) at])));
        }
        byte[] invalidLead = new byte[] { (byte) 0x81, 0, 0x20 };
        Target afterLead = new Target(0, 1, 1, 1, invalidLead.length, List.of());
        assertThrows(TextPasteException.class,
                () -> TextPastePlan.prepare(a, afterLead, List.of(), Tail.KEEP, MS932, invalidLead.length,
                        at -> invalidLead[(int) at]));
    }

    @Test
    void keepsLongLogicalPositionAndSkipsAbsentBlankRows() throws Exception {
        long logical = Integer.MAX_VALUE + 12L;
        Target t = new Target(logical, 0, 2, 1, 4, List.of());
        TextPasteInput input = TextPasteInput.parse("A\n\n", Format.TABLE);
        var plan = TextPastePlan.prepare(input, t, List.of(), Tail.KEEP, UTF_8, 4 * logical + 1, at -> 0x20);
        assertArrayEquals(new long[] { 4 * logical }, plan.indexes());

        var same = TextPastePlan.prepare(input, t, List.of(), Tail.KEEP, UTF_8, 4 * logical + 1, at -> 'A');
        assertEquals(0, same.changedBytes());
        assertEquals(1, same.overwrittenBytes());
    }

    @Test
    void unrelatedBinaryAndInvalidUtf8DoNotBlockTextFields() throws Exception {
        var old = new byte[] { (byte) 0xFF, (byte) 0x80, '.', '.', '.', (byte) 0xF4, 0,
                (byte) 0xFF };
        var field = new Slot("TEXT", 2, 3, true);
        Target target = new Target(0, 2, 1, 1, old.length, List.of(field));
        TextPasteInput input = TextPasteInput.parse("é", Format.LITERAL);
        var plan = TextPastePlan.prepare(input, target, List.of(field), Tail.KEEP, UTF_8, old.length,
                at -> old[(int) at]);
        assertArrayEquals(new long[] { 2, 3 }, plan.indexes());
        assertArrayEquals("é".getBytes(UTF_8), plan.values());
    }

    @Test
    void mappedMs932TextIsIndependentOfAdjacentHexButNeverSplitsItsOwnCharacter() throws Exception {
        Slot hex = new Slot("HEX", 0, 1, false);
        Slot field = new Slot("TEXT", 1, 1, true);
        Target target = new Target(0, 1, 1, 1, 3, List.of(hex, field));
        TextPasteInput a = TextPasteInput.parse("A", Format.LITERAL);
        var plan = TextPastePlan.prepare(a, target, List.of(field), Tail.KEEP, MS932, 3, at -> {
            assertEquals(1, at, "a mapped field does not read its neighbors");
            return 0;
        });
        assertArrayEquals(new long[] { 1 }, plan.indexes());
        assertArrayEquals(new byte[] { 'A' }, plan.values());
        assertEquals("「A」", plan.preview().samples().getFirst().rendered());
        assertThrows(TextPasteException.class, () -> TextPastePlan.prepare(a, target, List.of(), Tail.KEEP,
                MS932, 3, at -> at == 0 ? 0x81 : 0));

        Slot twoBytes = new Slot("TEXT", 1, 2, true);
        Target second = new Target(0, 1, 1, 1, 3, List.of(hex, twoBytes));
        var old = new int[] { 0x81, 0x93, 0xFA };
        assertThrows(TextPasteException.class, () -> TextPastePlan.prepare(a, second, List.of(twoBytes),
                Tail.KEEP, MS932, 3, at -> old[(int) at]));
        var pad = TextPastePlan.prepare(a, second, List.of(twoBytes), Tail.SPACE, MS932, 3, at -> old[(int) at]);
        assertArrayEquals(new long[] { 1, 2 }, pad.indexes());
        assertArrayEquals(new byte[] { 'A', ' ' }, pad.values());
    }

    @Test
    void denseBlankTableIsCappedBeforeBuildingAPlan() {
        var failure = assertThrows(TextPasteException.class,
                () -> TextPasteInput.parse("\t".repeat(100_000), Format.TABLE));
        assertTrue(failure.getMessage().contains("大きすぎます"));
    }

    @Test
    void hugeLogicalRowDoesNotAllocateOrReadBeforeTheScanLimit() throws Exception {
        TextPasteInput input = TextPasteInput.parse("A", Format.LITERAL);
        Target t = new Target(0, 0, 1, 1, Integer.MAX_VALUE, List.of());
        var reason = assertThrows(TextPasteException.class, () -> TextPastePlan.prepare(input, t,
                List.of(), Tail.KEEP, UTF_8, Integer.MAX_VALUE, at -> {
                    throw new AssertionError("should reject before byte reads");
                }));
        assertTrue(reason.getMessage().contains("大きすぎます"));
    }

    private static byte[] filled(int count) {
        var bytes = new byte[count];
        Arrays.fill(bytes, (byte) '.');
        return bytes;
    }

    private static void assertCoordinates(int row, int column, TextPasteException e) {
        assertEquals(row, e.row());
        assertEquals(column, e.column());
    }
}
