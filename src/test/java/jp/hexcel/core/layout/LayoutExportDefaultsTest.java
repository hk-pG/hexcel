package jp.hexcel.core.layout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import jp.hexcel.core.edit.ByteSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static jp.hexcel.core.layout.LayoutField.Type.*;
import static org.junit.jupiter.api.Assertions.*;

class LayoutExportDefaultsTest {
    @Test
    void unnamedLayoutOffersEveryByteAsHexWithOneBasedLabels() {
        var layout = SavedLayout.ofWidth("raw.bin", 3);
        assertEquals(List.of(new LayoutField("列 1", 0, 1, HEX, 0, 0),
                new LayoutField("列 2", 1, 1, HEX, 0, 0),
                new LayoutField("列 3", 2, 1, HEX, 0, 0)), LayoutExportDefaults.fields(layout));
        assertTrue(layout.fields().isEmpty());
    }

    @Test
    void legacyLabelsStaySeparateAndUniqueWithoutChangingTheSettings(@TempDir Path dir) throws IOException {
        String settings = """
                version=1
                layout.count=1
                layout.0.key=legacy.bin
                layout.0.width=7
                layout.0.name.0=ID
                layout.0.name.1=ID
                layout.0.name.2=レコード番号
                layout.0.name.4=列 4
                layout.0.name.5=ID (2)
                layout.0.name.6=ID
                """;
        Path file = Files.writeString(dir.resolve("layouts.properties"), settings);
        var layout = new LayoutStore(file).find("legacy.bin").orElseThrow();
        var fields = LayoutExportDefaults.fields(layout);
        assertEquals(List.of("ID", "ID (3)", "レコード番号 (2)", "列 4 (2)", "列 4", "ID (2)", "ID (4)"),
                fields.stream().map(LayoutField::name).toList());
        for (int i = 0; i < fields.size(); i++) {
            assertEquals(i, fields.get(i).start());
            assertEquals(1, fields.get(i).length());
            assertEquals(i == 3 ? HEX : TEXT, fields.get(i).type());
        }
        assertEquals(fields, LayoutField.validate(layout.width(), fields));
        assertEquals(fields, LayoutExportDefaults.fields(layout));
        assertTrue(layout.fields().isEmpty());
        assertEquals("ID", layout.name(1));
        assertEquals(settings, Files.readString(file));
    }

    @Test
    void explicitRangesAndNamesTakePriorityEvenOverEarlierLabels(@TempDir Path dir) throws IOException {
        var names = new TreeMap<>(Map.of(0, "金額", 1, "旧項目", 2, "内側", 4, "種別"));
        var packed = new LayoutField("金額", 1, 2, PACKED, 3, 2);
        var text = new LayoutField("種別", 4, 2, TEXT, 0, 0);
        var layout = new SavedLayout("orders.bin", 6, names, List.of(text, packed));

        var fields = LayoutExportDefaults.fields(layout);
        assertEquals(List.of(new LayoutField("金額 (2)", 0, 1, TEXT, 0, 0), packed,
                new LayoutField("列 4", 3, 1, HEX, 0, 0), text), fields);
        var export = new SavedLayout(layout.key(), layout.width(), layout.names(), fields);
        Path target = dir.resolve("out.tsv");
        LayoutExport.write(ByteSource.of(HexFormat.of().parseHex("41123DFF4243")), export, UTF_8, target,
                List.of(), () -> false, (done, total) -> {
                });
        assertEquals("レコード番号\t金額 (2)\t金額\t列 4\t種別\n"
                + "1\tA\t-1.23\t\tBC\n1\t41\t12 3D\tFF\t42 43\n", Files.readString(target));
        assertEquals(List.of(packed, text), layout.fields());
        assertEquals(names, layout.names());
    }

    @Test
    void repeatedLabelsAreNumberedThroughTheMaximumRecordWidth() {
        var names = new TreeMap<Integer, String>();
        for (int i = 0; i < SavedLayout.MAX_WIDTH; i++)
            names.put(i, "項目");
        var layout = new SavedLayout("wide.bin", SavedLayout.MAX_WIDTH, names);
        var fields = LayoutExportDefaults.fields(layout);
        assertEquals(SavedLayout.MAX_WIDTH, fields.size());
        assertEquals("項目 (" + SavedLayout.MAX_WIDTH + ")", fields.getLast().name());
        assertEquals(fields, LayoutField.validate(layout.width(), fields));
    }
}
