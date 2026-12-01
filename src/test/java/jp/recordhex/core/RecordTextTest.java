package jp.recordhex.core;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordTextTest {
    private final Charset ms932 = Charset.forName("MS932");

    @Test void ms932HiraganaUsesTheLeadByteAndStopsAtTheRecord() {
        assertArrayEquals(new String[] {"あ", ""}, RecordText.preview(new byte[] {(byte) 0x82, (byte) 0xA0}, ms932));
        assertArrayEquals(new String[] {"\uFFFD"}, RecordText.preview(new byte[] {(byte) 0x82}, ms932));
        assertArrayEquals(new String[] {"\uFFFD"}, RecordText.preview(new byte[] {(byte) 0xA0}, ms932));
        assertArrayEquals(new String[] {"\uFFFD", " "}, RecordText.preview(new byte[] {(byte) 0x82, 0x20}, ms932));
        assertArrayEquals(new String[] {"\u0000", "A"}, RecordText.preview(new byte[] {0x00, 0x41}, ms932));
    }

    @Test void utf8FourByteCharacterAndIsolatedByte() {
        byte[] ext = {(byte) 0xF0, (byte) 0xA0, (byte) 0xAE, (byte) 0xB7};
        String character = new String(Character.toChars(0x20BB7));
        assertArrayEquals(new String[] {character, "", "", ""}, RecordText.preview(ext, StandardCharsets.UTF_8));
        assertArrayEquals(new String[] {"\uFFFD", "\uFFFD", "\uFFFD"},
                RecordText.preview(new byte[] {(byte) 0xF0, (byte) 0xA0, (byte) 0xAE}, StandardCharsets.UTF_8));
        assertArrayEquals(new String[] {"A", "\uFFFD", "B"},
                RecordText.preview(new byte[] {0x41, (byte) 0x80, 0x42}, StandardCharsets.UTF_8));
        assertArrayEquals(new String[] {"あ", "", ""},
                RecordText.preview(new byte[] {(byte) 0xE3, (byte) 0x81, (byte) 0x82}, StandardCharsets.UTF_8));
    }

    @Test void encodeRejectsTheWholeStringWhenAnyCharacterDoesNotFit() {
        assertArrayEquals(new byte[] {(byte) 0x82, (byte) 0xA0}, RecordText.encode("あ", ms932));
        assertArrayEquals(new byte[] {(byte) 0xF0, (byte) 0xA0, (byte) 0xAE, (byte) 0xB7},
                RecordText.encode(new String(Character.toChars(0x20BB7)), StandardCharsets.UTF_8));
        assertNull(RecordText.encode(new String(Character.toChars(0x1F600)), ms932));
        assertNull(RecordText.encode("あ" + new String(Character.toChars(0x1F600)), ms932));
        assertArrayEquals(new byte[0], RecordText.encode("", ms932));
    }
}
