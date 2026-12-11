package jp.hexcel.ui;

import jp.hexcel.core.edit.ClipboardPort;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.util.Objects;

/** Adapts an AWT clipboard to the session's text clipboard. */
final class AwtClipboardPort implements ClipboardPort {
    private final Clipboard clipboard;

    AwtClipboardPort(Clipboard clipboard) {
        this.clipboard = Objects.requireNonNull(clipboard);
    }

    @Override
    public void setText(String text) {
        clipboard.setContents(new StringSelection(text), null);
    }

    @Override
    public String text() {
        try {
            if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) return null;
            Object data = clipboard.getData(DataFlavor.stringFlavor);
            return data instanceof String text ? text : null;
        } catch (UnsupportedFlavorException | IOException e) {
            return null;
        }
    }
}
