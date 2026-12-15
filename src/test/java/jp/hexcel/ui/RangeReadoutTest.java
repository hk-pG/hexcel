package jp.hexcel.ui;

import java.awt.BorderLayout;
import java.awt.datatransfer.Clipboard;
import java.util.List;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.layout.LayoutField;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RangeReadoutTest {
    @Test
    void detailsStaySelectableAndFixedHeightAcrossTabAndSelectionChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var host = new JPanel();
            var app = new MainWindowFixture(host, new SwingAppDialogs(null), new Clipboard("test"));
            app.openSource(ByteSource.of(new byte[160]), null, "sample");
            JPanel footer = (JPanel) ((BorderLayout) host.getLayout()).getLayoutComponent(BorderLayout.SOUTH);
            JScrollPane scroll = (JScrollPane) ((BorderLayout) footer.getLayout())
                    .getLayoutComponent(BorderLayout.CENTER);
            JTextArea details = (JTextArea) scroll.getViewport().getView();
            int height = footer.getPreferredSize().height;
            String longName = "得意先担当部署の連絡先".repeat(25);
            app.grid().controls().setNamedRanges(List.of(new LayoutField(longName, 2, 1, LayoutField.Type.HEX, 0, 0)));
            app.grid().changeSelection(0, 2, false, false);
            assertFalse(details.isEditable());
            assertTrue(details.getLineWrap());
            assertEquals("選択項目", details.getAccessibleContext().getAccessibleName());
            details.selectAll();
            assertEquals("3列（1バイト）  " + longName, details.getSelectedText());
            assertEquals(height, footer.getPreferredSize().height);
            app.openSource(ByteSource.of(new byte[80]), null, "other");
            assertEquals("—", details.getText());
            app.select(0);
            assertEquals("3列（1バイト）  " + longName, details.getText());
            app.grid().controls().setNamedRanges(List.of(new LayoutField("名称変更", 2, 1, LayoutField.Type.HEX, 0, 0)));
            assertEquals("3列（1バイト）  名称変更", details.getText(), "rename on same byte");
            app.grid().controls().setNamedRanges(List.of());
            assertEquals("—", details.getText(), "deletion on same byte");
            app.grid().changeSelection(0, 1, false, false);
            assertEquals("—", details.getText());
            assertEquals(height, footer.getPreferredSize().height);
            assertTrue(app.closeAll());
        });
    }
}
