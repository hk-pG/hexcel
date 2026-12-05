package jp.recordhex.nonfunctional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Runs only with {@code -Pnonfunctional}. Spawns a separate Java 21 JVM with {@code -Xmx96m} to verify
 * that pasting a large TSV with a leading invalid cell rejects at (1, 1) without exhausting memory.
 */
class TsvPasteMemoryCheck {
    private static final String HEAP_LIMIT = "-Xmx96m";
    private static final long TIMEOUT_SECONDS = 60;
    private static final Path REPORT_DIR = Path.of("target", "nonfunctional");
    private static final Path REPORT_FILE = REPORT_DIR.resolve("tsv-paste-memory.txt");
    private static final Path CHILD_LOG_FILE = REPORT_DIR.resolve("tsv-paste-memory-child.log");

    @Test
    void invalidLeadingCellDoesNotExhaust96mHeapAndPreservesHistory() throws Exception {
        assertTrue(Runtime.version().feature() >= 21, "Expected Java 21 or later runtime");
        Files.createDirectories(REPORT_DIR);

        String javaExe = resolveJavaExecutable();
        String classpath = System.getProperty("java.class.path");

        long wallStart = System.nanoTime();
        Process process = new ProcessBuilder(
                        javaExe,
                        HEAP_LIMIT,
                        "-Djava.awt.headless=true",
                        "-cp",
                        classpath,
                        TsvPasteMemoryRunner.class.getName())
                .redirectErrorStream(true)
                .redirectOutput(CHILD_LOG_FILE.toFile())
                .start();

        boolean finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            process.waitFor(5, TimeUnit.SECONDS);
        }
        long wallNanos = System.nanoTime() - wallStart;

        String childOutput = Files.exists(CHILD_LOG_FILE)
                ? Files.readString(CHILD_LOG_FILE, StandardCharsets.UTF_8)
                : "";
        int exitCode = finished ? process.exitValue() : -1;
        Map<String, String> metrics = parseMetrics(childOutput);

        String record = formatRecord(finished, exitCode, wallNanos, metrics, childOutput);
        System.out.print(record);
        Files.writeString(
                REPORT_FILE,
                record + System.lineSeparator(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);

        assertTrue(finished, "Child JVM timed out after " + TIMEOUT_SECONDS + "s:\n" + childOutput);
        assertEquals(0, exitCode, "Child JVM exited abnormally (" + exitCode + "):\n" + childOutput);
        assertEquals("INVALID_CELL", metrics.get("paste_result"), childOutput);
        assertEquals("1", metrics.get("error_row"), childOutput);
        assertEquals("1", metrics.get("error_column"), childOutput);
        assertEquals("true", metrics.get("history_preserved"), childOutput);
    }

    private static String resolveJavaExecutable() throws IOException {
        Path bin = Path.of(System.getProperty("java.home"), "bin");
        Path exe = bin.resolve("java.exe");
        if (Files.isExecutable(exe)) return exe.toString();
        Path plain = bin.resolve("java");
        if (Files.isExecutable(plain)) return plain.toString();
        throw new IOException("Cannot locate java executable under " + bin);
    }

    private static Map<String, String> parseMetrics(String output) {
        var map = new HashMap<String, String>();
        for (String line : output.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                map.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        }
        return map;
    }

    private static String formatRecord(
            boolean finished,
            int exitCode,
            long wallNanos,
            Map<String, String> metrics,
            String childOutput) {
        String os = System.getProperty("os.name")
                + " "
                + System.getProperty("os.version")
                + " ("
                + System.getProperty("os.arch")
                + ")";
        String jdk = System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")";
        String inputSize = metrics.getOrDefault("input_chars", "unknown")
                + " chars (head GG + "
                + TsvPasteMemoryRunner.TAIL_ROWS
                + "x"
                + TsvPasteMemoryRunner.TAIL_COLUMNS
                + ")";
        String status = finished ? "exit=" + exitCode : "timeout";
        return String.format(
                Locale.ROOT,
                "== tsv-paste-memory (%s) ==%n"
                        + "  os: %s%n"
                        + "  jdk: %s%n"
                        + "  heap_limit: %s (maxMemory=%s bytes)%n"
                        + "  input_size: %s%n"
                        + "  status: %s%n"
                        + "  paste_ms: %s%n"
                        + "  child_total_ms: %s%n"
                        + "  wall_ms: %.3f%n"
                        + "  result: %s row=%s col=%s history_preserved=%s%n"
                        + "%s",
                Instant.now(),
                os,
                jdk,
                HEAP_LIMIT,
                metrics.getOrDefault("max_memory_bytes", "unknown"),
                inputSize,
                status,
                metrics.getOrDefault("paste_ms", "unknown"),
                metrics.getOrDefault("total_ms", "unknown"),
                wallNanos / 1_000_000.0,
                metrics.getOrDefault("paste_result", "unknown"),
                metrics.getOrDefault("error_row", "unknown"),
                metrics.getOrDefault("error_column", "unknown"),
                metrics.getOrDefault("history_preserved", "unknown"),
                exitCode == 0 ? "" : "  raw_output:\n" + childOutput);
    }
}
