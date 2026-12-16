package jp.hexcel.ui.grid;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.event.ActionEvent;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.ClipboardPort;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.edit.TextPasteException;
import jp.hexcel.core.edit.TextPasteInput;
import jp.hexcel.core.edit.TextPastePlan;
import jp.hexcel.core.edit.TextPastePlan.Target;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.core.layout.LayoutField.Type;

class HexGridTextPasteTest {
    @Test
    void gridShortcutUsesTabModeAndCurrentCharsetAndUndoChangesOnce() throws Exception {
        var clipboard = new CountingClipboard("日本\nA");
        try (var session = new EditSession(ByteSource.of(base(20)), clipboard)) {
            SwingUtilities.invokeAndWait(() -> {
                var grid = grid(session, 10);
                assertEquals(PasteMode.HEX, grid.pasteMode());
                grid.setPasteMode(PasteMode.TEXT);
                grid.setCharset(UTF_8);
                grid.setRowSelectionInterval(0, 1);
                grid.setColumnSelectionInterval(2, 2);
                assertEquals(0, clipboard.reads);
                press(grid, "paste-region");
                assertEquals(1, clipboard.reads);
                assertArrayEquals("日本".getBytes(UTF_8), bytes(session, 2, 8));
                assertEquals("日", grid.previewAt(0, 2));
                assertEquals("", grid.previewAt(0, 3));
                assertEquals('A', session.get(12));
                assertEquals('.', session.get(8));
                assertEquals(1, session.revision());
                grid.controls().undo();
                assertArrayEquals(base(20), bytes(session, 0, 20));
                assertFalse(session.dirty());
                grid.controls().redo();
                assertEquals('A', session.get(12));
                assertEquals("日", grid.previewAt(0, 2));
            });
        }
    }

    @Test
    void hexOneShotAndPreviewOffDoNotSwitchOrLeaveHiddenTextMode() throws Exception {
        var clipboard = new CountingClipboard("AB");
        try (var session = new EditSession(ByteSource.of(base(8)), clipboard);
                var other = new EditSession(ByteSource.of(base(8)), clipboard)) {
            SwingUtilities.invokeAndWait(() -> {
                var grid = grid(session, 8);
                var otherTab = grid(other, 8);
                grid.setPasteMode(PasteMode.TEXT);
                assertEquals(PasteMode.HEX, otherTab.pasteMode());
                grid.changeSelection(0, 0, false, false);
                press(grid, "paste-region-meta");
                assertArrayEquals(new byte[] { 'A', 'B' }, bytes(session, 0, 2));
                grid.changeSelection(0, 2, false, false);
                grid.controls().pasteHex();
                assertEquals(0xAB, Byte.toUnsignedInt(session.get(2)));
                assertEquals(PasteMode.TEXT, grid.pasteMode());
                grid.setPreviewVisible(false);
                grid.setPasteMode(PasteMode.TEXT);
                assertEquals(PasteMode.HEX, grid.pasteMode());
                grid.setPreviewVisible(true);
                assertEquals(PasteMode.HEX, grid.pasteMode());
                grid.changeSelection(0, 3, false, false);
                press(grid, "paste-region");
                assertEquals(0xAB, Byte.toUnsignedInt(session.get(3)));
                assertEquals(3, clipboard.reads);
            });
        }
    }

