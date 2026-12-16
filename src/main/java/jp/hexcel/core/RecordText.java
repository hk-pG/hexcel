package jp.hexcel.core;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.util.Objects;

/**
 * Decodes one record for the character row and encodes one IME commit.
 * <p>
 * Each byte is classified before a cell is filled. A decoded character is a lead byte plus
 * continuation bytes: the character is stored on the lead, and each continuation is blank.
 * Bytes that do not form a character are invalid, and each one shows U+FFFD. A sequence cut off
 * by the end of the record is invalid on every byte it occupies. Callers pass one record at a
 * time; bytes on the next row are a separate decode and are not joined across the record width.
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
        CharsetDecoder decoder = reporting(charset);
        int offset = 0;
        while (offset < record.length) {
            Segment segment = Segment.next(decoder, record, offset);
            writeCells(cells, offset, segment);
            offset += segment.length();
        }
        return cells;
    }

    /** Marks only bytes that continue a decoded character, using the same boundaries as preview. */
    public static boolean[] continuationBytes(byte[] record, Charset charset) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(charset, "charset");
        boolean[] continuation = new boolean[record.length];
        CharsetDecoder decoder = reporting(charset);
        for (int offset = 0; offset < record.length;) {
            Segment segment = Segment.next(decoder, record, offset);
            if (segment.text() != null)
                java.util.Arrays.fill(continuation, offset + 1, offset + segment.length(), true);
            offset += segment.length();
        }
        return continuation;
    }

    /**
     * Lead, continuation, or invalid for each byte. {@link #preview} paints the same segments:
     * the lead shows the character, a continuation is blank, and an invalid byte shows U+FFFD.
     */
    static ByteRole[] byteRoles(byte[] record, Charset charset) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(charset, "charset");
        ByteRole[] roles = new ByteRole[record.length];
        CharsetDecoder decoder = reporting(charset);
        int offset = 0;
        while (offset < record.length) {
            Segment segment = Segment.next(decoder, record, offset);
            writeRoles(roles, offset, segment);
            offset += segment.length();
        }
        return roles;
    }

    /** How one byte of a record participates in the character preview. */
    enum ByteRole {
        /** First byte of a decoded character. The cell shows that character. */
        LEAD,
        /** Later byte of that character. The cell is blank. */
        CONTINUATION,
        /** A byte that does not form a character. The cell shows U+FFFD. */
        INVALID
    }

    private static void writeCells(String[] cells, int offset, Segment segment) {
        for (int i = 0; i < segment.length(); i++)
            cells[offset + i] = cellText(segment, i);
    }

    /** Display for one classified byte. The role decides the cell; the segment only supplies the character. */
    private static String cellText(Segment segment, int index) {
        return switch (segment.roleAt(index)) {
        case LEAD -> segment.text();
        case CONTINUATION -> "";
        case INVALID -> REPLACEMENT;
        };
    }

    private static void writeRoles(ByteRole[] roles, int offset, Segment segment) {
        for (int i = 0; i < segment.length(); i++)
            roles[offset + i] = segment.roleAt(i);
    }

    private static CharsetDecoder reporting(Charset charset) {
        return charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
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

    /**
     * One decoded character, or a run of bytes that do not form one.
     * A character names its first byte as the lead and the rest as continuations.
     */
    private sealed interface Segment permits Character, Invalid {
        int length();

        ByteRole roleAt(int index);

        /** Decoded character. Null for an invalid run, which has no lead text. */
        String text();

        /**
         * Shortest prefix that forms one character. A malformed prefix that still covers every
         * probed byte may be a character cut short, so a longer prefix is tried until the record
         * or the longest unit ends. A shorter error is an invalid run; bytes after it are judged again.
         */
        static Segment next(CharsetDecoder decoder, byte[] record, int offset) {
            int remaining = record.length - offset;
            int limit = Math.min(remaining, MAX_UNIT);
            for (int take = 1; take <= limit; take++) {
                Attempt attempt = Attempt.decode(decoder, record, offset, take);
                if (attempt.text() != null) return new Character(attempt.text(), take);
                if (attempt.stopsAt(take, limit)) return new Invalid(attempt.invalidLength(remaining));
            }
            return new Invalid(1);
        }
    }

    private record Character(String text, int length) implements Segment {
        private Character {
            if (text == null || text.isEmpty() || length < 1) throw new IllegalArgumentException();
        }

        public ByteRole roleAt(int index) {
            return index == 0 ? ByteRole.LEAD : ByteRole.CONTINUATION;
        }
    }

    private record Invalid(int length) implements Segment {
        private Invalid {
            if (length < 1) throw new IllegalArgumentException();
        }

        public ByteRole roleAt(int index) {
            return ByteRole.INVALID;
        }

        public String text() {
            return null;
        }
    }

    /** One probe of a prefix. {@code text} is set only when those bytes decode as one character. */
    private record Attempt(String text, int malformedLength) {
        static Attempt decode(CharsetDecoder decoder, byte[] record, int offset, int take) {
            decoder.reset();
            ByteBuffer in = ByteBuffer.wrap(record, offset, take);
            int start = in.position();
            CharBuffer out = CharBuffer.allocate(2);
            CoderResult result = decoder.decode(in, out, true);
            if (result.isUnderflow()) result = decoder.flush(out);
            int used = in.position() - start;
            if (result.isUnderflow() && used == take && out.position() > 0) {
                out.flip();
                return new Attempt(out.toString(), 0);
            }
            if (result.isMalformed() || result.isUnmappable()) {
                return new Attempt(null, Math.max(result.length(), 1));
            }
            return new Attempt(null, 0);
        }

        /** The malformed length is final when it ends inside the probe, or the probe cannot grow. */
        boolean stopsAt(int take, int limit) {
            return malformedLength > 0 && (malformedLength < take || take == limit);
        }

        int invalidLength(int remaining) {
            return Math.min(malformedLength, remaining);
        }
    }
}
