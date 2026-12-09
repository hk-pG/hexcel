package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.RecordSearch;
import jp.recordhex.core.RecordText;

import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.function.IntSupplier;
import javax.swing.SwingUtilities;

/** One tab's query, current hit, and EDT search progression. */
final class GridSearch {
    private final EditSession session;
    private final IntSupplier recordWidth;
    private final LongConsumer reveal;
    private final Runnable repaint;
    private String query = "";
    private boolean textMode = true;
    private byte[] needle;
    private long currentHit = -1;
    private long runId;
    private boolean searching;
    private int budget = 32 * 1024;
    private Runnable chunkHook = () -> {
    };
    private Runnable beforeFound = () -> {
    };
    private RuntimeException searchFailure;

    GridSearch(EditSession session, IntSupplier recordWidth, LongConsumer reveal, Runnable repaint) {
        this.session = session;
        this.recordWidth = recordWidth;
        this.reveal = reveal;
        this.repaint = repaint;
    }

    String getQuery() { return query; }

    boolean isHex() { return !textMode; }

    /**
     * Installs the compiled query and reports whether the bytes or mode changed.
     * Equal bytes in the same mode keep the current hit. A change clears it and
     * lets the caller invalidate paint coverage before aborting the walk.
     */
    boolean updateQuery(String text, boolean hex, Charset charset) {
        String nextQuery = text == null ? "" : text;
        boolean nextText = !hex;
        byte[] next = compile(nextQuery, hex, charset);
        if (nextText == textMode && Arrays.equals(next, needle)) {
            query = nextQuery;
            return false;
        }
        query = nextQuery;
        textMode = nextText;
        needle = next;
        clearCurrentHit();
        return true;
    }

    void setBudget(int budget) { this.budget = Math.max(1, budget); }

    void setChunkHook(Runnable hook) {
        chunkHook = hook == null ? () -> {
        } : hook;
    }

    void setBeforeMatch(Runnable hook) {
        beforeFound = hook == null ? () -> {
        } : hook;
    }

    boolean isRunning() { return searching; }

    RuntimeException getFailure() { return searchFailure; }

    long getCurrentHit() { return currentHit; }

    /** Read-only bytes for paint matching and its identity-based cache key. */
    byte[] needle() { return needle; }

    private byte[] compile(String text, boolean hex, Charset charset) {
        if (hex) return RecordSearch.parseHex(text);
        if (text.isEmpty()) return null;
        byte[] encoded = RecordText.encode(text, charset);
        return encoded == null || encoded.length == 0 ? null : encoded;
    }

    void clearCurrentHit() { currentHit = -1; }

    void abortSearch() {
        runId++;
        searching = false;
    }

    void find(boolean forward, Runnable cancelInput, LongSupplier caret) {
        if (needle == null || needle.length == 0 || recordWidth.getAsInt() == 0 || session.size() == 0) return;
        cancelInput.run();
        searchFailure = null;
        long anchor = caret.getAsLong();
        long origin = forward ? forwardOrigin(anchor) : backwardOrigin(anchor);
        Run run = new Run(forward, origin);
        searching = true;
        SwingUtilities.invokeLater(run::step);
    }

    /** Forward includes the caret unless it is already the active hit, which then starts on the next byte. */
    private long forwardOrigin(long anchor) {
        if (anchor < 0) return 0;
        if (anchor != currentHit) return anchor;
        return anchor == Long.MAX_VALUE ? anchor : anchor + 1;
    }

    /** Backward includes the caret unless it is already the active hit. No caret starts at the last byte. */
    private long backwardOrigin(long anchor) {
        if (anchor < 0) return session.size() - 1;
        if (anchor == currentHit) return anchor - 1;
        return anchor;
    }

    private final class Run {
        final long id = ++runId;
        final byte[] needle = GridSearch.this.needle;
        final int width = recordWidth.getAsInt();
        final long revision = session.revision();
        final boolean text = textMode;
        final boolean forward;
        final long origin;
        long cursor;
        boolean wrapping;

        Run(boolean forward, long origin) {
            this.forward = forward;
            this.origin = origin;
            this.cursor = origin;
        }

        private boolean same() {
            return id == runId
                    && revision == session.revision()
                    && width == recordWidth.getAsInt()
                    && needle == GridSearch.this.needle
                    && text == textMode;
        }

        private void step() {
            try {
                if (!same()) {
                    retire();
                    return;
                }
                chunkHook.run();
                if (!same()) {
                    retire();
                    return;
                }
                if (forward)
                    stepForward();
                else
                    stepBackward();
            } catch (RuntimeException e) {
                retire();
                searchFailure = e;
                throw e;
            }
        }

        private void stepForward() {
            long size = session.size();
            long end = wrapping ? Math.min(Math.max(origin, 0), size) : size;
            if (!walkForward(end)) return;
            if (!wrapping && origin > 0) {
                wrapping = true;
                cursor = 0;
                SwingUtilities.invokeLater(this::step);
                return;
            }
            miss();
        }

        private void stepBackward() {
            long size = session.size();
            if (!wrapping) {
                if (!walkBackward(0)) return;
                if (size > 0 && origin < size - 1) {
                    wrapping = true;
                    cursor = size - 1;
                    SwingUtilities.invokeLater(this::step);
                    return;
                }
                miss();
                return;
            }
            if (!walkBackward(origin + 1)) return;
            miss();
        }

        /** One budgeted forward segment. False when it found, queued more, or was interrupted. */
        private boolean walkForward(long end) {
            if (cursor >= end) return true;
            var scanned = RecordSearch.forward(session, width, needle, cursor, end, budget,
                    beforeFound, () -> !same());
            return advance(scanned);
        }

        /** One budgeted backward segment. False when it found, queued more, or was interrupted. */
        private boolean walkBackward(long low) {
            if (cursor < low) return true;
            var scanned = RecordSearch.backward(session, width, needle, cursor, low, budget,
                    beforeFound, () -> !same());
            return advance(scanned);
        }

        /** Applies a segment result. True only when the walk should continue at the next boundary. */
        private boolean advance(RecordSearch.Step scanned) {
            if (!same() || scanned.status() == RecordSearch.Status.CANCELLED) {
                retire();
                return false;
            }
            if (scanned.status() == RecordSearch.Status.FOUND) {
                apply(scanned.match());
                return false;
            }
            if (scanned.status() == RecordSearch.Status.MORE) {
                cursor = scanned.resume();
                SwingUtilities.invokeLater(this::step);
                return false;
            }
            return true;
        }

        private void apply(long match) {
            if (!same()) {
                retire();
                return;
            }
            currentHit = match;
            retire();
            reveal.accept(match);
            repaint.run();
        }

        private void miss() {
            if (!same()) {
                retire();
                return;
            }
            currentHit = -1;
            retire();
            repaint.run();
        }

        private void retire() {
            if (id == runId) searching = false;
        }
    }
}
