package jp.hexcel.core.search;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import jp.hexcel.core.edit.EditSession;

/**
 * Finds the next byte sequence that fits inside one record.
 * <p>
 * Callers keep a single resume index and one current hit. This type never builds the list of
 * every match, so a long run of identical bytes stays a scan instead of an array of positions.
 * A hit has to start and end in the same record; bytes that would continue on the next row are
 * not a match.
 */
public final class RecordSearch {
    private RecordSearch() {}

    public enum Status {
        FOUND, MORE, DONE, CANCELLED
    }

    /** {@code resume} is the next index to pass as {@code from}. {@code match} is set only for {@link Status#FOUND}. */
    public record Step(Status status, long match, long resume) {
    }

    /** Parses whole Hex bytes, ignoring spaces, tabs, LF and CR. Returns null for empty or invalid input. */
    public static byte[] parseHex(String text) {
        return HexSearchQuery.parse(text);
    }

    public static boolean startsAt(EditSession session, int width, byte[] needle, long start) {
        if (session == null || needle == null || width < 1 || needle.length == 0 || needle.length > width) return false;
        if (!RecordSearchCandidates.canStart(session.size(), width, needle.length, start)) return false;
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
            boolean starts = RecordSearchCandidates.canStart(size, width, needle.length, index);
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
            long skip(long index, long size, int width, int needle, long high) {
                return RecordSearchCandidates.nextRow(index, width, high);
            }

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
                return RecordSearchCandidates.previousCandidate(size, width, needle, index);
            }

            @Override
            long done(long index, long high) { return index; }
        };

        abstract boolean inside(long index, long low, long high);

        abstract long step(long index);

        abstract long skip(long index, long size, int width, int needle, long high);

        abstract long done(long index, long high);
    }

    private static boolean matches(EditSession session, byte[] needle, long start) {
        for (int i = 0; i < needle.length; i++) {
            if (session.get(start + i) != needle[i]) return false;
        }
        return true;
    }
}
