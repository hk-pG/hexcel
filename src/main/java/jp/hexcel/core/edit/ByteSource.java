package jp.hexcel.core.edit;

import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/** Read-only baseline. Large files are read a block at a time. */
public interface ByteSource extends AutoCloseable {
    long size();

    byte get(long index);

    @Override
    default void close() throws IOException {}

    static ByteSource of(byte[] data) {
        byte[] bytes = data.clone();
        return new ByteSource() {
            public long size() { return bytes.length; }

            public byte get(long index) { return bytes[Math.toIntExact(index)]; }
        };
    }

    static ByteSource open(Path file) throws IOException {
        return new FileBytes(file);
    }
}

final class FileBytes implements ByteSource {
    private final FileChannel channel;
    private final long size;
    private final ByteBuffer block = ByteBuffer.allocate(64 * 1024);
    private long start = -1;

    FileBytes(Path file) throws IOException {
        channel = FileChannel.open(file, StandardOpenOption.READ);
        try {
            size = channel.size();
        } catch (IOException e) {
            channel.close();
            throw e;
        }
    }

    public long size() { return size; }

    public synchronized byte get(long index) {
        Objects.checkIndex(index, size);
        if (start < 0 || index < start || index - start >= block.limit()) {
            long base = index - index % block.capacity();
            block.clear().limit((int) Math.min(block.capacity(), size - base));
            start = -1;
            try {
                while (block.hasRemaining()) {
                    if (channel.read(block, base + block.position()) < 0) throw new EOFException();
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            block.flip();
            start = base;
        }
        return block.get((int) (index - start));
    }

    public void close() throws IOException { channel.close(); }
}
