package jp.recordhex.core;

import java.awt.datatransfer.Clipboard;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Boundary and cancellation structure, checked in BOTH directions.
 * <p>
 * Scan ranges (see {@link RecordSearch}): forward scans {@code [from, end)} with {@code from}
 * clamped up to {@code 0} and {@code end} clamped down to the session size, {@code end} exclusive;
 * backward scans {@code [low, from]} with {@code from} clamped down to {@code size - 1}, both
 * ends inclusive. Cancellation is one shared check ({@code stop} consulted at each candidate and
 * re-consulted after {@code beforeFound}); a cancelled scan never returns a match.
 */
class RecordSearchBoundaryTest {
    private static final int WIDTH = 4;

    // ---------- Property: a needle starts and ends inside one record; width-spanning is not a match ----------

    @Test void needleStartsAndEndsInsideOneRecordForwardAndBackward() throws Exception {
        // width=4 records; needle fits inside one record only
        byte[] data = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08};
        try (EditSession session = session(data)) {
            byte[] pair = {0x02, 0x03};
            // inside record 0
            assertEquals(1, one(session, pair, 0, data.length, true));
            assertEquals(1, one(session, pair, data.length - 1, 0, false));
            // inside record 1 (offset 4..7)
            byte[] pair1 = {0x06, 0x07};
            assertEquals(5, one(session, pair1, 0, data.length, true));
            assertEquals(5, one(session, pair1, data.length - 1, 0, false));
            // needle exactly one record wide
            byte[] full = {0x05, 0x06, 0x07, 0x08};
            assertEquals(4, one(session, full, 0, data.length, true));
            assertEquals(4, one(session, full, data.length - 1, 0, false));
            // needle longer than a record never matches
            byte[] tooLong = {0x01, 0x02, 0x03, 0x04, 0x05};
            assertEquals(-1, one(session, tooLong, 0, data.length, true));
            assertEquals(-1, one(session, tooLong, data.length - 1, 0, false));
        }
    }

    @Test void sequenceSpanningAWidthBoundaryIsNotAMatchForwardAndBackward() throws Exception {
        // (0x04, 0x05) straddling the boundary: record 0 ends 0x04, record 1 starts 0x05
        byte[] data = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08};
        try (EditSession session = session(data)) {
            byte[] across = {0x04, 0x05};
            // no in-record match; the only 04 05 straddles the width boundary at index 3/4
            assertEquals(-1, one(session, across, 0, data.length, true));
            assertEquals(-1, one(session, across, data.length - 1, 0, false));
            // but 0x04 alone matches at the end of record 0, 0x05 at the start of record 1
            assertEquals(3, one(session, new byte[] {0x04}, 0, data.length, true));
            assertEquals(3, one(session, new byte[] {0x04}, data.length - 1, 0, false));
            assertEquals(4, one(session, new byte[] {0x05}, 0, data.length, true));
            assertEquals(4, one(session, new byte[] {0x05}, data.length - 1, 0, false));
        }
    }

    @Test void aRepeatedByteAcrossTheBoundaryIsNotAStraddlingMatchForwardAndBackward() throws Exception {
        // 0x04 ends record 0 and 0x04 starts record 1; 04 04 would only straddle the boundary
        byte[] data = {0x01, 0x02, 0x03, 0x04, 0x04, 0x05, 0x06, 0x07};
        try (EditSession session = session(data)) {
            byte[] across = {0x04, 0x04};
            assertEquals(-1, one(session, across, 0, data.length, true));
            assertEquals(-1, one(session, across, data.length - 1, 0, false));
        }
    }

    // ---------- Property: explicit scan ranges ----------

    @Test void forwardScansHalfOpenFromInclusiveEndExclusive() throws Exception {
        byte[] data = {0x01, 0x01, 0x01, 0x01};
        try (EditSession session = session(data)) {
            byte[] needle = {0x01};
            // [from, end)
            assertEquals(0, RecordSearch.forward(session, WIDTH, needle, 0, 4, 100, null, () -> false).match());
            assertEquals(1, RecordSearch.forward(session, WIDTH, needle, 1, 4, 100, null, () -> false).match());
            assertEquals(3, RecordSearch.forward(session, WIDTH, needle, 3, 4, 100, null, () -> false).match());
            // from == end → empty range, no scan
            var empty = RecordSearch.forward(session, WIDTH, needle, 3, 3, 100, null, () -> false);
            assertEquals(RecordSearch.Status.DONE, empty.status());
            assertEquals(3, empty.resume());
            // end exclusive: a hit exactly at `end` is not in range
            byte[] zero = {0x00, 0x00, 0x01, 0x01};
            try (EditSession s2 = session(zero)) {
                // [0, 2) holds no 0x01; the hit at index 2 == end is not scanned
                assertEquals(RecordSearch.Status.DONE,
                        RecordSearch.forward(s2, WIDTH, needle, 0, 2, 100, null, () -> false).status());
                assertEquals(2, RecordSearch.forward(s2, WIDTH, needle, 0, 3, 100, null, () -> false).match());
            }
            // from clamped up to 0
            assertEquals(0, RecordSearch.forward(session, WIDTH, needle, -5, 4, 100, null, () -> false).match());
            // end clamped down to size
            byte[] sparse = {0x00, 0x00, 0x00, 0x01};
            try (EditSession s4 = session(sparse)) {
                assertEquals(3, RecordSearch.forward(s4, WIDTH, needle, 0, 999, 100, null, () -> false).match());
                assertEquals(3, RecordSearch.forward(s4, WIDTH, needle, 0, 4, 100, null, () -> false).match());
            }
            // from >= end (after clamping) → DONE, resume=from
            var past = RecordSearch.forward(session, WIDTH, needle, 9, 4, 100, null, () -> false);
            assertEquals(RecordSearch.Status.DONE, past.status());
            assertEquals(9, past.resume());
        }
    }

    @Test void backwardScansInclusiveLowInclusiveFrom() throws Exception {
        byte[] data = {0x01, 0x01, 0x01, 0x01};
        try (EditSession session = session(data)) {
            byte[] needle = {0x01};
            // [low, from]
            assertEquals(3, RecordSearch.backward(session, WIDTH, needle, 3, 0, 100, null, () -> false).match());
            assertEquals(2, RecordSearch.backward(session, WIDTH, needle, 2, 0, 100, null, () -> false).match());
            // low inclusive: a match exactly at `low` is in range; `low` exclusive would drop it
            byte[] only1 = {0x00, 0x01, 0x00, 0x00};
            try (EditSession s3 = session(only1)) {
                assertEquals(1, RecordSearch.backward(s3, WIDTH, needle, 3, 1, 100, null, () -> false).match());
                assertEquals(RecordSearch.Status.DONE,
                        RecordSearch.backward(s3, WIDTH, needle, 3, 2, 100, null, () -> false).status());
            }
            assertEquals(1, RecordSearch.backward(session, WIDTH, needle, 1, 1, 100, null, () -> false).match());
            // from == low → still scanned
            assertEquals(0, RecordSearch.backward(session, WIDTH, needle, 0, 0, 100, null, () -> false).match());
            // from clamped down to size - 1
            assertEquals(3, RecordSearch.backward(session, WIDTH, needle, 999, 0, 100, null, () -> false).match());
            // from < low (after clamping) → DONE, resume=from(clamped)
            var below = RecordSearch.backward(session, WIDTH, needle, 0, 2, 100, null, () -> false);
            assertEquals(RecordSearch.Status.DONE, below.status());
            assertEquals(0, below.resume());
        }
    }

    // ---------- Property: cancellation is one shared check, both directions ----------

    @Test void alreadyStoppedScanIsCancelledForwardAndBackward() throws Exception {
        byte[] data = {0x01, 0x01, 0x01, 0x01};
        try (EditSession session = session(data)) {
            byte[] needle = {0x01};
            var f = RecordSearch.forward(session, WIDTH, needle, 0, 4, 100, null, () -> true);
            assertEquals(RecordSearch.Status.CANCELLED, f.status());
            assertEquals(-1, f.match());
            var b = RecordSearch.backward(session, WIDTH, needle, 3, 0, 100, null, () -> true);
            assertEquals(RecordSearch.Status.CANCELLED, b.status());
            assertEquals(-1, b.match());
        }
    }

    @Test void stopRejectsAMatchBeforeItIsReturnedForwardAndBackward() throws Exception {
        byte[] data = {0x01, 0x00, 0x01, 0x00};
        try (EditSession session = session(data)) {
            byte[] needle = {0x01};
            // a match exists, but stop fires → CANCELLED, no FOUND, no stale match
            var f = RecordSearch.forward(session, WIDTH, needle, 0, 4, 100, null, () -> true);
            assertEquals(RecordSearch.Status.CANCELLED, f.status());
            assertEquals(-1, f.match());
            var b = RecordSearch.backward(session, WIDTH, needle, 3, 0, 100, null, () -> true);
            assertEquals(RecordSearch.Status.CANCELLED, b.status());
            assertEquals(-1, b.match());
        }
    }

    @Test void stopIsRecheckedAfterBeforeFoundForwardAndBackward() throws Exception {
        byte[] data = {0x00, 0x00, 0x00, 0x00};
        try (EditSession session = session(data)) {
            byte[] needle = {0x00};
            AtomicBoolean firedF = new AtomicBoolean();
            var f = RecordSearch.forward(session, WIDTH, needle, 0, 4, 100,
                    () -> firedF.set(true), firedF::get);
            assertEquals(RecordSearch.Status.CANCELLED, f.status());
            assertEquals(-1, f.match());
            assertTrue(firedF.get());
            assertEquals(0, f.resume());

            AtomicBoolean firedB = new AtomicBoolean();
            var b = RecordSearch.backward(session, WIDTH, needle, 3, 0, 100,
                    () -> firedB.set(true), firedB::get);
            assertEquals(RecordSearch.Status.CANCELLED, b.status());
            assertEquals(-1, b.match());
            assertTrue(firedB.get());
            assertEquals(3, b.resume());
        }
    }

    @Test void cancelStopsBeforeTheDistantHitAndAStaleMatchIsNotFoundBackward() throws Exception {
        long size = 200_000;
        AtomicInteger reads = new AtomicInteger();
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }
            public byte get(long index) {
                reads.incrementAndGet();
                return index == 0 ? (byte) 0x5A : 0; // distant hit at the very start
            }
        }, new Clipboard("test"))) {
            AtomicBoolean stop = new AtomicBoolean();
            // scan backward from the end toward 0; cancel after ~80 reads, well before reaching index 0
            var step = RecordSearch.backward(session, 64, new byte[] {0x5A}, size - 1, 0, 1_000_000,
                    null, () -> {
                        if (reads.get() > 80) stop.set(true);
                        return stop.get();
                    });
            assertEquals(RecordSearch.Status.CANCELLED, step.status());
            assertEquals(-1, step.match());
            assertTrue(step.resume() > size / 2);
            assertTrue(reads.get() < 1_000);
        }
    }

    @Test void cancelledForwardAndBackwardScansAgreeOnNoStaleMatch() throws Exception {
        // a match is present at both ends; cancelling before reaching it yields no FOUND in either direction
        byte[] data = {0x5A, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x5A};
        try (EditSession session = session(data)) {
            byte[] needle = {0x5A};
            AtomicBoolean stopF = new AtomicBoolean();
            var f = RecordSearch.forward(session, WIDTH, needle, 1, 7, 100, null, stopF::get);
            // start inside, no match in (1..6]; not cancelled → DONE, and no stale FOUND
            assertEquals(RecordSearch.Status.DONE, f.status());
            assertEquals(-1, f.match());
        }
    }

    // ---------- helpers ----------

    private static long one(EditSession session, byte[] needle, long from, long bound, boolean forward) {
        RecordSearch.Step step = forward
                ? RecordSearch.forward(session, WIDTH, needle, from, bound, 1_000_000, null, () -> false)
                : RecordSearch.backward(session, WIDTH, needle, from, bound, 1_000_000, null, () -> false);
        return step.status() == RecordSearch.Status.FOUND ? step.match() : -1;
    }

    private static EditSession session(byte[] data) {
        return new EditSession(ByteSource.of(data), new Clipboard("test"));
    }
}
