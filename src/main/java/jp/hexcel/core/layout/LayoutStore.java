package jp.hexcel.core.layout;

import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import jp.hexcel.core.layout.LayoutPropertiesReader.Stored;

/**
 * Reads and writes saved layouts. Kept separate from the grid; the storage location is injectable.
 * <p>
 * On disk the settings file is a UTF-8 {@link Properties} file with a format version
 * (v1, v2 and v3 are readable; new writes use v3). An explicit save backs up legacy settings
 * before replacing them. Layouts retain the file name key, record width, zero-based
 * {@code layout.N.name.<column>} hints, and explicit ranges in {@code layout.N.range.*}.
 * V2 export fields migrate directly; hints never imply a type or byte range. No file content,
 * absolute path, charset, or search condition is stored.
 * <p>
 * {@link #load()} never throws: an unreadable file, unsupported version, or invalid entry is
 * reported as a problem and otherwise valid entries still load. {@link #saveLayout(SavedLayout)}
 * writes a temp file in the same directory, flushes it, then atomically replaces the target; a
 * platform without atomic replacement fails, a failed write removes the temp file, and existing
 * settings are left intact. It refuses to overwrite a target whose current contents cannot be read.
 */
public class LayoutStore {

    /** On-disk format version this build reads and writes. */
    public static final int FORMAT_VERSION = 3;

    /** Default per-user settings location. */
    public static final String SETTINGS_DIRECTORY = ".hexcel";
    static final String LEGACY_SETTINGS_DIRECTORY = ".record-hex-editor";
    public static final String SETTINGS_FILE = "layouts.properties";

    private final Path file;
    private final String migrationProblem;
    private final List<SavedLayout> memory;

    /** File-backed store at {@code file}. */
    public LayoutStore(Path file) {
        this(file, null);
    }

    LayoutStore(Path file, String migrationProblem) {
        this.file = Objects.requireNonNull(file, "file");
        this.migrationProblem = migrationProblem;
        this.memory = null;
    }

    private LayoutStore() {
        this.file = null;
        this.migrationProblem = null;
        this.memory = new ArrayList<>();
    }

    /** Store with no file; reads and writes stay in memory. */
    public static LayoutStore inMemory() {
        return new LayoutStore();
    }

    /** Per-user settings file under {@code user.home}. */
    public static LayoutStore defaultLocation() {
        String home = System.getProperty("user.home");
        return LayoutSettingsMigration.open(Path.of(home == null || home.isBlank() ? "." : home));
    }

    /** Settings file path, or null for an in-memory store. */
    public Path file() { return file; }

    /** Reads everything currently stored; never throws. */
    public synchronized LayoutLoad load() {
        if (memory != null) return new LayoutLoad(List.copyOf(memory), List.of());
        return readDisk().load();
    }

    private Stored readDisk() {
        if (migrationProblem != null) return Stored.error(migrationProblem);
        try {
            return LayoutPropertiesReader.read(file);
        } catch (RuntimeException e) {
            // Never let a corrupt or inaccessible store break opening a file.
            return Stored.error("レイアウト設定を読み込めません: " + file + " (" + e + ")");
        }
    }

    /** Exact, case-sensitive match on the saved file name. */
    public Optional<SavedLayout> find(String key) {
        if (key == null || key.isEmpty()) return Optional.empty();
        for (SavedLayout layout : load().layouts()) {
            if (layout.key().equals(key)) return Optional.of(layout);
        }
        return Optional.empty();
    }

    /** Filters saved layouts by case-insensitive substring on the saved file name. */
    public static List<SavedLayout> filter(List<SavedLayout> layouts, String query) {
        Objects.requireNonNull(layouts, "layouts");
        String needle = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        return layouts.stream()
                .filter(l -> needle.isEmpty() || l.key().toLowerCase(Locale.ROOT).contains(needle))
                .toList();
    }

    /**
     * Adds or replaces the layout under {@code layout.key()}. Confirmation of an overwrite is the
     * caller's job. On any failure the previous settings file is left unchanged.
     */
    public synchronized void saveLayout(SavedLayout layout) throws IOException {
        Objects.requireNonNull(layout, "layout");
        if (memory != null) {
            memory.removeIf(l -> l.key().equals(layout.key()));
            memory.add(layout);
            memory.sort(Comparator.comparing(SavedLayout::key));
            return;
        }
        Stored stored = readDisk();
        LayoutLoad current = stored.load();
        if (!current.problems().isEmpty()) {
            throw new IOException("既存のレイアウト設定を読み込めないため保存しません: "
                    + String.join("; ", current.problems()));
        }
        List<SavedLayout> merged = new ArrayList<>(current.layouts());
        merged.removeIf(l -> l.key().equals(layout.key()));
        merged.add(layout);
        merged.sort(Comparator.comparing(SavedLayout::key));
        writeAtomic(merged, stored.version());
    }

    // ---- writing ----

    private void writeAtomic(List<SavedLayout> layouts, int previousVersion) throws IOException {
        Path target = file.toAbsolutePath();
        Path directory = target.getParent();
        if (directory == null) throw new IOException("保存先のディレクトリがありません: " + target);
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, "." + target.getFileName() + ".", ".tmp");
        boolean moved = false;
        try {
            writeTemp(temp, layouts);
            if (previousVersion == 1 || previousVersion == 2) backupLegacy(target, previousVersion);
            replace(temp, target);
            moved = true;
        } finally {
            if (!moved) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    /* existing settings untouched */ }
            }
        }
    }

    /** Never overwrite an earlier backup. A failed copy prevents replacement of the source file. */
    private static void backupLegacy(Path target, int version) throws IOException {
        String prefix = target.getFileName() + ".v" + version + "-";
        Path backup = Files.createTempFile(target.getParent(), prefix, ".bak");
        try (FileChannel channel = FileChannel.open(backup, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            Files.copy(target, Channels.newOutputStream(channel));
            channel.force(true);
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(backup);
            } catch (IOException | SecurityException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private void writeTemp(Path temp, List<SavedLayout> layouts) throws IOException {
        Properties props = LayoutProperties.write(layouts);
        // store(Writer) with UTF-8: real UTF-8 file, Unicode names round-trip, separators escaped.
        java.io.StringWriter text = new java.io.StringWriter();
        props.store(text, "hexcel layouts; format version " + FORMAT_VERSION);
        byte[] data = text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (FileChannel channel = FileChannel.open(temp,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(data);
            while (buffer.hasRemaining()) {
                if (channel.write(buffer) == 0) throw new IOException("一時ファイルに書き込めません");
            }
            channel.force(true);
        }
    }

    /** Moves {@code temp} onto {@code target}; no non-atomic fallback. Tests substitute a failure. */
    protected void replace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            throw new IOException("この保存先では原子的な置換ができません: " + target, e);
        }
    }

}
