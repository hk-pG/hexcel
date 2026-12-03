package jp.recordhex.testing;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Assumptions;

public final class TestFileLinks {
    private TestFileLinks() {}

    public static void createOrSkip(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException e) {
            Assumptions.abort("Symbolic links are not supported: " + e);
        } catch (FileSystemException e) {
            // Windows can report a missing link-creation privilege as a plain FileSystemException.
            if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")) throw e;
            Assumptions.abort("Could not create a symbolic link in the Windows test directory: " + e);
        }
    }
}
