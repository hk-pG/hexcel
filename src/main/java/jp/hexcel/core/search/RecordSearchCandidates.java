package jp.hexcel.core.search;

/** Computes where a needle can fit within record boundaries. */
final class RecordSearchCandidates {
    private RecordSearchCandidates() {}

    static boolean canStart(long size, int width, int needle, long index) {
        if (index < 0 || index >= size) return false;
        long rowStart = index - index % width;
        long room = Math.min(width, size - rowStart);
        return needle <= room - (index - rowStart);
    }

    /** Start of the next record. If it overflows, return the exclusive scan bound. */
    static long nextRow(long index, int width, long high) {
        long rowStart = index - index % width;
        try {
            return Math.addExact(rowStart, width);
        } catch (ArithmeticException e) {
            return high;
        }
    }

    /** The next earlier index that might start a match, always strictly below {@code index}. */
    static long previousCandidate(long size, int width, int needle, long index) {
        long rowStart = index - index % width;
        long room = rowStart >= size ? 0 : Math.min(width, size - rowStart);
        long last = rowStart + room - needle;
        long next = last < index && last >= rowStart ? last : (rowStart == 0 ? -1 : rowStart - needle);
        return next < index ? next : index - 1;
    }
}
