package jp.hexcel.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

class AwtClipboardPortTest {
    private final Clipboard clipboard = new Clipboard("test");
    private final AwtClipboardPort port = new AwtClipboardPort(clipboard);

    @Test
    void roundTripsText() throws UnsupportedFlavorException, IOException {
        port.setText("AB\tCD");
        assertEquals("AB\tCD", clipboard.getData(DataFlavor.stringFlavor));
        assertEquals("AB\tCD", port.text());
    }

    @Test
    void preservesEmptyText() {
        assertNull(port.text());
        port.setText("");
        assertEquals("", port.text());
    }

    @Test
    void ignoresNonStringFlavor() {
        clipboard.setContents(new Transferable() {
            @Override
            public DataFlavor[] getTransferDataFlavors() {
                return new DataFlavor[] { DataFlavor.imageFlavor };
            }

            @Override
            public boolean isDataFlavorSupported(DataFlavor flavor) {
                return DataFlavor.imageFlavor.equals(flavor);
            }

            @Override
            public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
                return new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
            }
        }, null);
        assertNull(port.text());
    }
}
