package jp.hexcel.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.Comparator;

/** Copies legacy settings to a staging directory before publishing them. */
final class LayoutSettingsMigration {
    private LayoutSettingsMigration() {}

    static synchronized LayoutStore open(Path home) {
        Path directory = home.resolve(LayoutStore.SETTINGS_DIRECTORY);
        Path target = directory.resolve(LayoutStore.SETTINGS_FILE);
        try {
            copy(home.resolve(LayoutStore.LEGACY_SETTINGS_DIRECTORY), directory);
            return new LayoutStore(target);
        } catch (IOException | RuntimeException e) {
            return new LayoutStore(target, "レイアウト設定を移行できません: " + directory + " (" + e + ")");
        }
    }

    private static void copy(Path legacy, Path target) throws IOException {
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(legacy)) return;
        Path staging = Files.createTempDirectory(target.getParent(), ".hexcel-migration-");
        try {
            Path copy = staging.resolve(target.getFileName());
            copyTree(legacy.toRealPath(), copy);
            if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                Files.move(copy, target, StandardCopyOption.ATOMIC_MOVE);
            }
        } finally {
            try (var paths = Files.walk(staging)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void copyTree(Path source, Path target) throws IOException {
        var attributes = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isDirectory()) {
            Files.createDirectory(target);
            try (var children = Files.newDirectoryStream(source)) {
                for (Path child : children) {
                    copyTree(child, target.resolve(child.getFileName()));
                }
            }
            var permissions = Files.getFileAttributeView(source, PosixFileAttributeView.class);
            var targetPermissions = Files.getFileAttributeView(target, PosixFileAttributeView.class);
            if (permissions != null && targetPermissions != null) {
                targetPermissions.setPermissions(permissions.readAttributes().permissions());
            }
            Files.getFileAttributeView(target, BasicFileAttributeView.class)
                    .setTimes(attributes.lastModifiedTime(), attributes.lastAccessTime(), attributes.creationTime());
        } else if (attributes.isRegularFile() || attributes.isSymbolicLink()) {
            Files.copy(source, target, LinkOption.NOFOLLOW_LINKS, StandardCopyOption.COPY_ATTRIBUTES);
        } else {
            throw new IOException("コピーできないファイルです: " + source);
        }
    }
}
