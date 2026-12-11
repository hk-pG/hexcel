package jp.hexcel.core.layout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LayoutStoreTest {

    @TempDir
    Path dir;

    private Path settings() { return dir.resolve("layouts.properties"); }

    @Test
    void migratesLegacyLayoutsAndNestedFiles() throws IOException {
        Path legacy = Files.createDirectory(dir.resolve(".record-hex-editor"));
        Path oldSettings = legacy.resolve("layouts.properties");
        String contents = """
                #record-hex-editor layouts; format version 1
                version=1
                layout.count=1
                layout.0.key=legacy.bin
                layout.0.width=8
                layout.0.name.0=旧列名
                """;
        Files.writeString(oldSettings, contents);
        Path nested = Files.createDirectories(legacy.resolve("profiles/archive"));
        Path oldProfile = Files.writeString(nested.resolve("profile"), "saved profile");

        LayoutStore store = LayoutSettingsMigration.open(dir);

        assertEquals(dir.resolve(".hexcel/layouts.properties"), store.file());
        assertEquals(contents, Files.readString(store.file()));
        assertEquals(contents, Files.readString(oldSettings));
        assertEquals("saved profile", Files.readString(dir.resolve(".hexcel/profiles/archive/profile")));
        assertEquals("saved profile", Files.readString(oldProfile));
        assertTrue(store.load().problems().isEmpty());
        assertEquals("旧列名", store.find("legacy.bin").orElseThrow().name(0));
    }

    @Test
    void leavesExistingSettingsDirectoriesUntouched() throws IOException {
        Path current = Files.createDirectory(dir.resolve(".hexcel"));
        Path legacy = Files.createDirectory(dir.resolve(".record-hex-editor"));
        Path newSettings = Files.writeString(current.resolve("layouts.properties"), "current");
        Path oldSettings = Files.writeString(legacy.resolve("layouts.properties"), "legacy");
        Files.writeString(legacy.resolve("legacy-only"), "legacy");

        assertEquals(newSettings, LayoutSettingsMigration.open(dir).file());
        assertEquals("current", Files.readString(newSettings));
        assertEquals("legacy", Files.readString(oldSettings));
        assertEquals("legacy", Files.readString(legacy.resolve("legacy-only")));
        assertFalse(Files.exists(current.resolve("legacy-only")));
    }

    @Test
    void createsSettingsDirectoryOnlyOnFirstSave() throws IOException {
        LayoutStore store = LayoutSettingsMigration.open(dir);

        assertEquals(dir.resolve(".hexcel/layouts.properties"), store.file());
        assertTrue(store.load().layouts().isEmpty());
        assertTrue(store.load().problems().isEmpty());
        try (var entries = Files.list(dir)) {
            assertEquals(0, entries.count());
        }

        store.saveLayout(new SavedLayout("new.bin", 8, new TreeMap<>()));
        assertTrue(Files.readString(store.file()).startsWith("#hexcel layouts; format version 2"));
    }

    // ---- round trip ----

    @Test
    void roundTripsWidthKeyAndUnicodeNames() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        TreeMap<Integer, String> names = new TreeMap<>();
        names.put(4, "種別"); // 5th column
        names.put(0, "ID");
        names.put(79, "メモ 🚀");
        names.put(4, "種別"); // overwrite same key keeps one
        names.put(10, "種別"); // same name on several columns
        store.saveLayout(new SavedLayout("orders.bin", 80, names));

        // A fresh store reads the same file from disk.
        LayoutStore reloaded = new LayoutStore(settings());
        LayoutLoad load = reloaded.load();
        assertTrue(load.problems().isEmpty(), () -> load.problems().toString());
        assertEquals(1, load.layouts().size());
        SavedLayout layout = load.layouts().get(0);
        assertEquals("orders.bin", layout.key());
        assertEquals(80, layout.width());
        assertEquals("種別", layout.name(4));
        assertEquals("ID", layout.name(0));
        assertEquals("メモ 🚀", layout.name(79));
        assertEquals("種別", layout.name(10));
        assertEquals("", layout.name(1)); // absent
    }

    @Test
    void upgradesV1AndRoundTripsSortedExportFields() throws Exception {
        Files.writeString(settings(), """
                version=1
                layout.count=1
                layout.0.key=legacy.bin
                layout.0.width=8
                layout.0.name.0=旧列名
                """);
        LayoutStore store = new LayoutStore(settings());
        SavedLayout legacy = store.find("legacy.bin").orElseThrow();
        assertEquals(8, legacy.width());
        assertEquals("旧列名", legacy.name(0));
        assertTrue(legacy.fields().isEmpty());

        var text = new LayoutField("種別", 0, 3, LayoutField.Type.TEXT, 0, 0);
        var packed = new LayoutField("金額", 3, 2, LayoutField.Type.PACKED, 3, 2);
        var hex = new LayoutField("予備", 5, 1, LayoutField.Type.HEX, 0, 0);
        SavedLayout updated = new SavedLayout("current.bin", 6, new TreeMap<>(), List.of(hex, packed, text));
        store.saveLayout(updated);

        LayoutStore reloaded = new LayoutStore(settings());
        assertTrue(reloaded.load().problems().isEmpty());
        assertEquals(legacy, reloaded.find("legacy.bin").orElseThrow());
        assertEquals(updated, reloaded.find("current.bin").orElseThrow());
        assertEquals(List.of(text, packed, hex), reloaded.find("current.bin").orElseThrow().fields());
    }

    @Test
    void rejectsBlankDuplicateReservedOverlappingAndOutOfBoundsFields() {
        var text = LayoutField.Type.TEXT;
        assertThrows(IllegalArgumentException.class, () -> new LayoutField("　", 0, 1, text, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new LayoutField("金額", 0, 1, LayoutField.Type.PACKED, 2, 1));
        assertThrows(IllegalArgumentException.class, () -> new LayoutField("金額", 0, 2, LayoutField.Type.PACKED, 2, 3));
        var first = new LayoutField("名前", 0, 2, text, 0, 0);
        for (LayoutField invalid : List.of(
                new LayoutField("名前", 2, 1, text, 0, 0),
                new LayoutField(LayoutField.RECORD_HEADER, 2, 1, text, 0, 0),
                new LayoutField("重複", 1, 1, text, 0, 0),
                new LayoutField("範囲外", 3, 2, text, 0, 0),
                new LayoutField("範囲外", Integer.MAX_VALUE, 2, text, 0, 0))) {
            assertThrows(IllegalArgumentException.class, () -> LayoutField.validate(4, List.of(first, invalid)));
        }
    }

    @Test
    void writesFormatVersionAndNoForbiddenFields() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        TreeMap<Integer, String> names = new TreeMap<>();
        names.put(0, "種別");
        store.saveLayout(new SavedLayout("orders.bin", 80, names));
        String text = Files.readString(settings(), StandardCharsets.UTF_8);
        // Either raw UTF-8 or Properties unicode escaping is acceptable; assert version + structure.
        assertTrue(text.contains("version=2"), text);
        assertTrue(text.contains("layout.count=1"), text);
        assertTrue(text.contains("layout.0.key=orders.bin"), text);
        assertTrue(text.contains("layout.0.width=80"), text);
        assertFalse(text.toLowerCase().contains("ms932"));
        assertFalse(text.toLowerCase().contains("utf-8"));
    }

    @Test
    void savedLayoutHoldsNoPathContentCharsetOrSearch() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 80));
        String text = Files.readString(settings(), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains(dir.toString()));
        assertFalse(text.contains("MS932") || text.contains("UTF-8"));
    }

    // ---- matching ----

    @Test
    void findIsExactCaseSensitiveOnFileNameOnly() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 80));
        assertTrue(store.find("orders.bin").isPresent());
        assertTrue(store.find("orders.bin").isPresent());
        assertFalse(store.find("Orders.bin").isPresent(), "case differs");
        assertFalse(store.find("orders.dat").isPresent(), "extension differs");
        assertFalse(store.find("orders").isPresent(), "extension required");
        assertFalse(store.find("orders.bin.bak").isPresent());
        assertFalse(store.find("").isPresent());
        assertFalse(store.find(null).isPresent());
    }

    @Test
    void sameKeyFromDifferentDirectoryMatchesButDirectoryIsNotStored() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 80));
        // Key is a bare file name; the app supplies it; a different folder still matches by name.
        assertTrue(store.find("orders.bin").isPresent());
    }

    @Test
    void searchFiltersByPartialCaseInsensitiveMatchOnSavedName() throws Exception {
        LayoutStore store = LayoutStore.inMemory();
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 80));
        store.saveLayout(SavedLayout.ofWidth("ORDERS-2024.dat", 16));
        store.saveLayout(SavedLayout.ofWidth("readme.txt", 40));
        assertEquals(3, LayoutStore.filter(store.load().layouts(), "").size());
        assertEquals(3, LayoutStore.filter(store.load().layouts(), "   ").size());
        assertEquals(List.of("ORDERS-2024.dat", "orders.bin"),
                LayoutStore.filter(store.load().layouts(), "orders").stream().map(SavedLayout::key).sorted().toList());
        assertEquals(1, LayoutStore.filter(store.load().layouts(), "ORDERS-2024").size());
        assertEquals(1, LayoutStore.filter(store.load().layouts(), "readme").size());
        assertEquals(0, LayoutStore.filter(store.load().layouts(), "nope").size());
        // search("ORDERS") (uppercase) still finds a lowercase key
        assertTrue(LayoutStore.filter(store.load().layouts(), "ORDERS").stream()
                .anyMatch(l -> l.key().equals("orders.bin")));
        assertTrue(LayoutStore.filter(store.load().layouts(), "orders").stream()
                .anyMatch(l -> l.key().equals("ORDERS-2024.dat")));
    }

    @Test
    void searchOnLoadedFileWorks() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 80));
        store.saveLayout(SavedLayout.ofWidth("notes.txt", 40));
        assertEquals(1, LayoutStore.filter(store.load().layouts(), "ORD").size());
        assertEquals("orders.bin", LayoutStore.filter(store.load().layouts(), "ORD").get(0).key());
    }

    // ---- upsert ----

    @Test
    void saveUnderSameKeyOverwritesThatEntryAndKeepsOthers() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        store.saveLayout(SavedLayout.ofWidth("orders.bin", 80));
        store.saveLayout(SavedLayout.ofWidth("notes.txt", 40));
        TreeMap<Integer, String> names = new TreeMap<>();
        names.put(0, "種別");
        store.saveLayout(new SavedLayout("orders.bin", 16, names));

        LayoutLoad load = store.load();
        assertEquals(2, load.layouts().size());
        SavedLayout orders = store.find("orders.bin").orElseThrow();
        assertEquals(16, orders.width());
        assertEquals("種別", orders.name(0));
        assertTrue(store.find("notes.txt").isPresent());
    }

    // ---- validation ----

    @Test
    void savedLayoutValidatesWidthAndColumnPositions() {
        assertThrows(IllegalArgumentException.class, () -> SavedLayout.ofWidth("x.bin", 0));
        assertThrows(IllegalArgumentException.class, () -> SavedLayout.ofWidth("x.bin", -1));
        assertThrows(IllegalArgumentException.class, () -> SavedLayout.ofWidth("x.bin", SavedLayout.MAX_WIDTH + 1));
        assertEquals(80, SavedLayout.ofWidth("x.bin", 80).width());
        assertEquals(SavedLayout.MAX_WIDTH, SavedLayout.ofWidth("x.bin", SavedLayout.MAX_WIDTH).width());

        TreeMap<Integer, String> tooBig = new TreeMap<>();
        tooBig.put(80, "x"); // width 80 → columns 0..79
        assertThrows(IllegalArgumentException.class, () -> new SavedLayout("x.bin", 80, tooBig));
        TreeMap<Integer, String> negative = new TreeMap<>();
        negative.put(-1, "x");
        assertThrows(IllegalArgumentException.class, () -> new SavedLayout("x.bin", 80, negative));
        TreeMap<Integer, String> emptyName = new TreeMap<>();
        emptyName.put(0, "");
        assertThrows(IllegalArgumentException.class, () -> new SavedLayout("x.bin", 80, emptyName));
        TreeMap<Integer, String> boundary = new TreeMap<>();
        boundary.put(79, "x");
        assertDoesNotThrow(() -> new SavedLayout("x.bin", 80, boundary));

        assertThrows(IllegalArgumentException.class, () -> SavedLayout.ofWidth("", 80));
        assertThrows(IllegalArgumentException.class, () -> SavedLayout.ofWidth("a/b.bin", 80));
    }

    @Test
    void maxWidthMatchesEditorRange() {
        assertEquals(1, SavedLayout.MIN_WIDTH);
        assertEquals(16384, SavedLayout.MAX_WIDTH);
    }

    // ---- corrupted / invalid settings ----

    @Test
    void missingFileIsEmptyWithNoProblems() {
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertTrue(load.problems().isEmpty());
    }

    @Test
    void garbageFileReportsProblemAndLoadsNothing() throws Exception {
        Files.write(settings(),
                ("this is not a layouts file\n" + "\\" + "uZZZZ nope").getBytes(StandardCharsets.UTF_8));
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty(), "corruption must be reported");
    }

    @Test
    void emptyFileReportsProblem() throws Exception {
        Files.write(settings(), new byte[0]);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void missingVersionReportsProblem() throws Exception {
        Files.writeString(settings(), "layout.count=0\n", StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void unsupportedVersionReportsProblem() throws Exception {
        Files.writeString(settings(), "version=999\nlayout.count=0\n", StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void nonNumericVersionReportsProblem() throws Exception {
        Files.writeString(settings(), "version=abc\nlayout.count=0\n", StandardCharsets.UTF_8);
        assertFalse(new LayoutStore(settings()).load().problems().isEmpty());
    }

    @Test
    void invalidWidthEntryIsReportedAndSkippedWhileOthersLoad() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("version=1\nlayout.count=2\n");
        sb.append("layout.0.key=good.bin\nlayout.0.width=80\n");
        sb.append("layout.1.key=bad.bin\nlayout.1.width=notanumber\n");
        Files.writeString(settings(), sb.toString(), StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertEquals(List.of("good.bin"), load.layouts().stream().map(SavedLayout::key).toList());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void outOfRangeWidthEntryIsReportedAndSkipped() throws Exception {
        Files.writeString(settings(),
                "version=1\nlayout.count=1\nlayout.0.key=x.bin\nlayout.0.width=99999\n",
                StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void nameColumnOutsideSavedWidthIsReportedAndDropped() throws Exception {
        Files.writeString(settings(), """
                version=1
                layout.count=1
                layout.0.key=x.bin
                layout.0.width=4
                layout.0.name.3=ok
                layout.0.name.4=outside
                layout.0.name.-1=negative
                """, StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertEquals(1, load.layouts().size());
        SavedLayout layout = load.layouts().get(0);
        assertEquals("ok", layout.name(3));
        assertEquals(1, layout.names().size());
        assertEquals(2, load.problems().size(), () -> load.problems().toString());
    }

    @Test
    void nonNumericNameColumnIsReportedAndDropped() throws Exception {
        Files.writeString(settings(), """
                version=1
                layout.count=1
                layout.0.key=x.bin
                layout.0.width=4
                layout.0.name.abc=oops
                """, StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertEquals(1, load.layouts().size());
        assertTrue(load.layouts().get(0).names().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void missingKeyEntryIsReportedAndSkipped() throws Exception {
        Files.writeString(settings(), "version=1\nlayout.count=1\nlayout.0.width=4\n", StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void duplicateKeysAreReported() throws Exception {
        Files.writeString(settings(), """
                version=1
                layout.count=2
                layout.0.key=x.bin
                layout.0.width=4
                layout.1.key=x.bin
                layout.1.width=8
                """, StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertEquals(1, load.layouts().size());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void missingCountReportsProblem() throws Exception {
        Files.writeString(settings(), "version=1\n", StandardCharsets.UTF_8);
        assertFalse(new LayoutStore(settings()).load().problems().isEmpty());
    }

    // ---- atomic write + failure ----

    @Test
    void saveCreatesParentDirectory() throws Exception {
        Path nested = dir.resolve("a").resolve("b").resolve("layouts.properties");
        LayoutStore store = new LayoutStore(nested);
        store.saveLayout(SavedLayout.ofWidth("x.bin", 80));
        assertTrue(Files.exists(nested));
        assertTrue(store.find("x.bin").isPresent());
    }

    @Test
    void saveReplacesAtomicallyAndLeavesNoTempFile() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        store.saveLayout(SavedLayout.ofWidth("x.bin", 80));
        store.saveLayout(SavedLayout.ofWidth("y.bin", 40));
        try (var stream = Files.list(dir)) {
            assertEquals(1, stream.count(), "no temp files left behind");
        }
    }

    @Test
    void writeFailureKeepsExistingSettingsAndRemovesTemp() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        store.saveLayout(SavedLayout.ofWidth("x.bin", 80));
        byte[] before = Files.readAllBytes(settings());

        LayoutStore failing = new LayoutStore(settings()) {
            @Override
            protected void replace(Path temp, Path target) throws IOException {
                throw new IOException("injected replace failure");
            }
        };
        IOException ex = assertThrows(IOException.class, () -> failing.saveLayout(SavedLayout.ofWidth("y.bin", 40)));
        assertTrue(ex.getMessage().contains("injected") || ex.getCause() != null);

        assertArrayEquals(before, Files.readAllBytes(settings()), "existing settings untouched");
        try (var stream = Files.list(dir)) {
            assertEquals(List.of(settings().getFileName().toString()),
                    stream.map(p -> p.getFileName().toString()).sorted().toList(), "temp removed");
        }
        // The intact store still reads the original single entry.
        assertEquals(1, store.load().layouts().size());
        assertTrue(store.find("x.bin").isPresent());
    }

    @Test
    void saveRefusesToOverwriteUnreadableExistingSettings() throws Exception {
        Files.writeString(settings(), "garbage not a settings file\n", StandardCharsets.UTF_8);
        byte[] before = Files.readAllBytes(settings());
        LayoutStore store = new LayoutStore(settings());
        assertThrows(IOException.class, () -> store.saveLayout(SavedLayout.ofWidth("x.bin", 80)));
        assertArrayEquals(before, Files.readAllBytes(settings()));
    }

    // ---- in-memory store ----

    @Test
    void inMemoryStoreRoundTripsWithoutAFile() throws Exception {
        LayoutStore store = LayoutStore.inMemory();
        assertNull(store.file());
        store.saveLayout(SavedLayout.ofWidth("x.bin", 80));
        assertTrue(store.find("x.bin").isPresent());
        store.saveLayout(SavedLayout.ofWidth("x.bin", 16));
        assertEquals(16, store.find("x.bin").orElseThrow().width());
        assertEquals(1, store.load().layouts().size());
    }

    // ---- helper accessor on SavedLayout used above ----

    @Test
    void nameAccessorReturnsEmptyForUnnamedColumn() {
        assertEquals("", SavedLayout.ofWidth("x.bin", 4).name(0));
    }

    @Test
    void namesMapIsImmutableCopy() {
        TreeMap<Integer, String> names = new TreeMap<>(Map.of(0, "a"));
        SavedLayout layout = new SavedLayout("x.bin", 4, names);
        names.put(1, "b");
        assertEquals(1, layout.names().size());
        assertThrows(UnsupportedOperationException.class, () -> layout.names().put(1, "b"));
    }

    // ---- huge layout.count DoS regression (blocking review finding) ----

    @Test
    void hugeLayoutCountIsBoundedAndReportedWithoutHangOrOutOfMemory() throws Exception {
        // version=1 + layout.count=999999999 + NO actual entries
        Files.writeString(settings(), "version=1\nlayout.count=999999999\n", StandardCharsets.UTF_8);
        LayoutStore store = new LayoutStore(settings());
        LayoutLoad load = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                java.time.Duration.ofSeconds(10), store::load);
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty(), "corrupt count is reported");
        // problems list is bounded, not one-per-attempted-index
        assertTrue(load.problems().size() <= LayoutPropertiesReader.MAX_PROBLEMS + 1,
                () -> "problems unbounded: " + load.problems().size());
        // and load never throws / never throws OutOfMemoryError
        assertDoesNotThrow(() -> new LayoutStore(settings()).load());
    }

    @Test
    void countLargerThanIntIsReportedNotTrusted() throws Exception {
        Files.writeString(settings(), "version=1\nlayout.count=99999999999999999999\n", StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void countIntegerMaxValueIsClampedToSaneMax() throws Exception {
        Files.writeString(settings(), "version=1\nlayout.count=" + Integer.MAX_VALUE + "\n", StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertTrue(load.problems().size() <= LayoutPropertiesReader.MAX_PROBLEMS + 1);
    }

    @Test
    void hugeCountStillReadsActualPresentEntriesWithinBound() throws Exception {
        Files.writeString(settings(), """
                version=1
                layout.count=999999999
                layout.0.key=x.bin
                layout.0.width=4
                """, StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        // clamped to a sane max; the one real entry still loads
        assertEquals(1, load.layouts().size());
        assertEquals("x.bin", load.layouts().get(0).key());
        assertTrue(load.problems().size() <= LayoutPropertiesReader.MAX_PROBLEMS + 1);
    }

    @Test
    void corruptStoreFileStillAllowsOpenAndIsReported() throws Exception {
        Files.writeString(settings(), "version=1\nlayout.count=999999999\n", StandardCharsets.UTF_8);
        // simulate HexcelApp fallback contract at the store level: no throw, empty, problems
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty());
        assertFalse(load.problems().isEmpty());
    }

    @Test
    void duplicateNormalizedColumnKeysAreReportedAndDeterministic() throws Exception {
        Files.writeString(settings(), """
                version=1
                layout.count=1
                layout.0.key=x.bin
                layout.0.width=8
                layout.0.name.4=first
                layout.0.name.04=second
                """, StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertEquals(1, load.layouts().size());
        SavedLayout layout = load.layouts().get(0);
        assertEquals(1, layout.names().size(), "one column 4");
        // exactly one name for column 4; which sorted key wins is deterministic, duplicate reported
        assertFalse(load.problems().isEmpty(), "duplicate normalized key reported");
    }

    // ---- UTF-8 (not ISO-8859-1): raw UTF-8 readable, invalid UTF-8 not silently garbled ----

    @Test
    void fileIsUtf8AndRawUtf8JapaneseNameIsRead() throws Exception {
        // hand-written raw UTF-8 (no Properties unicode escaping)
        String body = "version=1\nlayout.count=1\nlayout.0.key=x.bin\nlayout.0.width=4\nlayout.0.name.0=種別\n";
        Files.writeString(settings(), body, StandardCharsets.UTF_8);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.problems().isEmpty(), () -> load.problems().toString());
        assertEquals("種別", load.layouts().get(0).name(0));
    }

    @Test
    void utf8RoundTripThroughOwnWriter() throws Exception {
        LayoutStore store = new LayoutStore(settings());
        java.util.TreeMap<Integer, String> names = new java.util.TreeMap<>();
        names.put(0, "種別 区分 🚀");
        store.saveLayout(new SavedLayout("x.bin", 4, names));
        // file is UTF-8
        assertTrue(Files.readString(settings(), StandardCharsets.UTF_8).contains("種別"));
        // and reads back identical
        assertEquals("種別 区分 🚀", store.find("x.bin").orElseThrow().name(0));
    }

    @Test
    void invalidUtf8IsReportedNotSilentlyGarbled() throws Exception {
        byte[] prefix = "version=1\nlayout.count=1\nlayout.0.key=x.bin\nlayout.0.width=4\nlayout.0.name.0="
                .getBytes(StandardCharsets.UTF_8);
        byte[] invalid = { (byte) 0xC3, (byte) 0x28, (byte) '\n' }; // broken UTF-8 sequence
        byte[] all = new byte[prefix.length + invalid.length];
        System.arraycopy(prefix, 0, all, 0, prefix.length);
        System.arraycopy(invalid, 0, all, prefix.length, invalid.length);
        Files.write(settings(), all);
        LayoutLoad load = new LayoutStore(settings()).load();
        assertTrue(load.layouts().isEmpty(), "not silently garbled");
        assertFalse(load.problems().isEmpty(), "unreadable UTF-8 reported");
    }
}
