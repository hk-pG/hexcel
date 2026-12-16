package jp.hexcel.ui;

import java.awt.Component;
import java.awt.Container;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.stream.Stream;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.ui.grid.HexGrid;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class RectangularPasteAppTest {
    @TempDir
    Path dir;

    @Test
    void appCopiesOneRecordUsesTheShortcutAfterThreeInsertsAndUndoesTheWholePaste() throws Exception {
        Path input = Files.write(dir.resolve("rows.bin"), HexFormat.of().parseHex("11220044778899AA"));
        LayoutExportAppTest.edt(() -> {
            var clipboard = new Clipboard("rectangular-paste");
            var dialogs = new LayoutExportAppTest.Dialogs();
            var panel = new JPanel();
            var app = new MainWindowFixture(panel, dialogs, clipboard);
            try {
                app.openPath(input);
                app.applyWidthText("4");
                HexGrid grid = app.grid();
                select(grid, 0, 0, 0, 3);
                key(grid, "ctrl C");
                assertEquals("11\t22\t00\t44", clipboard.getData(DataFlavor.stringFlavor));
                grid.changeSelection(0, 0, false, false);
                for (int i = 0; i < 3; i++)
                    app.menuItem("行を挿入").doClick(0);
                String before = "11220044" + "20202020".repeat(3) + "778899AA";
                assertEquals(before, hex(app.session()));

                // Reverse selection direction: paste still begins at the upper-left logical cell.
                select(grid, 3, 0, 1, 0);
                key(grid, "ctrl V");
                String expected = "11220044".repeat(4) + "778899AA";
                assertEquals(expected, hex(app.session()));
                assertTrue(labels(panel).anyMatch(label -> label.getText().contains("3行×4列に貼り付けました。")));
                assertEquals(0, dialogs.errors);
                app.menuItem("元に戻す").doClick(0);
                assertEquals(before, hex(app.session()));
                app.menuItem("やり直す").doClick(0);
                assertEquals(expected, hex(app.session()));
            } finally {
                assertTrue(app.closeAll());
            }
        });
        assertEquals("11220044778899AA", HexFormat.of().withUpperCase().formatHex(Files.readAllBytes(input)));
    }

    @Test
    void aSourceOverlappingTheDestinationIsReadFromTheClipboardSnapshotAndStartsAtTheSelectedColumn()
            throws Exception {
        Path input = Files.write(dir.resolve("overlap.bin"), HexFormat.of().parseHex("112233445566778899AABBCC"));
        LayoutExportAppTest.edt(() -> {
            var app = new MainWindowFixture(new JPanel(), new LayoutExportAppTest.Dialogs(),
                    new Clipboard("overlap"));
            try {
                app.openPath(input);
                app.applyWidthText("4");
                var grid = app.grid();
                select(grid, 0, 0, 0, 2);
                app.menuItem("コピー").doClick(0);
                select(grid, 0, 1, 1, 1);
                app.menuItem("貼り付け").doClick(0);
                assertEquals("111122335511223399AABBCC", hex(app.session()));
                app.menuItem("元に戻す").doClick(0);
                assertEquals("112233445566778899AABBCC", hex(app.session()));
            } finally {
                assertTrue(app.closeAll());
            }
        });
    }

    private static void select(HexGrid grid, int anchorRow, int anchorColumn, int lastRow, int lastColumn) {
        grid.changeSelection(anchorRow, anchorColumn, false, false);
        grid.changeSelection(lastRow, lastColumn, false, true);
    }

    private static void key(HexGrid grid, String key) {
        Object name = grid.getInputMap().get(KeyStroke.getKeyStroke(key));
        assertNotNull(name);
        var action = grid.getActionMap().get(name);
        assertNotNull(action);
        action.actionPerformed(new ActionEvent(grid, ActionEvent.ACTION_PERFORMED, key));
    }

    private static Stream<JLabel> labels(Component component) {
        if (component instanceof JLabel label) return Stream.of(label);
        if (component instanceof Container container)
            return Stream.of(container.getComponents()).flatMap(RectangularPasteAppTest::labels);
        return Stream.empty();
    }

    private static String hex(EditSession session) {
        var bytes = new byte[Math.toIntExact(session.size())];
        for (int i = 0; i < bytes.length; i++)
            bytes[i] = session.get(i);
        return HexFormat.of().withUpperCase().formatHex(bytes);
    }
}
