package jp.hexcel.core;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

/** File operations shared by document saves and layout exports. */
public final class AtomicFiles {
    private AtomicFiles() {}

    /**
     * The saved file inherits the original file's mode.
     * With no original file, an existing destination keeps its mode so the temp file's
     * default owner-only mode does not replace it.
     */
    public static void preservePermissions(Path temp, Path destination, Path original) throws IOException {
        var view = Files.getFileAttributeView(temp, PosixFileAttributeView.class);
        if (view == null) return;
        Set<PosixFilePermission> mode = posixMode(original);
        if (mode == null) mode = posixMode(destination);
        if (mode == null) return;
        view.setPermissions(mode);
    }

    private static Set<PosixFilePermission> posixMode(Path path) throws IOException {
        if (path == null) return null;
        if (Files.getFileAttributeView(path, PosixFileAttributeView.class) == null) return null;
        try {
            return Files.getPosixFilePermissions(path);
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    /**
     * Moves {@code temp} onto {@code target}. Both paths are in one directory, which is what makes
     * the move atomic on the platforms that can replace an existing file that way.
     * A platform that cannot do that leaves {@code target} untouched.
     */
    public static void replace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException | FileAlreadyExistsException e) {
            throw new AtomicReplaceException(e);
        }
    }
}
