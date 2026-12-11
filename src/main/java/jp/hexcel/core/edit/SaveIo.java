package jp.hexcel.core.edit;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import jp.hexcel.core.AtomicFiles;

/**
 * Writes a finished temp file, then replaces the target in one step.
 * Tests substitute a subclass to fail during the write or the replace.
 */
class SaveIo {
    static final SaveIo STANDARD = new SaveIo();

    /** Finishes and flushes {@code temp} before returning. The target is not touched. */
    void write(Path temp, LogicalBytes bytes) throws IOException {
        try (FileChannel channel = FileChannel.open(temp,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buf = ByteBuffer.allocate(64 * 1024);
            long size = bytes.size();
            for (long index = 0; index < size;) {
                buf.clear();
                int n = (int) Math.min(buf.capacity(), size - index);
                for (int i = 0; i < n; i++)
                    buf.put(bytes.get(index + i));
                buf.flip();
                while (buf.hasRemaining()) {
                    if (channel.write(buf) == 0) throw new IOException("一時ファイルに書き込めません");
                }
                index += n;
            }
            channel.force(true);
        }
    }

    void preservePermissions(Path temp, Path destination, Path original) throws IOException {
        AtomicFiles.preservePermissions(temp, destination, original);
    }

    void replace(Path temp, Path target) throws IOException {
        AtomicFiles.replace(temp, target);
    }

    /** Opens the file that {@link #replace} just installed. Tests can fail this independently of the move. */
    ByteSource open(Path path) throws IOException {
        return ByteSource.open(path);
    }
}
