package jp.hexcel.core.edit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import jp.hexcel.core.AtomicReplaceException;

/** Coordinates one atomic save and the channels it uses. The session installs the new baseline. */
final class SessionSave {
    private final SaveIo io;
    private final Path boundPath;
    private final ByteSource previous;
    private boolean closedForRetry;

    SessionSave(SaveIo io, Path boundPath, ByteSource previous) {
        this.io = io;
        this.boundPath = boundPath;
        this.previous = previous;
    }

    /**
     * Returns the file whose bytes were replaced. Before replacement, a failed attempt removes the
     * temp file and asks the session to recover its source if the attempt had to close it.
     */
    Path replace(Path userPath, LogicalBytes bytes, Consumer<Exception> recoverSource) throws IOException {
        if (Files.isDirectory(userPath)) throw new IOException("保存先がディレクトリです");
        Path replaced = Files.isSymbolicLink(userPath) ? userPath.toRealPath() : userPath;
        Path dir = replaced.getParent();
        if (dir == null) throw new IOException("保存先のディレクトリがありません");
        Path temp = Files.createTempFile(dir, ".hexcel-", ".tmp");
        try {
            io.write(temp, bytes);
            io.preservePermissions(temp, replaced, boundPath);
            replaceWithRetry(temp, replaced);
        } catch (IOException | RuntimeException failure) {
            deleteTemp(temp, failure);
            if (closedForRetry) recoverSource.accept(failure);
            throw failure;
        }
        return replaced;
    }

    private void replaceWithRetry(Path temp, Path replaced) throws IOException {
        try {
            io.replace(temp, replaced);
        } catch (AtomicReplaceException unsupported) {
            throw unsupported;
        } catch (IOException failure) {
            if (!overwritesOpenFile(replaced)) throw failure;
            closedForRetry = true;
            previous.close();
            io.replace(temp, replaced);
        }
    }

    private boolean overwritesOpenFile(Path target) {
        if (boundPath == null) return false;
        try {
            return Files.isSameFile(boundPath, target);
        } catch (IOException e) {
            return false;
        }
    }

    private static void deleteTemp(Path temp, Exception failure) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
    }

    /** Replacement has committed. Retry opening the saved file so it can become the baseline. */
    ByteSource openSaved(Path replaced) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return io.open(replaced);
            } catch (IOException e) {
                last = e;
            }
        }
        throw new IOException("保存したファイルを開き直せません", last);
    }

    /** Close the old source after the session has installed the saved baseline. */
    void closePrevious(ByteSource current) {
        if (previous == current) return;
        try {
            previous.close();
        } catch (IOException ignored) {
            // The saved file is already the baseline.
        }
    }
}
