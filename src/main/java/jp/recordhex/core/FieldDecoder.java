package jp.recordhex.core;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;

final class FieldDecoder {
    private FieldDecoder() {}

    /** Returns null when any byte in the field fails strict decoding. */
    static String text(CharsetDecoder decoder, byte[] record, LayoutField field) {
        try {
            return decoder.decode(ByteBuffer.wrap(record, field.start(), field.length())).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** Returns null for an invalid digit, padding nibble, or sign. */
    static String packed(byte[] record, LayoutField field) {
        int digits = field.digits();
        int padding = 1 - digits % 2;
        int sign = packedSign(record, field, padding);
        if (sign < 0) return null;

        StringBuilder value = new StringBuilder(digits + 3);
        if (sign == 0xD) value.append('-');
        int point = digits - field.scale();
        if (point == 0) value.append('0');
        for (int i = 0; i < digits; i++) {
            int digit = nibble(record, field.start(), i + padding);
            if (digit > 9) return null;
            if (i == point) value.append('.');
            value.append((char) ('0' + digit));
        }
        return value.toString();
    }

    private static int packedSign(byte[] record, LayoutField field, int padding) {
        if (padding == 1 && nibble(record, field.start(), 0) != 0) return -1;
        int sign = nibble(record, field.start(), field.digits() + padding);
        return switch (sign) {
            case 0xC, 0xD, 0xF -> sign;
            default -> -1;
        };
    }

    private static int nibble(byte[] record, int start, int index) {
        int value = record[start + index / 2];
        return (index % 2 == 0 ? value >>> 4 : value) & 0xF;
    }
}
