package jp.hexcel.core.search;

import java.nio.charset.Charset;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.RecordText;
import jp.hexcel.testing.MemoryClipboard;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecordSearchTest {
    private final Charset ms932 = Charset.forName("MS932");

    @Test
    void hexTextIsWholeBytesAndWhitespaceIsNotADigit() {
        assertArrayEquals(new byte[] { 0x41, 0x42 }, RecordSearch.parseHex("41 42"));
        assertArrayEquals(new byte[] { 0x41, 0x42 }, RecordSearch.parseHex("4142"));
        assertArrayEquals(new byte[] { 0x41, 0x42, 0x43 }, RecordSearch.parseHex("41\t42\n43"));
        assertArrayEquals(new byte[] { (byte) 0xAF, (byte) 0xBE }, RecordSearch.parseHex("A\rf B\te"));
        assertArrayEquals(new byte[] { (byte) 0x0a }, RecordSearch.parseHex("0a"));
        assertArrayEquals(new byte[] { 0x00 }, RecordSearch.parseHex("00"));
        assertNull(RecordSearch.parseHex(""));
        assertNull(RecordSearch.parseHex("  "));
        assertNull(RecordSearch.parseHex("4"));
        assertNull(RecordSearch.parseHex("41 4"));
        assertNull(RecordSearch.parseHex("GG"));
        assertNull(RecordSearch.parseHex("0x41"));
        assertNull(RecordSearch.parseHex("41\f42"));
        assertNull(RecordSearch.parseHex(null));
    }

    @Test
    void forwardSkipConsumesOneBudgetStepAndRespectsTheExclusiveEnd() throws Exception {
        byte[] needle = { 0x41, 0x42 };
        try (EditSession session = session(new byte[] { 0, 0, 0, 0, 0x41, 0x42 })) {
            var done = RecordSearch.forward(session, 4, needle, 3, 4, 1, null, () -> false);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.DONE, -1, 4), done);

            var more = RecordSearch.forward(session, 4, needle, 3, 5, 1, null, () -> false);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.MORE, -1, 4), more);
            var cancelled = RecordSearch.forward(session, 4, needle, more.resume(), 5, 1, null, () -> true);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.CANCELLED, -1, 4), cancelled);
            var found = RecordSearch.forward(session, 4, needle, cancelled.resume(), 5, 1, null, () -> false);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.FOUND, 4, 4), found);
        }
    }

    @Test
    void backwardSkipConsumesOneBudgetStepAndRespectsTheInclusiveLow() throws Exception {
        byte[] needle = { 0x41, 0x42 };
        try (EditSession session = session(new byte[] { 0, 0, 0, 0, 0x41, 0x42 })) {
            var done = RecordSearch.backward(session, 4, needle, 5, 5, 1, null, () -> false);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.DONE, -1, 4), done);

            var more = RecordSearch.backward(session, 4, needle, 5, 4, 1, null, () -> false);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.MORE, -1, 4), more);
            var stop = new AtomicBoolean();
            var cancelled = RecordSearch.backward(session, 4, needle, more.resume(), 4, 1,
                    () -> stop.set(true), stop::get);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.CANCELLED, -1, 4), cancelled);
            var found = RecordSearch.backward(session, 4, needle, cancelled.resume(), 4, 1, null, () -> false);
            assertEquals(new RecordSearch.Step(RecordSearch.Status.FOUND, 4, 4), found);
        }
    }

    @Test
    void matchesStayInsideTheRecordAndBudgetsAgree() throws Exception {
        byte[] data = {
                0x01, 0x02, 0x03, 0x04,
                0x05, 0x06, 0x01, 0x02,
                0x41, 0x41, 0x41, 0x00,
                0x0A, 0x0B
        };
        try (EditSession session = session(data)) {
            byte[] edge = { 0x03, 0x04 };
            byte[] across = { 0x04, 0x05 };
            byte[] pair = { 0x01, 0x02 };
            byte[] overlap = { 0x41, 0x41 };
            byte[] tail = { 0x0A, 0x0B };
            for (int budget : new int[] { 1, 2, 5, 10_000 }) {
                assertEquals(2, locate(session, 4, edge, 0, data.length, budget, true), budget);
                assertEquals(-1, locate(session, 4, across, 0, data.length, budget, true), budget);
                assertEquals(0, locate(session, 4, pair, 0, data.length, budget, true), budget);
                assertEquals(6, locate(session, 4, pair, 1, data.length, budget, true), budget);
                assertEquals(-1, locate(session, 4, pair, 7, data.length, budget, true), budget);
                assertEquals(8, locate(session, 4, overlap, 0, data.length, budget, true), budget);
                assertEquals(9, locate(session, 4, overlap, 9, data.length, budget, true), budget);
                assertEquals(12, locate(session, 4, tail, 0, data.length, budget, true), budget);
                assertEquals(-1, locate(session, 4, new byte[] { 0x0B, 0x0A }, 0, data.length, budget, true), budget);
                assertEquals(-1, locate(session, 4, new byte[] { 1, 2, 3, 4, 5 }, 0, data.length, budget, true),
                        budget);
                assertEquals(-1, locate(session, 1, pair, 0, data.length, budget, true), budget);
                assertEquals(0, locate(session, 4, pair, 5, 0, budget, false), budget);
                assertEquals(6, locate(session, 4, pair, 6, 0, budget, false), budget);
                assertEquals(6, locate(session, 4, pair, 7, 0, budget, false), budget);
                assertEquals(2, locate(session, 4, edge, data.length - 1, 0, budget, false), budget);
                assertEquals(-1, locate(session, 4, across, data.length - 1, 0, budget, false), budget);
                assertEquals(-1, locate(session, 4, new byte[] { 0x05, 0x04 }, data.length - 1, 0, budget, false),
                        budget);
                assertEquals(9, locate(session, 4, overlap, 10, 0, budget, false), budget);
                assertEquals(9, locate(session, 4, overlap, data.length - 1, 0, budget, false), budget);
                assertEquals(12, locate(session, 4, tail, data.length - 1, 0, budget, false), budget);
                assertEquals(-1, locate(session, 4, new byte[] { 0x0B, 0x0A }, data.length - 1, 0, budget, false),
                        budget);
                assertEquals(-1, locate(session, 4, new byte[] { 1, 2, 3, 4, 5 }, data.length - 1, 0, budget, false),
                        budget);
            }
            assertEquals(RecordSearch.Status.DONE, RecordSearch.forward(session, 4, new byte[0], 0, data.length, 4,
                    null, () -> false).status());
        }
    }

    @Test
    void textNeedleUsesTheCharsetAndStopsAtTheRecord() throws Exception {
        byte[] encoded = RecordText.encode("あ", ms932);
        byte[] data = { encoded[0], encoded[1], encoded[0], encoded[1] };
        try (EditSession session = session(data)) {
            assertEquals(0, locate(session, 2, encoded, 0, data.length, 1, true));
            assertEquals(2, locate(session, 2, encoded, 1, data.length, 1, true));
            assertEquals(-1, locate(session, 1, encoded, 0, data.length, 3, true));
            assertEquals(0, locate(session, 3, encoded, 0, data.length, 2, true));
            assertEquals(-1, locate(session, 3, encoded, 2, data.length, 2, true));
            byte[] utf8 = RecordText.encode("あ", java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(-1, locate(session, 4, utf8, 0, data.length, 8, true));
        }
    }

    @Test
    void searchReadsEditsAndRevisionIgnoresAnUnchangedWrite() throws Exception {
        try (EditSession session = session(new byte[] { 0x00, 0x00 })) {
            assertEquals(0, session.revision());
            session.overwrite(1, (byte) 0x00);
            assertEquals(0, session.revision());
            session.overwrite(1, (byte) 0x41);
            assertEquals(1, session.revision());
            assertEquals(1, locate(session, 2, new byte[] { 0x41 }, 0, 2, 4, true));
            assertEquals(0, locate(session, 2, new byte[] { 0x00 }, 0, 2, 4, true));
            assertEquals(-1, locate(session, 2, new byte[] { 0x00 }, 1, 2, 4, true));
            assertEquals(1, session.undo());
            assertEquals(2, session.revision());
            assertEquals(-1, locate(session, 2, new byte[] { 0x41 }, 0, 2, 4, true));
            assertEquals(1, session.redo());
            assertEquals(3, session.revision());
        }
    }

    @Test
    void aFarHitIsReachedInPiecesAndNotAcrossTheRecord() throws Exception {
        long at = 999_900;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return 1_000_000; }

            public byte get(long index) {
                if (index == at - 1 || index == at || index == at + 1) return 0x2A;
                return 0;
            }
        }, new MemoryClipboard())) {
            byte[] needle = { 0x2A, 0x2A };
            assertEquals(at, locate(session, 100, needle, 0, session.size(), 10_000, true));
            assertEquals(at, locate(session, 100, needle, at - 1, session.size(), 1, true));
            assertEquals(-1, locate(session, 100, needle, at - 1, at, 1, true));
            assertEquals(at, locate(session, 100, needle, at + 50, 0, 1, false));
            assertFalse(RecordSearch.startsAt(session, 100, needle, at - 1));
            assertTrue(RecordSearch.startsAt(session, 100, needle, at));
        }
    }

    @Test
    void cancelStopsBeforeTheDistantHitAndAStaleMatchIsNotFound() throws Exception {
        long size = 200_000;
        AtomicInteger reads = new AtomicInteger();
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }

            public byte get(long index) {
                reads.incrementAndGet();
                return index == size - 1 ? (byte) 0x5A : 0;
            }
        }, new MemoryClipboard())) {
            AtomicBoolean stop = new AtomicBoolean();
            var step = RecordSearch.forward(session, 64, new byte[] { 0x5A }, 0, size, 1_000_000,
                    null, () -> {
                        if (reads.get() > 80) stop.set(true);
                        return stop.get();
                    });
            assertEquals(RecordSearch.Status.CANCELLED, step.status());
            assertTrue(step.resume() < size / 2);
            assertTrue(reads.get() < 1_000);

            AtomicBoolean foundHook = new AtomicBoolean();
            var rejected = RecordSearch.forward(session, 8, new byte[] { 0x00 }, 0, 32, 32,
                    () -> foundHook.set(true), foundHook::get);
            assertEquals(RecordSearch.Status.CANCELLED, rejected.status());
            assertEquals(0, rejected.resume());
            assertTrue(foundHook.get());
        }
    }

    @Test
    void repeatedBytesDoNotNeedAStoredHitList() throws Exception {
        int width = 32;
        int size = width * 500;
        try (EditSession session = new EditSession(new ByteSource() {
            public long size() { return size; }

            public byte get(long index) { return 0x11; }
        }, new MemoryClipboard())) {
            byte[] needle = { 0x11 };
            assertEquals(0, locate(session, width, needle, 0, size, 3, true));
            assertEquals(1, locate(session, width, needle, 1, size, 3, true));
            assertEquals(size - 1, locate(session, width, needle, size - 1, size, 3, true));
            assertEquals(size - 1, locate(session, width, needle, size - 1, 0, 3, false));
            assertEquals(size - 2, locate(session, width, needle, size - 2, 0, 3, false));
            var one = RecordSearch.forward(session, width, needle, 40, size, 1, null, () -> false);
            assertEquals(RecordSearch.Status.FOUND, one.status());
            assertEquals(40, one.match());
        }
    }

    private static long locate(EditSession session, int width, byte[] needle, long from, long end,
            int budget, boolean forward) {
        long cursor = from;
        for (int guard = 0; guard < 1_000_000; guard++) {
            RecordSearch.Step step = forward
                    ? RecordSearch.forward(session, width, needle, cursor, end, budget, null, () -> false)
                    : RecordSearch.backward(session, width, needle, cursor, end, budget, null, () -> false);
            if (step.status() == RecordSearch.Status.FOUND) return step.match();
            if (step.status() != RecordSearch.Status.MORE) return -1;
            long resume = step.resume();
            if (forward)
                assertTrue(resume > cursor);
            else
                assertTrue(resume < cursor);
            cursor = resume;
        }
        fail("scan did not finish");
        return -1;
    }

    private static EditSession session(byte[] data) {
        return new EditSession(ByteSource.of(data), new MemoryClipboard());
    }
}
