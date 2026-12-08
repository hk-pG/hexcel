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

    public enum Status {
        FOUND, MORE, DONE, CANCELLED
    }

    /** {@code resume} is the next index to pass as {@code from}. {@code match} is set only for {@link Status#FOUND}. */
    public record Step(Status status, long match, long resume) {
    }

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
            if (high < 0)
                high = digit;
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
     * Scans upward through {@code [from, end)} for at most {@code budget} candidate positions.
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
        long limit = Math.min(end, size);
        long start = Math.max(from, 0);
        if (needle.length == 0 || needle.length > width || start >= limit) {
            return new Step(Status.DONE, -1, start);
        }
        return scan(session, width, needle, Direction.FORWARD, 0, limit, start, budget, beforeFound, stop);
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
        long start = Math.min(from, size - 1);
        if (start < low) return new Step(Status.DONE, -1, start);
        return scan(session, width, needle, Direction.BACKWARD, low, start, start, budget, beforeFound, stop);
    }

    /**
     * Walks one direction between an inclusive low bound and an exclusive forward bound.
     * Both directions share the stop check before every candidate, the invalidation hook, and the
     * budget boundary, so an interrupted run cannot apply a match from either walk.
     */
    private static Step scan(EditSession session, int width, byte[] needle, Direction direction,
            long low, long high, long from, int budget,
            Runnable beforeFound, BooleanSupplier stop) {
        long size = session.size();
        long index = from;
        int seen = 0;
        while (direction.inside(index, low, high)) {
            if (stop.getAsBoolean()) return new Step(Status.CANCELLED, -1, index);
            boolean starts = canStart(size, width, needle.length, index);
            if (starts && matches(session, needle, index)) return hit(index, beforeFound, stop);
            index = starts
                    ? direction.step(index)
                    : direction.skip(index, size, width, needle.length, high);
            if (!direction.inside(index, low, high)) {
                return new Step(Status.DONE, -1, direction.done(index, high));
            }
            if (++seen >= budget) return new Step(Status.MORE, -1, index);
        }
        return new Step(Status.DONE, -1, direction.done(index, high));
    }

    /** The caller may invalidate the session here; the second stop check rejects that match. */
    private static Step hit(long index, Runnable beforeFound, BooleanSupplier stop) {
        if (beforeFound != null) beforeFound.run();
        if (stop.getAsBoolean()) return new Step(Status.CANCELLED, -1, index);
        return new Step(Status.FOUND, index, index);
    }

    /** Direction-specific candidate movement. Bounds and shared checks live in {@link #scan}. */
    private enum Direction {
        FORWARD {
            @Override
            boolean inside(long index, long low, long high) { return index < high; }

            @Override
            long step(long index) { return index + 1; }

            @Override
            long skip(long index, long size, int width, int needle, long high) { return nextRow(index, width, high); }

            @Override
            long done(long index, long high) { return high; }
        },
        BACKWARD {
            @Override
            boolean inside(long index, long low, long high) { return index >= low; }

            @Override
            long step(long index) { return index - 1; }

            @Override
            long skip(long index, long size, int width, int needle, long high) {
                return previousCandidate(size, width, needle, index);
            }

            @Override
            long done(long index, long high) { return index; }
        };

        abstract boolean inside(long index, long low, long high);

        abstract long step(long index);

        abstract long skip(long index, long size, int width, int needle, long high);

        abstract long done(long index, long high);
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

    /** Start of the next record. A row start past {@code high} ends the scan at that bound. */
    private static long nextRow(long index, int width, long high) {
        long rowStart = index - index % width;
        try {
            return Math.addExact(rowStart, width);
        } catch (ArithmeticException e) {
            return high;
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
