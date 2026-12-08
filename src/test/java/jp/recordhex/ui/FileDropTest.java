package jp.recordhex.ui;

import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FileDropTest {
    @Test
    void fileListTransferKeepsTheOrderSuppliedByTheOs() {
        Path first = Path.of("first.bin");
        Path second = Path.of("second.bin");
        Transferable transfer = new FileListTransfer(List.of(first.toFile(), second.toFile()));

        assertEquals(List.of(first, second), FileDrop.paths(transfer));
    }

    @Test
    void emptyFileListStaysEmpty() {
        assertEquals(List.of(), FileDrop.paths(new FileListTransfer(List.of())));
    }

    @Test
    void otherTransfersAreNotReadAsFiles() {
        assertNull(FileDrop.paths(null));
        assertNull(FileDrop.paths(new StringTransfer("41 42")));
        assertNull(FileDrop.paths(new FileListTransfer("not a file list")));
        assertNull(FileDrop.paths(new FileListTransfer(List.of("not a file"))));
    }

    @Test
    void aTransferThatFailsToDeliverFilesIsIgnored() {
        Transferable broken = new Transferable() {
            public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[] { DataFlavor.javaFileListFlavor }; }

            public boolean isDataFlavorSupported(DataFlavor flavor) { return true; }

            public Object getTransferData(DataFlavor flavor) throws IOException {
                throw new IOException("gone");
            }
        };
        assertNull(FileDrop.paths(broken));
    }

    /** A transferable shaped like the OS file list, without a native drag source. */
    private static final class FileListTransfer implements Transferable {
        private final Object data;

        FileListTransfer(Object data) { this.data = data; }

        public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[] { DataFlavor.javaFileListFlavor }; }

        public boolean isDataFlavorSupported(DataFlavor flavor) {
            return DataFlavor.javaFileListFlavor.equals(flavor);
        }

        public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
            if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
            return data;
        }
    }

    /** String selection, so the drop must not be mistaken for a file list. */
    private static final class StringTransfer implements Transferable {
        private final String text;

        StringTransfer(String text) { this.text = text; }

        public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[] { DataFlavor.stringFlavor }; }

        public boolean isDataFlavorSupported(DataFlavor flavor) { return DataFlavor.stringFlavor.equals(flavor); }

        public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
            if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
            return text;
        }
    }
}
