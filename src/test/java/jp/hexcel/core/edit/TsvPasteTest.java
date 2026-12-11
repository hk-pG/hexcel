package jp.hexcel.core.edit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TsvPasteTest {
    /** Review size: four columns by this many rows after the invalid cell. The characters are not stored. */
    private static final int TAIL_ROWS = 450_000;
    private static final String TAIL_ROW = "00\t00\t00\t00\n";

    @Test
    void invalidCellStopsBeforeLaterRowsAreRead() {
        assertStops("GG\n", 1, 1, "GG");
        assertStops("41\tGG\n", 1, 2, "GG");
        assertStops("41\t42\rGG\n", 2, 1, "GG");
    }

    private static void assertStops(String head, int row, int column, String value) {
        var text = new UnreadTail(head, TAIL_ROWS, TAIL_ROW);
        TsvPaste.Plan plan = TsvPaste.plan(text, 0, 0, 4, 8);
        PasteResult result = plan.result();
        assertEquals(PasteResult.Kind.INVALID_CELL, result.kind());
        assertEquals(row, result.row());
        assertEquals(column, result.column());
        assertEquals(value, result.value());
        assertEquals(0, plan.indexes().length);
        assertEquals(0, plan.values().length);
        assertTrue(text.stoppedAtHead(), text.reads());
    }

    /**
     * A paste whose rows after {@code head} are not materialized. Reading one, or copying the
     * whole text, fails the test. The last two characters stay readable so a single trailing
     * break can be recognized without walking the tail.
     */
    private static final class UnreadTail implements CharSequence {
        private final String head;
        private final int tailRows;
        private final String tailRow;
        private final StringBuilder reads = new StringBuilder();

        private UnreadTail(String head, int tailRows, String tailRow) {
            this.head = head;
            this.tailRows = tailRows;
            this.tailRow = tailRow;
        }

        public int length() {
            return head.length() + tailRows * tailRow.length();
        }

        public char charAt(int index) {
            if (index < head.length()) return head.charAt(index);
            if (index >= length() - 2) return tailRow.charAt((index - head.length()) % tailRow.length());
            reads.append(index).append(' ');
            throw new AssertionError("read past the invalid cell at " + index);
        }

        public CharSequence subSequence(int start, int end) {
            if (end <= head.length()) return head.subSequence(start, end);
            if (start >= length() - 2 && end <= length()) {
                return String.valueOf(new char[] { charAt(start), charAt(end - 1) }).subSequence(0, end - start);
            }
            throw new AssertionError("subSequence past the invalid cell: " + start + ".." + end);
        }

        @Override
        public String toString() {
            throw new AssertionError("materialized the paste");
        }

        private boolean stoppedAtHead() {
            return reads.isEmpty();
        }

        private String reads() {
            return reads.toString();
        }
    }
}
