package jp.hexcel.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.ui.grid.PasteMode;

class WindowTextPasteTest {
    @Test
    void toolbarAndEditMenuUseTheVisibleTabAndLocalAwtTextClipboard() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var root = new JPanel();
            var clipboard = new Clipboard("synthetic Excel clipboard");
            var app = new MainWindowFixture(root, new SwingAppDialogs(null), clipboard);
            try {
                app.openSource(ByteSource.of(base()), null, "first");
                app.applyWidthText("16");
                app.applyCharset("UTF-8");
                var text = find(root, "文字");
                var hex = find(root, "HEX");
                var preview = find(root, "文字プレビュー");
                assertNotNull(text);
                assertNotNull(hex);
                assertNotNull(preview);
                assertTrue(hex.isSelected());
                text.doClick(0);
                assertTrue(text.isSelected());
                assertTrue(text.getAccessibleContext().getAccessibleName().contains("UTF-8"));
                app.grid().changeSelection(0, 0, false, false);
                clipboard.setContents(new StringSelection("青木\r\n"), null);
                app.menuItem("貼り付け").doClick(0);
                var pasted = new byte[6];
                for (int i = 0; i < pasted.length; i++)
                    pasted[i] = app.session().get(i);
                assertArrayEquals("青木".getBytes(StandardCharsets.UTF_8), pasted);
                app.menuItem("元に戻す").doClick(0);
                assertFalse(app.session().dirty());

                app.openSource(ByteSource.of(base()), null, "second");
                assertEquals(PasteMode.HEX, app.grid().pasteMode());
                assertTrue(hex.isSelected());
                app.select(0);
                assertEquals(PasteMode.TEXT, app.grid().pasteMode());
                assertTrue(text.isSelected());
                preview.doClick(0);
                assertFalse(text.isEnabled());
                assertTrue(hex.isSelected());
                preview.doClick(0);
                assertTrue(text.isEnabled());
                assertTrue(hex.isSelected());
                assertEquals(PasteMode.HEX, app.grid().pasteMode());
            } finally {
                assertTrue(app.closeAll());
            }
        });
    }

    private static byte[] base() {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) '.');
        return bytes;
    }

    private static JToggleButton find(Component component, String text) {
        if (component instanceof JToggleButton button && text.equals(button.getText())) return button;
        if (component instanceof Container container) {
            for (Component item : container.getComponents()) {
                var result = find(item, text);
                if (result != null) return result;
            }
        }
        return null;
    }
}
