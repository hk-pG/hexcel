package jp.hexcel.testing;

import jp.hexcel.core.edit.ClipboardPort;

/** In-memory text clipboard for tests. */
public final class MemoryClipboard implements ClipboardPort {
    private String text;

    @Override
    public void setText(String text) {
        this.text = text;
    }

    @Override
    public String text() {
        return text;
    }
}
