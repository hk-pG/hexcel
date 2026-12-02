package jp.recordhex.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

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
            for (long index = 0; index < size; ) {
                buf.clear();
                int n = (int) Math.min(buf.capacity(), size - index);
                for (int i = 0; i < n; i++) buf.put(bytes.get(index + i));
                buf.flip();
                while (buf.hasRemaining()) {
                    if (channel.write(buf) == 0) throw new IOException("一時ファイルに書き込めません");
                }
                index += n;
            }
            channel.force(true);
        }
    }

    /** Existing destinations keep their mode. A new Save As copy inherits its source mode. */
    void preservePermissions(Path temp, Path target, Path source) throws IOException {
        var view = Files.getFileAttributeView(temp, PosixFileAttributeView.class);
        if (view == null) return;
        Set<PosixFilePermission> mode;
        try {
            mode = Files.getPosixFilePermissions(target);
        } catch (NoSuchFileException missingTarget) {
            if (source == null || Files.getFileAttributeView(source, PosixFileAttributeView.class) == null) return;
            try {
                mode = Files.getPosixFilePermissions(source);
            } catch (NoSuchFileException missingSource) {
                return;
            }
        }
        view.setPermissions(mode);
    }

    /**
     * Moves {@code temp} onto {@code target}. Both paths are in one directory, which is what makes
     * the move atomic on the platforms that can replace an existing file that way.
     * A platform that cannot do that leaves {@code target} untouched.
     */
    void replace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException | FileAlreadyExistsException e) {
            throw new AtomicReplaceException(e);
        }
    }

    /** Opens the file that {@link #replace} just installed. Tests can fail this independently of the move. */
    ByteSource open(Path path) throws IOException {
        return ByteSource.open(path);
    }
}
