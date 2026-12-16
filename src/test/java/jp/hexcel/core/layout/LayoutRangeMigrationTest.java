package jp.hexcel.core.layout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static jp.hexcel.core.layout.LayoutField.Type.*;
import static org.junit.jupiter.api.Assertions.*;

class LayoutRangeMigrationTest {
    @TempDir
    Path dir;

    private Path file() { return dir.resolve("layouts.properties"); }

    private List<Path> backups(int version) throws IOException {
        String prefix = "layouts.properties.v" + version + "-";
        try (var files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().startsWith(prefix)
                    && p.getFileName().toString().endsWith(".bak")).toList();
        }
    }

    @Test
    void v1NeverInfersRangesFromRepeatedLabelsOrGapsAndOnlyUpgradesOnSave() throws IOException {
        String original = """
                version=1
                layout.count=1
                layout.0.key=旧データ.bin
                layout.0.width=8
                layout.0.name.0=氏名
                layout.0.name.1=氏名
                layout.0.name.5=金額
                """;
        Files.writeString(file(), original);
        var store = new LayoutStore(file());
        var legacy = store.find("旧データ.bin").orElseThrow();
        assertEquals(Map.of(0, "氏名", 1, "氏名", 5, "金額"), legacy.names());
        assertTrue(legacy.fields().isEmpty());
        assertEquals(original, Files.readString(file()));
        assertTrue(backups(1).isEmpty());

        store.saveLayout(legacy);
        assertEquals(legacy, new LayoutStore(file()).find(legacy.key()).orElseThrow());
        assertTrue(Files.readString(file()).contains("layout.0.range.count=0"));
        assertEquals(original, Files.readString(backups(1).getFirst()));
        store.saveLayout(legacy);
        assertEquals(1, backups(1).size());
    }

    @Test
    void savingAnUnrelatedLayoutConvertsAllV2TypesAndRetainsHintsInsideRanges() throws IOException {
        String original = """
                version=2
                layout.count=1
                layout.0.key=records.bin
                layout.0.width=8
                layout.0.name.1=旧列名
                layout.0.field.count=3
                layout.0.field.0.name=氏名
                layout.0.field.0.start=0
                layout.0.field.0.length=4
                layout.0.field.0.type=TEXT
                layout.0.field.0.digits=0
                layout.0.field.0.scale=0
                layout.0.field.1.name=金額
                layout.0.field.1.start=4
                layout.0.field.1.length=2
                layout.0.field.1.type=PACKED
                layout.0.field.1.digits=3
                layout.0.field.1.scale=2
                layout.0.field.2.name=行種別
                layout.0.field.2.start=7
                layout.0.field.2.length=1
                layout.0.field.2.type=HEX
                layout.0.field.2.digits=0
                layout.0.field.2.scale=0
                """;
        Files.writeString(file(), original);
        var store = new LayoutStore(file());
        var legacy = new SavedLayout("records.bin", 8, new TreeMap<>(Map.of(1, "旧列名")), List.of(
                new LayoutField("氏名", 0, 4, TEXT, 0, 0), new LayoutField("金額", 4, 2, PACKED, 3, 2),
                new LayoutField("行種別", 7, 1, HEX, 0, 0)));
        assertEquals(legacy, store.find(legacy.key()).orElseThrow());
        assertEquals(original, Files.readString(file()));
        assertTrue(backups(2).isEmpty());

        var other = SavedLayout.ofWidth("second.bin", 80);
        store.saveLayout(other);
        assertEquals(original, Files.readString(backups(2).getFirst()));
        String upgraded = Files.readString(file());
        assertTrue(upgraded.contains("version=3"));
        assertTrue(upgraded.contains("layout.0.range.1.type=PACKED"));
        assertFalse(upgraded.contains(".field."));
        assertEquals(List.of(legacy, other), new LayoutStore(file()).load().layouts());
    }

    @Test
    void v3AllowsRepeatedLabelsGapsAndAdjacencyButRejectsOverlapAndOutOfBounds() throws IOException {
        var first = new LayoutField("氏名", 0, 2, TEXT, 0, 0);
        var second = new LayoutField("氏名", 2, 3, TEXT, 0, 0);
        var last = new LayoutField(LayoutField.RECORD_HEADER, 7, 1, HEX, 0, 0);
        var layout = new SavedLayout("names.bin", 8, new TreeMap<>(), List.of(last, second, first));
        new LayoutStore(file()).saveLayout(layout);
        var reloaded = new LayoutStore(file()).find(layout.key()).orElseThrow();
        assertEquals(List.of(first, second, last), reloaded.fields());
        assertTrue(reloaded.names().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> LayoutField.validateRanges(7, reloaded.fields()));
        for (int start : List.of(1, 7, Integer.MAX_VALUE)) {
            var invalid = new LayoutField("別項目", start, 2, TEXT, 0, 0);
            assertThrows(IllegalArgumentException.class, () -> LayoutField.validateRanges(8, List.of(first, invalid)));
        }
    }

    @Test
    void refusesToUpgradeIncompleteOrMalformedTypedRanges() throws IOException {
        for (int version : List.of(2, 3)) {
            String original = "version=" + version + "\nlayout.count=1\nlayout.0.key=old.bin\nlayout.0.width=8\n"
                    + "layout.0." + (version == 2 ? "field" : "range") + ".count=1\n";
            Files.writeString(file(), original);
            var store = new LayoutStore(file());
            assertFalse(store.load().problems().isEmpty());
            assertThrows(IOException.class, () -> store.saveLayout(SavedLayout.ofWidth("new.bin", 8)));
            assertEquals(original, Files.readString(file()));
            assertTrue(backups(version).isEmpty());
        }
    }

    @Test
    void failedUpgradeRetainsOriginalAndNeverOverwritesPriorBackupsOnRetry() throws IOException {
        String original = "version=2\nlayout.count=0\n";
        Files.writeString(file(), original);
        var failing = new LayoutStore(file()) {
            @Override
            protected void replace(Path temp, Path target) throws IOException {
                throw new IOException("injected failure");
            }
        };
        var layout = SavedLayout.ofWidth("new.bin", 8);
        assertThrows(IOException.class, () -> failing.saveLayout(layout));
        assertEquals(original, Files.readString(file()));
        Path first = backups(2).getFirst();
        assertEquals(original, Files.readString(first));
        String restored = original + "# restored\n";
        Files.writeString(file(), restored);
        new LayoutStore(file()).saveLayout(layout);
        assertEquals(2, backups(2).size());
        assertEquals(original, Files.readString(first));
        assertEquals(restored,
                Files.readString(backups(2).stream().filter(p -> !p.equals(first)).findFirst().orElseThrow()));
        try (var files = Files.list(dir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
        }
    }
}
