package jp.recordhex.core;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Finds the next byte sequence that fits inside one record.
 * <p>
 * Callers keep a single resume index and one current hit. This type never builds the list of
 * every match, so a long run of identical bytes stays a scan instead of an array of positions.
 * A hit has to start and end in the same record; bytes that would continue on the next row are
 * not a match. Hex text is an even number of digits with ASCII spaces, tabs, and line breaks
 * ignored. Any other character, or an odd number of digits, is not a needle.
 */
public final class RecordSearch {
    private RecordSearch() {}

    public enum Status { FOUND, MORE, DONE, CANCELLED }

    /** {@code resume} is the next index to pass as {@code from}. {@code match} is set only for {@link Status#FOUND}. */
    public record Step(Status status, long match, long resume) {}

    /** Hex digits only, after ASCII whitespace is removed. Returns null when the text is not whole bytes. */
    public static byte[] parseHex(String text) {
        if (text == null) return null;
        int digits = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (whitespace(c)) continue;
            if (hex(c) < 0) return null;
            digits++;
        }
        if (digits == 0 || (digits & 1) == 1) return null;
        byte[] out = new byte[digits / 2];
        int high = -1;
        int at = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (whitespace(c)) continue;
            int digit = hex(c);
            if (high < 0) high = digit;
            else {
                out[at++] = (byte) ((high << 4) | digit);
                high = -1;
            }
        }
        return out;
    }

    public static boolean startsAt(EditSession session, int width, byte[] needle, long start) {
        if (session == null || needle == null || width < 1 || needle.length == 0 || needle.length > width) return false;
        if (!canStart(session.size(), width, needle.length, start)) return false;
        return matches(session, needle, start);
    }

    /**
     * Scans {@code [from, end)} for at most {@code budget} candidate positions.
     * {@code beforeFound} runs after a match is known and before it is returned, so the caller can
     * invalidate the session and make {@code stop} reject that hit.
     */
    public static Step forward(EditSession session, int width, byte[] needle, long from, long end,
                               int budget, Runnable beforeFound, BooleanSupplier stop) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(needle, "needle");
        Objects.requireNonNull(stop, "stop");
        if (width < 1 || budget < 1) throw new IllegalArgumentException();
        long size = session.size();
        if (end > size) end = size;
        if (from < 0) from = 0;
        if (needle.length == 0 || needle.length > width || from >= end) return new Step(Status.DONE, -1, from);
        long i = from;
        int seen = 0;
        while (i < end) {
            if (stop.getAsBoolean()) return new Step(Status.CANCELLED, -1, i);
            if (canStart(size, width, needle.length, i)) {
                if (matches(session, needle, i)) {
                    if (beforeFound != null) beforeFound.run();
                    if (stop.getAsBoolean()) return new Step(Status.CANCELLED, -1, i);
                    return new Step(Status.FOUND, i, i);
                }
                i++;
            } else {
                long next = nextRow(i, width);
                if (next < 0) return new Step(Status.DONE, -1, end);
                i = next;
            }
            if (++seen >= budget && i < end) return new Step(Status.MORE, -1, i);
        }
        return new Step(Status.DONE, -1, end);
    }

    /** Scans downward through {@code [low, from]}. {@code low} is inclusive. */
    public static Step backward(EditSession session, int width, byte[] needle, long from, long low,
                                int budget, Runnable beforeFound, BooleanSupplier stop) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(needle, "needle");
        Objects.requireNonNull(stop, "stop");
        if (width < 1 || budget < 1) throw new IllegalArgumentException();
        long size = session.size();
        if (size == 0 || needle.length == 0 || needle.length > width) return new Step(Status.DONE, -1, from);
        if (from >= size) from = size - 1;
        if (from < low) return new Step(Status.DONE, -1, from);
        long i = from;
        int seen = 0;
        while (i >= low) {
            if (stop.getAsBoolean()) return new Step(Status.CANCELLED, -1, i);
            if (canStart(size, width, needle.length, i)) {
                if (matches(session, needle, i)) {
                    if (beforeFound != null) beforeFound.run();
                    if (stop.getAsBoolean()) return new Step(Status.CANCELLED, -1, i);
                    return new Step(Status.FOUND, i, i);
                }
                i--;
            } else {
                i = previousCandidate(size, width, needle.length, i);
            }
            if (i < low) return new Step(Status.DONE, -1, i);
            if (++seen >= budget) return new Step(Status.MORE, -1, i);
        }
        return new Step(Status.DONE, -1, i);
    }

    private static boolean canStart(long size, int width, int needle, long index) {
        if (index < 0 || index >= size) return false;
        long rowStart = index - index % width;
        long room = Math.min(width, size - rowStart);
        return needle <= room - (index - rowStart);
    }

    private static boolean matches(EditSession session, byte[] needle, long start) {
        for (int i = 0; i < needle.length; i++) {
            if (session.get(start + i) != needle[i]) return false;
        }
        return true;
    }

    /** Start of the next record, or -1 when the index cannot move forward. */
    private static long nextRow(long index, int width) {
        long rowStart = index - index % width;
        try {
            return Math.addExact(rowStart, width);
        } catch (ArithmeticException e) {
            return -1;
        }
    }

    /** The next earlier index that might start a match, always strictly below {@code index}. */
    private static long previousCandidate(long size, int width, int needle, long index) {
        long rowStart = index - index % width;
        long room = rowStart >= size ? 0 : Math.min(width, size - rowStart);
        long last = rowStart + room - needle;
        long next = last < index && last >= rowStart ? last : (rowStart == 0 ? -1 : rowStart - needle);
        return next < index ? next : index - 1;
    }

    private static boolean whitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }
}
