package jp.recordhex.core;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import jp.recordhex.core.RecordText.ByteRole;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordTextTest {
    private final Charset ms932 = Charset.forName("MS932");

    @Test
    void ms932HiraganaUsesTheLeadByteAndStopsAtTheRecord() {
        assertPreview(new byte[] { (byte) 0x82, (byte) 0xA0 }, ms932,
                new String[] { "あ", "" }, new ByteRole[] { ByteRole.LEAD, ByteRole.CONTINUATION });
        assertPreview(new byte[] { (byte) 0x82 }, ms932,
                new String[] { "\uFFFD" }, new ByteRole[] { ByteRole.INVALID });
        assertPreview(new byte[] { (byte) 0xA0 }, ms932,
                new String[] { "\uFFFD" }, new ByteRole[] { ByteRole.INVALID });
        assertPreview(new byte[] { (byte) 0x82, 0x20 }, ms932,
                new String[] { "\uFFFD", " " }, new ByteRole[] { ByteRole.INVALID, ByteRole.LEAD });
        assertPreview(new byte[] { 0x00, 0x41 }, ms932,
                new String[] { "\u0000", "A" }, new ByteRole[] { ByteRole.LEAD, ByteRole.LEAD });
        assertPreview(new byte[] { (byte) 0xA1 }, ms932,
                new String[] { "\uFF61" }, new ByteRole[] { ByteRole.LEAD });
    }

    @Test
    void utf8FourByteCharacterAndIsolatedByte() {
        byte[] ext = { (byte) 0xF0, (byte) 0xA0, (byte) 0xAE, (byte) 0xB7 };
        String character = new String(Character.toChars(0x20BB7));
        assertPreview(ext, StandardCharsets.UTF_8,
                new String[] { character, "", "", "" },
                new ByteRole[] { ByteRole.LEAD, ByteRole.CONTINUATION, ByteRole.CONTINUATION, ByteRole.CONTINUATION });
        assertPreview(new byte[] { (byte) 0xF0, (byte) 0xA0, (byte) 0xAE }, StandardCharsets.UTF_8,
                new String[] { "\uFFFD", "\uFFFD", "\uFFFD" },
                new ByteRole[] { ByteRole.INVALID, ByteRole.INVALID, ByteRole.INVALID });
        assertPreview(new byte[] { 0x41, (byte) 0x80, 0x42 }, StandardCharsets.UTF_8,
                new String[] { "A", "\uFFFD", "B" },
                new ByteRole[] { ByteRole.LEAD, ByteRole.INVALID, ByteRole.LEAD });
        assertPreview(new byte[] { (byte) 0xE3, (byte) 0x81, (byte) 0x82 }, StandardCharsets.UTF_8,
                new String[] { "あ", "", "" },
                new ByteRole[] { ByteRole.LEAD, ByteRole.CONTINUATION, ByteRole.CONTINUATION });
    }

    @Test
    void utf8ReplacementCharacterIsALeadWhileAnIllegalByteIsInvalid() {
        assertPreview(new byte[] { (byte) 0xEF, (byte) 0xBF, (byte) 0xBD }, StandardCharsets.UTF_8,
                new String[] { "\uFFFD", "", "" },
                new ByteRole[] { ByteRole.LEAD, ByteRole.CONTINUATION, ByteRole.CONTINUATION });
        assertPreview(new byte[] { (byte) 0xFF }, StandardCharsets.UTF_8,
                new String[] { "\uFFFD" }, new ByteRole[] { ByteRole.INVALID });
    }

    @Test
    void emptyRecordHasNoCells() {
        assertPreview(new byte[0], ms932, new String[0], new ByteRole[0]);
        assertPreview(new byte[0], StandardCharsets.UTF_8, new String[0], new ByteRole[0]);
    }

    @Test
    void encodeRejectsTheWholeStringWhenAnyCharacterDoesNotFit() {
        assertArrayEquals(new byte[] { (byte) 0x82, (byte) 0xA0 }, RecordText.encode("あ", ms932));
        assertArrayEquals(new byte[] { (byte) 0xF0, (byte) 0xA0, (byte) 0xAE, (byte) 0xB7 },
                RecordText.encode(new String(Character.toChars(0x20BB7)), StandardCharsets.UTF_8));
        assertNull(RecordText.encode(new String(Character.toChars(0x1F600)), ms932));
        assertNull(RecordText.encode("あ" + new String(Character.toChars(0x1F600)), ms932));
        assertArrayEquals(new byte[0], RecordText.encode("", ms932));
    }

    private static void assertPreview(byte[] record, Charset charset, String[] cells, ByteRole[] roles) {
        assertArrayEquals(cells, RecordText.preview(record, charset));
        assertArrayEquals(roles, RecordText.byteRoles(record, charset));
        for (int i = 0; i < roles.length; i++) {
            switch (roles[i]) {
            case LEAD -> assertFalse(cells[i].isEmpty());
            case CONTINUATION -> {
                assertEquals("", cells[i]);
                assertTrue(i > 0 && roles[i - 1] != ByteRole.INVALID);
            }
            case INVALID -> assertEquals("\uFFFD", cells[i]);
            }
        }
    }
}
