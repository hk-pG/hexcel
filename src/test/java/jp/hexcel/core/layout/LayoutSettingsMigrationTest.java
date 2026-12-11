package jp.hexcel.core.layout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class LayoutSettingsMigrationTest {
    @TempDir
    Path home;

    @Test
    void removesStagingAfterPartialCopyFailure() throws IOException {
        Path legacy = Files.createDirectory(home.resolve(".record-hex-editor"));
        Path original = Files.writeString(legacy.resolve("layouts.properties"), "legacy");

        LayoutStore store = LayoutSettingsMigration.open(home, (source, copy) -> {
            Files.createDirectory(copy);
            Files.copy(source.resolve(original.getFileName()), copy.resolve(original.getFileName()));
            var permissions = Files.getFileAttributeView(copy, PosixFileAttributeView.class);
            if (permissions != null) permissions.setPermissions(PosixFilePermissions.fromString("r-x------"));
            throw new IOException("copy failed");
        });

        assertEquals(1, store.load().problems().size());
        assertTrue(store.load().problems().getFirst().contains("copy failed"));
        assertFalse(Files.exists(home.resolve(".hexcel")));
        assertEquals("legacy", Files.readString(original));
        assertEquals(Set.of(".record-hex-editor"), entries(home));
        assertEquals(Set.of("layouts.properties"), entries(legacy));
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void keepsTargetCreatedDuringCopy(boolean populated) throws IOException {
        Path legacy = Files.createDirectory(home.resolve(".record-hex-editor"));
        Path original = Files.writeString(legacy.resolve("legacy-only"), "legacy");
        Path target = home.resolve(".hexcel");
        Path settings = target.resolve("layouts.properties");
        String current = "version=2\nlayout.count=0\n";

        LayoutStore store = LayoutSettingsMigration.open(home, (source, copy) -> {
            Files.createDirectory(copy);
            Files.copy(source.resolve(original.getFileName()), copy.resolve(original.getFileName()));
            Files.createDirectory(target);
            if (populated) Files.writeString(settings, current);
        });

        assertEquals(settings, store.file());
        assertTrue(store.load().problems().isEmpty());
        assertEquals(populated ? Set.of("layouts.properties") : Set.of(), entries(target));
        if (populated) assertEquals(current, Files.readString(settings));
        assertEquals("legacy", Files.readString(original));
        assertEquals(Set.of(".record-hex-editor", ".hexcel"), entries(home));
    }

    private static Set<String> entries(Path directory) throws IOException {
        try (var paths = Files.list(directory)) {
            return paths.map(path -> path.getFileName().toString()).collect(Collectors.toSet());
        }
    }
}
