package jp.hexcel.nonfunctional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.layout.LayoutExport;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.SavedLayout;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Run after test compilation with
 * java -Xmx32m -cp target/classes:target/test-classes jp.hexcel.nonfunctional.LayoutExportMemoryRunner
 * (use ; as the classpath separator on Windows).
 */
public final class LayoutExportMemoryRunner {
    private static final int WIDTH = 32;
    private static final long SIZE = 1_000_000L * WIDTH;

    private LayoutExportMemoryRunner() {}

    public static void main(String[] args) throws Exception {
        var layout = new SavedLayout("synthetic", WIDTH, new TreeMap<>(),
                List.of(new LayoutField("種別", 0, WIDTH, LayoutField.Type.TEXT, 0, 0)));
        var source = new ByteSource() {
            public long size() { return SIZE; }

            public byte get(long index) { return 'A'; }
        };
        Path dir = Files.createTempDirectory("hexcel-export-check-");
        Path output = dir.resolve("test.tsv");
        try {
            long start = System.nanoTime();
            var result = LayoutExport.write(source, layout, UTF_8, output, List.of(),
                    () -> false, (done, total) -> {
                    });
            long bytes = Files.size(output);
            if (!result.equals(new LayoutExport.Result(0, 0, 0)) || bytes <= Runtime.getRuntime().maxMemory()) {
                throw new AssertionError("Expected a clean export larger than the JVM heap");
            }
            System.out.printf("records=%d bytes=%d heap_bytes=%d export_ms=%d%n", SIZE / WIDTH, bytes,
                    Runtime.getRuntime().maxMemory(), (System.nanoTime() - start) / 1_000_000);

            long[] completed = { 0 };
            long[] requestedAt = { 0 };
            try {
                LayoutExport.write(source, layout, UTF_8, output, List.of(), () -> requestedAt[0] != 0,
                        (done, total) -> {
                            completed[0] = done;
                            if (done == 50_000) requestedAt[0] = System.nanoTime();
                        });
                throw new AssertionError("Expected cancellation");
            } catch (CancellationException expected) {
                if (completed[0] != 50_000 || Files.size(output) != bytes) {
                    throw new AssertionError("Cancellation did not stop with the previous output intact");
                }
                try (var files = Files.list(dir)) {
                    if (files.count() != 1) throw new AssertionError("Temporary file remained");
                }
                System.out.printf("cancelled_at_record=%d cancellation_ms=%.3f%n",
                        completed[0], (System.nanoTime() - requestedAt[0]) / 1_000_000.0);
            }
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(dir);
        }
    }
}
