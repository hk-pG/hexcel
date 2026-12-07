package jp.recordhex.nonfunctional;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.util.Arrays;
import java.util.Locale;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;

/**
 * Isolated child-JVM runner for the large invalid-TSV paste check under a capped heap ({@code -Xmx96m}).
 * Calls {@link EditSession#paste(long, int, int)} with a local {@link Clipboard} and fails on any
 * memory exhaustion or state/history corruption.
 */
final class TsvPasteMemoryRunner {
    static final int TAIL_ROWS = 450_000;
    static final int TAIL_COLUMNS = 4;
    private static final String HEAD_CELL = "GG";
    private static final String TAIL_ROW = "00\t00\t00\t00\n";

    private TsvPasteMemoryRunner() {}

    public static void main(String[] args) throws Exception {
        long totalStart = System.nanoTime();
        String tsv = buildSyntheticTsv();

        byte[] initial = { 0x10, 0x20, 0x30, 0x40 };
        Clipboard clipboard = new Clipboard("nonfunctional-test");

        PasteResult result;
        long pasteNanos;
        try (var session = new EditSession(ByteSource.of(initial), clipboard)) {
            session.overwrite(0, (byte) 0x11);
            session.overwrite(1, (byte) 0x22);
            require(session.undo() == 1L, "initial undo position mismatch");
            long revisionBefore = session.revision();

            clipboard.setContents(new StringSelection(tsv), null);

            long pasteStart = System.nanoTime();
            result = session.paste(0, 0, 4);
            pasteNanos = System.nanoTime() - pasteStart;

            require(result.kind() == PasteResult.Kind.INVALID_CELL, "expected INVALID_CELL but got " + result);
            require(result.row() == 1, "expected row 1 but got " + result.row());
            require(result.column() == 1, "expected column 1 but got " + result.column());
            require(HEAD_CELL.equals(result.value()), "expected GG but got " + result.value());
            require("1行1列の値が不正です: GG".equals(result.message()), "unexpected message: " + result.message());
            require(session.revision() == revisionBefore, "session revision changed on rejected paste");
            require(session.dirty(), "dirty flag was cleared by rejected paste");
            requireBytes(session, new byte[] { 0x11, 0x20, 0x30, 0x40 }, "bytes modified by rejected paste");

            require(session.redo() == 1L, "redo position mismatch after rejected paste");
            requireBytes(session, new byte[] { 0x11, 0x22, 0x30, 0x40 }, "redo bytes mismatch");
            require(session.undo() == 1L, "undo position mismatch after redo");
            requireBytes(session, new byte[] { 0x11, 0x20, 0x30, 0x40 }, "undo bytes mismatch");
            require(session.undo() == 0L, "second undo position mismatch");
            requireBytes(session, initial, "baseline bytes mismatch after full undo");
            require(!session.dirty(), "dirty flag remained true after full undo");
        }

        long totalNanos = System.nanoTime() - totalStart;
        System.out.printf(Locale.ROOT, "max_memory_bytes=%d%n", Runtime.getRuntime().maxMemory());
        System.out.printf(Locale.ROOT, "tail_rows=%d%n", TAIL_ROWS);
        System.out.printf(Locale.ROOT, "tail_columns=%d%n", TAIL_COLUMNS);
        System.out.printf(Locale.ROOT, "input_chars=%d%n", tsv.length());
        System.out.printf(Locale.ROOT, "paste_result=%s%n", result.kind());
        System.out.printf(Locale.ROOT, "error_row=%d%n", result.row());
        System.out.printf(Locale.ROOT, "error_column=%d%n", result.column());
        System.out.printf(Locale.ROOT, "history_preserved=true%n");
        System.out.printf(Locale.ROOT, "paste_ms=%.3f%n", pasteNanos / 1_000_000.0);
        System.out.printf(Locale.ROOT, "total_ms=%.3f%n", totalNanos / 1_000_000.0);
    }

    static String buildSyntheticTsv() {
        int capacity = HEAD_CELL.length() + 1 + TAIL_ROWS * TAIL_ROW.length();
        var sb = new StringBuilder(capacity);
        sb.append(HEAD_CELL).append('\n');
        for (int i = 0; i < TAIL_ROWS; i++) {
            sb.append(TAIL_ROW);
        }
        return sb.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void requireBytes(EditSession session, byte[] expected, String message) {
        if (session.size() != expected.length) {
            throw new AssertionError(message + ": size=" + session.size());
        }
        byte[] actual = new byte[expected.length];
        for (int i = 0; i < expected.length; i++) {
            actual[i] = session.get(i);
        }
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError(message + ": actual=" + Arrays.toString(actual));
        }
    }
}
