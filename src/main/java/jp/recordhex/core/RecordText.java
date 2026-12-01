package jp.recordhex.core;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.util.Arrays;
import java.util.Objects;

/**
 * Decodes one record for the character row and encodes one IME commit.
 * <p>
 * A successful character is stored on its first byte. Later bytes of that character are blank.
 * Bytes that do not form a character each use U+FFFD, so a truncated sequence stays visible in
 * every column it occupies. Callers pass one record at a time; bytes on the next row are a
 * separate decode and are not joined across the record width.
 */
public final class RecordText {
    /** UTF-8 needs 4 bytes; MS932 needs 2. A longer probe is reported malformed by either charset. */
    private static final int MAX_UNIT = 4;
    private static final String REPLACEMENT = "\uFFFD";

    private RecordText() {}

    public static String[] preview(byte[] record, Charset charset) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(charset, "charset");
        String[] cells = new String[record.length];
        Arrays.fill(cells, "");
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        int i = 0;
        while (i < record.length) {
            int limit = Math.min(record.length - i, MAX_UNIT);
            String text = null;
            int consumed = 0;
            int bad = 0;
            for (int take = 1; take <= limit; take++) {
                decoder.reset();
                ByteBuffer in = ByteBuffer.wrap(record, i, take);
                int start = in.position();
                CharBuffer out = CharBuffer.allocate(2);
                CoderResult result = decoder.decode(in, out, true);
                if (result.isUnderflow()) result = decoder.flush(out);
                int used = in.position() - start;
                if (result.isUnderflow() && used == take && out.position() > 0) {
                    out.flip();
                    text = out.toString();
                    consumed = take;
                    break;
                }
                if (result.isMalformed() || result.isUnmappable()) {
                    int length = Math.max(result.length(), 1);
                    if (length < take || take == limit) {
                        bad = Math.min(length, record.length - i);
                        break;
                    }
                }
            }
            if (text != null) {
                cells[i] = text;
                i += consumed;
            } else {
                int length = Math.max(bad, 1);
                for (int k = 0; k < length; k++) cells[i + k] = REPLACEMENT;
                i += length;
            }
        }
        return cells;
    }

    /**
     * Encodes {@code text} with {@code charset}. Returns null when any character cannot be encoded,
     * so the caller can reject the whole commit.
     */
    public static byte[] encode(String text, Charset charset) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(charset, "charset");
        CharsetEncoder encoder = charset.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            ByteBuffer encoded = encoder.encode(CharBuffer.wrap(text));
            byte[] bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            return null;
        }
    }
}
