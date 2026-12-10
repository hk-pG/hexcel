package jp.recordhex.ui;

import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;

/**
 * Turns the OS file list of a drop into paths. The listener accepts only local files and hands
 * the ordered list to the window on the EDT. Tests exercise the interpretation without a peer.
 */
final class FileDrop {
    private FileDrop() {}

    /**
     * Returns the local files in the order supplied by the OS, or null for any other transfer.
     * An empty list stays empty so a drop with no files does not open anything.
     */
    static List<Path> paths(Transferable transfer) {
        if (transfer == null || !transfer.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return null;
        try {
            Object data = transfer.getTransferData(DataFlavor.javaFileListFlavor);
            if (!(data instanceof List<?> files)) return null;
            List<Path> paths = new ArrayList<>(files.size());
            for (Object item : files) {
                if (!(item instanceof File file)) return null;
                paths.add(file.toPath());
            }
            return List.copyOf(paths);
        } catch (UnsupportedFlavorException | IOException | RuntimeException ex) {
            return null;
        }
    }

    /** Registers a copy-only file drop. A headless test has no toolkit and keeps the component bare. */
    static void install(Component component, Consumer<List<Path>> receive) {
        if (GraphicsEnvironment.isHeadless()) return;
        new DropTarget(component, DnDConstants.ACTION_COPY, new FileDropListener(receive));
    }

    private static final class FileDropListener extends DropTargetAdapter {
        private final Consumer<List<Path>> receive;

        FileDropListener(Consumer<List<Path>> receive) {
            this.receive = receive;
        }

        @Override
        public void dragEnter(DropTargetDragEvent event) {
            updateDragAcceptance(event);
        }

        @Override
        public void dragOver(DropTargetDragEvent event) {
            updateDragAcceptance(event);
        }

        private static void updateDragAcceptance(DropTargetDragEvent event) {
            if (event.isDataFlavorSupported(DataFlavor.javaFileListFlavor))
                event.acceptDrag(DnDConstants.ACTION_COPY);
            else
                event.rejectDrag();
        }

        @Override
        public void drop(DropTargetDropEvent event) {
            if (!event.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                event.rejectDrop();
                return;
            }
            event.acceptDrop(DnDConstants.ACTION_COPY);
            List<Path> paths = paths(event.getTransferable());
            if (paths == null) {
                event.dropComplete(false);
                return;
            }
            event.dropComplete(true);
            if (paths.isEmpty()) return;
            if (SwingUtilities.isEventDispatchThread())
                receive.accept(paths);
            else
                SwingUtilities.invokeLater(() -> receive.accept(paths));
        }
    }
}
