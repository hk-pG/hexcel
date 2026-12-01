package jp.recordhex.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Temp files for history that no longer fits in memory.
 * The directory is created on the first store and removed on {@link #close()}.
 */
final class HistorySpill implements AutoCloseable {
    private final Path preferred;
    private Path directory;
    private long nextId;

    HistorySpill(Path preferred) {
        this.preferred = preferred;
    }

    long store(byte[] payload) throws IOException {
        if (directory == null) {
            directory = preferred == null
                    ? Files.createTempDirectory("record-hex-history-")
                    : Files.createDirectories(preferred);
        }
        long id = nextId + 1;
        Files.write(directory.resolve(id + ".bin"), payload);
        nextId = id;
        return id;
    }

    byte[] load(long token) throws IOException {
        if (directory == null) throw new IOException("履歴の一時領域がありません");
        return Files.readAllBytes(directory.resolve(token + ".bin"));
    }

    void delete(long token) throws IOException {
        if (directory == null) return;
        Files.deleteIfExists(directory.resolve(token + ".bin"));
    }

    public void close() throws IOException {
        if (directory == null) return;
        try (Stream<Path> walk = Files.walk(directory)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } finally {
            directory = null;
        }
    }
}
