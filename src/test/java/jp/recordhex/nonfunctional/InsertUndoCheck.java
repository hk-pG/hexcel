package jp.recordhex.nonfunctional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.datatransfer.Clipboard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import org.junit.jupiter.api.Test;

/** Measures unsaved insertion undo with the nonfunctional profile. Timings are diagnostic. */
class InsertUndoCheck {
    private static final int WIDTH = 80;
    private static final int WARMUPS = 3;
    private static final int SAMPLES = 5;

    @Test
    void measureConsecutiveInsertUndo() throws Exception {
        var report = new StringBuilder(String.format(Locale.ROOT,
                "OS: %s %s (%s)%nJDK: %s (%s)%nMax heap: %d bytes%n"
                        + "Width: %d, %d warmups and median of %d runs per case%n",
                System.getProperty("os.name"), System.getProperty("os.version"), System.getProperty("os.arch"),
                System.getProperty("java.runtime.version"), System.getProperty("java.vendor"),
                Runtime.getRuntime().maxMemory(), WIDTH, WARMUPS, SAMPLES));
        for (int count : new int[] { 5_000, 10_000, 20_000 }) {
            record(report, false, 2, 0, count);
            record(report, true, 2, 0, count);
            record(report, false, 2, 2, count);
            record(report, true, 2, 2, count);
        }
        for (int overwrittenRows : new int[] { 0, 50_000 }) {
            record(report, true, 50_000, overwrittenRows, 1_000);
        }
        Path output = Path.of("target", "nonfunctional", "insert-undo.txt");
        Files.createDirectories(output.getParent());
        Files.writeString(output, report);
        System.out.print(report);
    }

    private static void record(StringBuilder report, boolean append, int rows, int overwrittenRows, int count)
            throws Exception {
        for (int i = 0; i < WARMUPS; i++)
            measure(append, rows, overwrittenRows, count);
        long[] samples = new long[SAMPLES];
        for (int i = 0; i < samples.length; i++)
            samples[i] = measure(append, rows, overwrittenRows, count);
        Arrays.sort(samples);
        report.append(String.format(Locale.ROOT, "%s, %d bytes, %d overwrites, %d undos: %.3f ms%n",
                append ? "end" : "after first row", rows * WIDTH, overwrittenRows, count,
                samples[samples.length / 2] / 1_000_000.0));
    }

    private static long measure(boolean append, int rows, int overwrittenRows, int count) throws Exception {
        byte[] initial = new byte[rows * WIDTH];
        try (var session = new EditSession(ByteSource.of(initial), new Clipboard("insert-undo"))) {
            for (int row = 0; row < overwrittenRows; row++)
                session.overwrite((long) row * WIDTH, (byte) 1);
            for (int i = 0; i < count; i++)
                session.insertRecord(append ? rows + i - 1L : 0, WIDTH);
            assertEquals(initial.length + (long) count * WIDTH, session.size());

            long start = System.nanoTime();
            for (int i = 0; i < count; i++)
                session.undo();
            long elapsed = System.nanoTime() - start;

            assertEquals(initial.length, session.size());
            assertEquals(overwrittenRows > 0, session.dirty());
            for (int row = 0; row < rows; row++) {
                long index = (long) row * WIDTH;
                assertEquals(row < overwrittenRows ? 1 : 0, session.get(index));
                assertEquals(row < overwrittenRows, session.changed(index));
            }
            long at = append ? initial.length : WIDTH;
            assertEquals(at, session.redo());
            assertEquals(initial.length + WIDTH, session.size());
            assertEquals(0x20, session.get(at));
            assertTrue(session.changed(at));
            return elapsed;
        }
    }
}
