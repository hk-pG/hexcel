package jp.hexcel.ui.grid;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.edit.TextCommit;

import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputMethodEvent;
import java.awt.event.KeyEvent;
import java.awt.font.TextHitInfo;
import java.awt.im.InputMethodRequests;
import java.nio.charset.Charset;
import java.text.AttributedCharacterIterator;
import java.text.CharacterIterator;
import java.util.Locale;

/** Owns the transient keyboard and input method state for one grid. */
final class GridInput {
    enum Frame {
        NONE, CHARACTER, HEX
    }

    record CaretGeometry(GridMetrics metrics, Rectangle topBand) {
    }

    interface Host {
        long selectedIndex();

        int recordWidth();

        Charset charset();

        /** The target top band in table coordinates, or null outside the row window. */
        CaretGeometry caretGeometry(long index);

        /** Table origin on screen, or null when the table is not showing. */
        Point screenOrigin();

        void endComposition();

        void reveal(long index);

        void repaint();

        void invalidatePreview();

        void dataChanged();
    }

    private final EditSession session;
    private final Host host;
    private final CharacterInput characters = new CharacterInput();
    private long pendingIndex = -1;
    private int high;
    private boolean characterEntry;
    private boolean focused;

    GridInput(EditSession session, Host host) {
        this.session = session;
        this.host = host;
    }

    void selectBand(boolean character) {
        if (character != characterEntry) cancelInput();
        characterEntry = character;
    }

    void resetBand() {
        cancelInput();
        characterEntry = false;
    }

    void focusChanged(boolean focused) {
        this.focused = focused;
        if (focused)
            host.repaint();
        else
            cancelInput();
    }

    CharacterInput getCharacterInput() { return characters; }

    String pendingHex(long index) {
        return index >= 0 && index == pendingIndex
                ? Integer.toHexString(high).toUpperCase(Locale.ROOT) + "_"
                : null;
    }

    String compositionAt(long index) {
        return index >= 0 && !characters.composition.isEmpty() && index == host.selectedIndex() ? characters.composition
                : "";
    }

    void cancelIfMoved() {
        long selected = host.selectedIndex();
        if (pendingIndex >= 0 && selected != pendingIndex)
            cancelInput();
        else if (characters.compositionIndex >= 0 && selected != characters.compositionIndex) cancelInput();
    }

    void cancelInput() {
        pendingIndex = -1;
        characters.clearComposition();
        host.repaint();
    }

    void input(int digit) {
        long index = host.selectedIndex();
        if (index < 0) return;
        if (!characters.composition.isEmpty()) characters.clearComposition();
        if (pendingIndex != index) {
            pendingIndex = index;
            high = digit;
        } else {
            cancelInput();
            session.overwrite(index, (byte) ((high << 4) | digit));
            host.invalidatePreview();
            if (index < session.size() - 1) host.reveal(index + 1);
            host.dataChanged();
        }
        host.repaint();
    }

    boolean inputAt(long index) {
        return index >= 0 && (index == pendingIndex
                || (index == characters.compositionIndex && !characters.composition.isEmpty()));
    }

    /** The frame follows the same edit target and input mode as typing. */
    Frame inputFrame(long index, boolean previewVisible, boolean tableFocused) {
        if (!previewVisible || !(tableFocused || focused) || index < 0 || index != host.selectedIndex())
            return Frame.NONE;
        return characterEntry ? Frame.CHARACTER : Frame.HEX;
    }

    /** Handles direct character entry and IME composition through the same text commit path. */
    final class CharacterInput implements InputMethodRequests {
        private String composition = "";
        private long compositionIndex = -1;
        private boolean suppressCommit;

        boolean typeCharacter(KeyEvent e) {
            char c = e.getKeyChar();
            if (characterEntry && e.getID() == KeyEvent.KEY_TYPED && !e.isControlDown()
                    && !e.isMetaDown() && !e.isAltDown() && c != KeyEvent.CHAR_UNDEFINED
                    && !Character.isISOControl(c)) {
                commitCharacters(String.valueOf(c));
                return true;
            }
            return false;
        }

        String composition() { return composition; }

        Rectangle characterCaret() { return characterCaret(composition.length()); }

        private Rectangle characterCaret(int insertion) {
            long index = host.selectedIndex();
            if (index < 0) return new Rectangle();
            CaretGeometry geometry = host.caretGeometry(index);
            if (geometry == null) return new Rectangle();
            Rectangle band = geometry.topBand();
            return new Rectangle(geometry.metrics().compositionCaret(band, composition, insertion), band.y, 1,
                    band.height);
        }

        void clearComposition() {
            boolean active = !composition.isEmpty() || compositionIndex >= 0;
            composition = "";
            compositionIndex = -1;
            if (!active || suppressCommit) return;
            suppressCommit = true;
            try {
                // endComposition can synchronously deliver a commit for the discarded text.
                host.endComposition();
            } finally {
                suppressCommit = false;
            }
        }

        void applyInputMethodText(InputMethodEvent event) {
            if (suppressCommit) return;
            String committed = "";
            String composed = "";
            AttributedCharacterIterator text = event.getText();
            if (text != null) {
                var buffer = new StringBuilder();
                for (char c = text.first(); c != CharacterIterator.DONE; c = text.next())
                    buffer.append(c);
                int count = Math.max(0, Math.min(event.getCommittedCharacterCount(), buffer.length()));
                committed = buffer.substring(0, count);
                composed = buffer.substring(count);
            }
            if (!committed.isEmpty()) {
                pendingIndex = -1;
                commitCharacters(committed);
            }
            if (host.selectedIndex() < 0) {
                composition = "";
                compositionIndex = -1;
            } else {
                composition = composed;
                compositionIndex = composed.isEmpty() ? -1 : host.selectedIndex();
                if (!composed.isEmpty()) pendingIndex = -1;
            }
            host.repaint();
        }

        /** One IME confirmation overwrites its encoded bytes, then the caret moves by that length. */
        private void commitCharacters(String text) {
            long index = host.selectedIndex();
            if (index < 0) return;
            TextCommit result = session.commitText(index, host.recordWidth(), host.charset(), text);
            host.invalidatePreview();
            if (result.status() == TextCommit.Status.REJECTED) return;
            if (result.byteLength() > 0) {
                long next = index + result.byteLength();
                if (next < session.size())
                    host.reveal(next);
                else
                    host.reveal(session.size() - 1);
            }
            host.dataChanged();
        }

        public Rectangle getTextLocation(TextHitInfo offset) {
            int insertion = offset == null ? composition.length()
                    : Math.clamp(offset.getInsertionIndex(), 0, composition.length());
            if (insertion > 0 && insertion < composition.length()
                    && Character.isLowSurrogate(composition.charAt(insertion)))
                insertion--;
            Rectangle caret = characterCaret(insertion);
            Point origin = host.screenOrigin();
            if (origin != null) caret.translate(origin.x, origin.y);
            return caret;
        }

        public TextHitInfo getLocationOffset(int x, int y) { return null; }

        public int getInsertPositionOffset() { return 0; }

        public AttributedCharacterIterator getCommittedText(int begin, int end,
                AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }

        public int getCommittedTextLength() { return 0; }

        public AttributedCharacterIterator getSelectedText(AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }

        public AttributedCharacterIterator cancelLatestCommittedText(
                AttributedCharacterIterator.Attribute[] attributes) {
            return null;
        }
    }
}
