package jp.hexcel.core.edit;

/** Provides text clipboard access for an editing session. */
public interface ClipboardPort {
    /** Replaces the clipboard contents with the given text. */
    void setText(String text);

    /** Returns the text, including an empty string, or null if no text can be read. */
    String text();
}
