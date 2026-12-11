package jp.hexcel.core.layout;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;

/** Copies legacy settings to a staging directory before publishing them. */
final class LayoutSettingsMigration {
    private LayoutSettingsMigration() {}

    static synchronized LayoutStore open(Path home) {
        return open(home, LayoutSettingsMigration::copyTree);
    }

    static LayoutStore open(Path home, TreeCopy treeCopy) {
        Path directory = home.resolve(LayoutStore.SETTINGS_DIRECTORY);
        Path target = directory.resolve(LayoutStore.SETTINGS_FILE);
        try {
            copy(home.resolve(LayoutStore.LEGACY_SETTINGS_DIRECTORY), directory, treeCopy);
            return new LayoutStore(target);
        } catch (IOException | RuntimeException e) {
            return new LayoutStore(target, "レイアウト設定を移行できません: " + directory + " (" + e + ")");
        }
    }

    private static void copy(Path legacy, Path target, TreeCopy treeCopy) throws IOException {
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(legacy)) return;
        Path staging = Files.createTempDirectory(target.getParent(), ".hexcel-migration-");
        // Try-with-resources suppresses cleanup failures when migration already failed.
        try (Closeable cleanup = () -> deleteTree(staging)) {
            Path copy = staging.resolve(target.getFileName());
            treeCopy.copy(legacy.toRealPath(), copy);
            try {
                Files.move(copy, target);
            } catch (FileAlreadyExistsException | DirectoryNotEmptyException ignored) {
                // Another process created the settings directory during the copy.
            }
        }
    }

    private static void deleteTree(Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            // Copied directory permissions may deny access or deletion of children.
            var permissions = Files.getFileAttributeView(path, PosixFileAttributeView.class);
            if (permissions != null) permissions.setPermissions(PosixFilePermissions.fromString("rwx------"));
            try (var children = Files.newDirectoryStream(path)) {
                for (Path child : children) {
                    deleteTree(child);
                }
            }
        }
        Files.delete(path);
    }

    @FunctionalInterface
    interface TreeCopy {
        void copy(Path source, Path target) throws IOException;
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