    @Test
    void mappedPasteDoesNotReReadClipboardOrApplyAfterCancellationAndStaleContext() throws Exception {
        var clipboard = new CountingClipboard("青木\tA1\n佐藤\t");
        try (var session = new EditSession(ByteSource.of(base(32)), clipboard)) {
            SwingUtilities.invokeAndWait(() -> {
                var grid = grid(session, 16);
                var name = new LayoutField("氏名", 0, 8, Type.TEXT, 0, 0);
                var code = new LayoutField("部署", 10, 4, Type.TEXT, 0, 0);
                grid.controls().setNamedRanges(List.of(name, code));
                grid.changeSelection(0, 0, false, false);
                var dialog = new TestMappingDialog(List.of(name, code));
                grid.setTextPasteDialog(dialog);
                grid.controls().pasteText();
                assertEquals(1, clipboard.reads);
                assertEquals(0, session.revision());
                dialog.accept = true;
                dialog.changeBeforeApply = () -> grid.setCharset(UTF_8);
                grid.controls().pasteText();
                assertEquals(2, clipboard.reads);
                assertEquals(0, session.revision());
                assertTrue(dialog.error.contains("やり直してください"));
                grid.setCharset(Charset.forName("MS932"));
                dialog.changeBeforeApply = () -> grid.controls().setNamedRanges(List.of(
                        new LayoutField("変更後", name.start(), name.length(), Type.TEXT, 0, 0), code));
                dialog.error = "";
                grid.controls().pasteText();
                assertEquals(3, clipboard.reads);
                assertEquals(0, session.revision());
                assertTrue(dialog.error.contains("やり直してください"));

                grid.controls().setNamedRanges(List.of(name, code));
                dialog.changeBeforeApply = () -> clipboard.setText("changed");
                grid.controls().pasteText();
                assertEquals(4, clipboard.reads);
                assertEquals(1, session.revision());
                assertEquals('A', session.get(10));
                assertEquals('1', session.get(11));
                assertEquals('.', session.get(8));
                assertEquals('.', session.get(12));
                assertEquals('.', session.get(26));
                assertEquals("青", grid.previewAt(0, 0));
                assertEquals("佐", grid.previewAt(1, 0));
            });
        }
    }

    @Test
    void rejectedTextAndNoOpKeepRedoAndDoNotReadOnModeChange() throws Exception {
        var clipboard = new CountingClipboard("😀");
        try (var session = new EditSession(ByteSource.of(base(8)), clipboard)) {
            SwingUtilities.invokeAndWait(() -> {
                var grid = grid(session, 4);
                session.overwrite(0, (byte) 'X');
                session.undo();
                grid.changeSelection(0, 0, false, false);
                grid.setPasteMode(PasteMode.TEXT);
                assertEquals(0, clipboard.reads);
                var dialog = new TestMappingDialog(List.of());
                grid.setTextPasteDialog(dialog);
                long revision = session.revision();
                grid.controls().paste();
                assertTrue(dialog.error.contains("表せない"));
                assertEquals(revision, session.revision());
                clipboard.setText(".");
                grid.controls().paste();
                assertEquals(revision, session.revision());
                assertFalse(session.dirty());
                assertEquals(0, session.redo());
                assertEquals('X', session.get(0));
            });
        }
    }

    private static HexGrid grid(EditSession session, int width) {
        return new HexGrid(session, width, () -> {
        });
    }

    private static void press(HexGrid grid, String name) {
        grid.getActionMap().get(name).actionPerformed(new ActionEvent(grid, 0, ""));
    }

    private static byte[] bytes(EditSession session, int start, int end) {
        var result = new byte[end - start];
        for (int i = start; i < end; i++)
            result[i - start] = session.get(i);
        return result;
    }

    private static byte[] base(int count) {
        var values = new byte[count];
        Arrays.fill(values, (byte) '.');
        return values;
    }

    private static final class CountingClipboard implements ClipboardPort {
        private int reads;
        private String content;

        CountingClipboard(String content) { this.content = content; }

        @Override
        public void setText(String text) { content = text; }

        @Override
        public String text() {
            reads++;
            return content;
        }
    }

    private static final class TestMappingDialog extends TextPasteDialog {
        private final List<LayoutField> fields;
        private boolean accept;
        private String error = "";
        private Runnable changeBeforeApply = () -> {
        };

        TestMappingDialog(List<LayoutField> fields) { this.fields = fields; }

        @Override
        Choice choose(Component parent, String clipboard, Target target, Charset charset) {
            try {
                return new Choice(TextPasteInput.parse(clipboard, TextPasteInput.Format.TABLE),
                        fields.stream().map(GridTextPaste::slot).toList(), TextPastePlan.Tail.KEEP);
            } catch (TextPasteException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        boolean confirm(Component parent, TextPastePlan plan, Choice choice, Target target, Charset charset) {
            String summary = TextPasteDialog.confirmationText(plan, choice, charset);
            assertTrue(summary.contains("レコード 1～2"));
            assertTrue(summary.contains("1～8 バイト目  氏名"));
            assertTrue(summary.contains("11～14 バイト目  部署"));
            assertTrue(summary.contains("青木"));
            changeBeforeApply.run();
            return accept;
        }

        @Override
        void error(Component parent, String message) { error = message; }
    }
}
