package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TsvCopyTest {
    @Test
    void regionChoosesIndexesWithoutReadingBytes() {
        TsvCopy.Region region = TsvCopy.region(0, 0, 2, 4, 4, 6);
        assertEquals(0, region.index(0, 0));
        assertEquals(3, region.index(0, 3));
        assertEquals(4, region.index(1, 0));
        assertEquals(5, region.index(1, 1));
        assertEquals(-1, region.index(1, 2));
        assertEquals(-1, region.index(1, 3));
        assertEquals(-1, TsvCopy.region(1, 2, 1, 3, 4, 8).index(0, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> region.index(2, 0));
    }

    @Test
    void tsvReadsOnlyPresentBytes() {
        byte[] data = { 0x01, 0x00, (byte) 0xFF, 0x10, 0x20, 0x30 };
        var reads = new ArrayList<Long>();
        TsvCopy.Region region = TsvCopy.region(0, 0, 2, 4, 4, data.length);
        String text = TsvCopy.tsv(region, index -> {
            reads.add(index);
            return data[Math.toIntExact(index)];
        });
        assertEquals("01\t00\tFF\t10\n20\t30\t\t", text);
        assertEquals(List.of(0L, 1L, 2L, 3L, 4L, 5L), reads);
        assertEquals("", TsvCopy.field(-1, index -> {
            throw new AssertionError(index);
        }));
        assertEquals("0A", TsvCopy.field(0, index -> (byte) 0x0a));
    }

    @Test
    void emptyCellsKeepTheirSeparators() {
        TsvCopy.Region pastWidth = TsvCopy.region(0, 3, 1, 2, 4, 4);
        assertEquals(3, pastWidth.index(0, 0));
        assertEquals(-1, pastWidth.index(0, 1));
        assertEquals("03\t", TsvCopy.tsv(pastWidth, index -> (byte) index));

        TsvCopy.Region pastEnd = TsvCopy.region(0, 0, 2, 2, 4, 4);
        assertEquals(-1, pastEnd.index(1, 0));
        assertEquals(-1, pastEnd.index(1, 1));
        assertEquals("00\t01\n\t", TsvCopy.tsv(pastEnd, index -> (byte) index));

        TsvCopy.Region one = TsvCopy.region(0, 0, 1, 1, 4, 1);
        assertEquals("00", TsvCopy.tsv(one, index -> (byte) 0));
        assertEquals("", TsvCopy.tsv(TsvCopy.region(0, 0, 1, 1, 4, 0), index -> {
            throw new AssertionError(index);
        }));
    }

    @Test
    void rowPastLongMaxStaysEmpty() {
        TsvCopy.Region region = TsvCopy.region(Long.MAX_VALUE, 0, 2, 1, 1, 1);
        assertEquals(-1, region.index(0, 0));
        assertEquals(-1, region.index(1, 0));
        assertEquals("\n", TsvCopy.tsv(region, index -> {
            throw new AssertionError(index);
        }));
    }

    @Test
    void rejectedArgumentsThrowBeforeTheWidthIsChecked() {
        var negative = assertThrows(IllegalArgumentException.class, () -> TsvCopy.region(-1, 0, 1, 1, 0, 1));
        assertNull(negative.getMessage());
        assertThrows(IllegalArgumentException.class, () -> TsvCopy.region(0, -1, 1, 1, 4, 1));
        assertThrows(IllegalArgumentException.class, () -> TsvCopy.region(0, 0, 0, 1, 4, 1));
        assertThrows(IllegalArgumentException.class, () -> TsvCopy.region(0, 0, 1, 0, 4, 1));
        var width = assertThrows(IllegalArgumentException.class, () -> TsvCopy.region(0, 0, 1, 1, 0, 1));
        assertEquals("レコード長は1以上です", width.getMessage());
    }

    @Test
    void copyRegionKeepsTheTsvAndDoesNotEdit() throws Exception {
        byte[] initial = { 0x01, 0x00, (byte) 0xFF, 0x10, 0x20, 0x30 };
        Clipboard clipboard = new Clipboard("test");
        try (var session = new EditSession(ByteSource.of(initial), clipboard)) {
            session.copyRegion(0, 0, 2, 4, 4);
            assertEquals("01\t00\tFF\t10\n20\t30\t\t", text(clipboard));
            assertFalse(session.dirty());
            assertEquals(-1L, session.undo());
            assertArrayEquals(initial, bytes(session));

            session.copyRegion(0, 2, 2, 2, 4);
            assertEquals("FF\t10\n\t", text(clipboard));
            session.overwrite(0, (byte) 0xab);
            session.copyRegion(0, 0, 1, 1, 4);
            assertEquals("AB", text(clipboard));
            assertTrue(session.dirty());
            assertEquals(0L, session.undo());
            assertEquals(0x01, session.get(0));
            assertEquals(-1L, session.undo());
            assertFalse(session.dirty());
        }
    }

    private static String text(Clipboard clipboard) throws Exception {
        return (String) clipboard.getData(DataFlavor.stringFlavor);
    }

    private static byte[] bytes(EditSession session) {
        var out = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < out.length; i++)
            out[i] = session.get(i);
        return out;
    }
}
