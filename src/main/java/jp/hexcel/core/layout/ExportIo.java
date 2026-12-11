package jp.hexcel.core.layout;

import java.io.IOException;
import java.nio.file.Path;
import jp.hexcel.core.AtomicFiles;

/** Allows export tests to fail the atomic replacement independently of writing. */
class ExportIo {
    static final ExportIo STANDARD = new ExportIo();

    void preservePermissions(Path temp, Path destination, Path original) throws IOException {
        AtomicFiles.preservePermissions(temp, destination, original);
    }

    void replace(Path temp, Path target) throws IOException {
        AtomicFiles.replace(temp, target);
    }
}
