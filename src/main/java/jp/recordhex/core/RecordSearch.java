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
 * <p>
 * Both directions share one scan. {@link Direction#FORWARD} walks {@code [start, bound)} with
 * {@code bound} exclusive; {@link Direction#BACKWARD} walks {@code [bound, start]} with
 * {@code bound} inclusive. Each public method only clamps its arguments into a {@link Range} and
 * rejects an unscannable query; see {@link #forward} and {@link #backward} for the exact ranges.
 */
public final class RecordSearch {
    private RecordSearch() {}

    public enum Status { FOUND, MORE, DONE, CANCELLED }

    /** {@code resume} is the next index to pass as {@code from}. {@code match} is set only for {@link Status#FOUND}. */
    public record Step(Status status, long match, long resume) {}

    /** Travel direction. Forward scans increasing index; backward scans decreasing index. */
    private enum Direction { FORWARD, BACKWARD }

    /**
     * The scanned interval. {@link Direction#FORWARD}: {@code [start, bound)} (bound exclusive,
     * clamped to the session size). {@link Direction#BACKWARD}: {@code [bound, start]} (bound
     * inclusive, i.e. {@code low}). {@link #start} is where scanning begins.
     */
    private record Range(long start, long bound, Direction direction) {
        /** Whether {@code i} is still inside the scanned interval. */
        boolean inRange(long i) {
            return direction == Direction.FORWARD ? i < bound : i >= bound;
        }

        /** {@code resume} for {@link Status#DONE}: forward reports {@code bound}; backward reports {@code i}. */
        long doneResume(long i) {
            return direction == Direction.FORWARD ? bound : i;
        }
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
     * Scans {@code [from, end)} for at most {@code budget} candidate positions. {@code from} is
     * clamped up to {@code 0}; {@code end} is clamped down to the session size. A hit is rejected,
     * not a scan range, when the needle is empty, longer than {@code width}, or {@code from >= end}
     * (after clamping): {@link Status#DONE} then reports {@code from}.
     * {@code beforeFound} runs after a match is known and before it is returned, so the caller can
     * invalidate the session and make {@code stop} reject that hit.
     */
    public static Step forward(EditSession session, int width, byte[] needle, long from, long end,
                               int budget, Runnable beforeFound, BooleanSupplier stop) {
        requireValid(session, width, needle, budget, stop);
        long size = session.size();
        long start = Math.max(from, 0L);                 // scan range [start, bound)
        long bound = Math.min(end, size);                // exclusive upper bound
        if (needle.length == 0 || needle.length > width || start >= bound) return new Step(Status.DONE, -1, start);
        return scan(session, width, needle, new Range(start, bound, Direction.FORWARD), budget, beforeFound, stop);
    }

    /**
     * Scans downward through {@code [low, from]}; {@code low} is inclusive. {@code from} is clamped
     * down to {@code size - 1}. A hit is rejected, not a scan range, when the session is empty, the
     * needle is empty, or the needle is longer than {@code width}: {@link Status#DONE} then reports
     * the original {@code from}. When {@code from < low} after clamping, {@link Status#DONE} reports
     * the clamped {@code from}. {@code beforeFound} runs after a match is known and before it is
     * returned, so the caller can invalidate the session and make {@code stop} reject that hit.
     */
    public static Step backward(EditSession session, int width, byte[] needle, long from, long low,
                                int budget, Runnable beforeFound, BooleanSupplier stop) {
        requireValid(session, width, needle, budget, stop);
        long size = session.size();
        if (size == 0 || needle.length == 0 || needle.length > width) return new Step(Status.DONE, -1, from);
        long start = Math.min(from, size - 1);           // scan range [bound, start], bound=low inclusive
        if (start < low) return new Step(Status.DONE, -1, start);
        return scan(session, width, needle, new Range(start, low, Direction.BACKWARD), budget, beforeFound, stop);
    }

    /**
     * One scan shared by both directions. Per candidate index, in order: {@link #aborted stop
     * check}, {@link #canStart boundary check}, {@link #tryHit match + beforeFound + stop recheck};
     * then {@link #advance}; then the range boundary; then the {@code budget} check. The shared
     * {@link Status#CANCELLED} path never returns a stale match.
     */
    private static Step scan(EditSession session, int width, byte[] needle, Range range,
                             int budget, Runnable beforeFound, BooleanSupplier stop) {
        long size = session.size();
        long i = range.start();
        int seen = 0;
        while (range.inRange(i)) {
            Step cancelled = aborted(stop, i);
            if (cancelled != null) return cancelled;
            boolean canStart = canStart(size, width, needle.length, i);
            Step hit = canStart ? tryHit(session, needle, i, beforeFound, stop) : null;
            if (hit != null) return hit;
            i = advance(i, size, width, needle.length, range, canStart);
            if (!range.inRange(i)) return new Step(Status.DONE, -1, range.doneResume(i));
            if (++seen >= budget) return new Step(Status.MORE, -1, i);
        }
        return new Step(Status.DONE, -1, range.doneResume(i));
    }

    /** One candidate position: match, run {@code beforeFound}, then re-check {@code stop}. Null means keep scanning. */
    private static Step tryHit(EditSession session, byte[] needle, long i, Runnable beforeFound, BooleanSupplier stop) {
        if (!matches(session, needle, i)) return null;
        if (beforeFound != null) beforeFound.run();
        Step cancelled = aborted(stop, i);
        return cancelled != null ? cancelled : new Step(Status.FOUND, i, i);
    }

    /**
     * The common abort check for both directions: when {@code stop} fires, no scan result — not
     * even a match just confirmed — is returned; {@code resume} keeps the current index.
     */
    private static Step aborted(BooleanSupplier stop, long resume) {
        return stop.getAsBoolean() ? new Step(Status.CANCELLED, -1, resume) : null;
    }

    /** Next index inside {@code range}, or just past {@code bound} so the scan ends. */
    private static long advance(long i, long size, int width, int needle, Range range, boolean canStart) {
        if (range.direction() == Direction.FORWARD) {
            if (canStart) return i + 1;                  // forward: past {@code i}; bound check ends scan
            long next = nextRow(i, width);
            return next < 0 ? range.bound() : next;      // overflow → past bound
        }
        return canStart ? i - 1 : previousCandidate(size, width, needle, i); // backward: toward bound=low
    }

    private static void requireValid(EditSession session, int width, byte[] needle, int budget, BooleanSupplier stop) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(needle, "needle");
        Objects.requireNonNull(stop, "stop");
        if (width < 1 || budget < 1) throw new IllegalArgumentException();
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
