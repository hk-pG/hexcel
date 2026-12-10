package jp.recordhex.ui;

import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;

import java.awt.datatransfer.Clipboard;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Binds incoming paths to new or already open tabs. */
final class ReviewFiles {
    private static final Charset MS932 = Charset.forName("MS932");

    @FunctionalInterface
    interface CreateDocument {
        ReviewDocument create(EditSession session, String label, int width, Charset charset);
    }

    private final ReviewTabs tabs;
    private final Clipboard clipboard;
    private final CreateDocument createDocument;
    private final BiConsumer<ReviewDocument, Path> applyOpeningLayout;

    ReviewFiles(ReviewTabs tabs, Clipboard clipboard, CreateDocument createDocument,
            BiConsumer<ReviewDocument, Path> applyOpeningLayout) {
        this.tabs = tabs;
        this.clipboard = clipboard;
        this.createDocument = createDocument;
        this.applyOpeningLayout = applyOpeningLayout;
    }

    /** Opens {@code path}, or selects the tab already bound to the same normalized path. */
    void openPath(Path path) throws IOException {
        Path key = path.toAbsolutePath().normalize();
        int existing = findPath(key);
        if (existing >= 0) {
            if (tabs.getSelectedIndex() != existing) tabs.select(existing);
            return;
        }
        add(ByteSource.open(key), key, key.getFileName().toString());
    }

    /** Review launch. The sample has no save path and keeps the historical width of 16. */
    void openSample() throws IOException {
        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("/samples/ms932.bin"))) {
            add(ByteSource.of(in.readAllBytes()), null, "MS932 サンプル", 16, MS932);
        }
    }

    /** Opens a supplied source with an optional file binding. */
    void openSource(ByteSource source, Path path, String label) {
        Path key = path == null ? null : path.toAbsolutePath().normalize();
        if (key != null) {
            int existing = findPath(key);
            if (existing >= 0) {
                closeQuietly(source);
                if (tabs.getSelectedIndex() != existing) tabs.select(existing);
                return;
            }
        }
        add(source, key, label);
    }

    private int findPath(Path key) {
        List<ReviewDocument> documents = tabs.documents();
        for (int i = 0; i < documents.size(); i++) {
            if (key.equals(documents.get(i).session.file())) return i;
        }
        return -1;
    }

    private void add(ByteSource source, Path path, String label) {
        ReviewDocument current = tabs.getCurrent();
        int width = current == null ? 80 : current.grid.getColumnCount();
        Charset charset = current == null ? MS932 : current.grid.charset();
        add(source, path, label, width, charset);
    }

    private void add(ByteSource source, Path path, String label, int width, Charset charset) {
        EditSession session = new EditSession(source, clipboard);
        session.bind(path);
        ReviewDocument doc = createDocument.create(session, label, width, charset);
        tabs.add(doc);
        // Adding the tab publishes its selection and synchronizes the controls first.
        applyOpeningLayout.accept(doc, path);
    }

    private static void closeQuietly(ByteSource source) {
        try {
            source.close();
        } catch (IOException ignored) {
            // The tab already open keeps its own source.
        }
    }
}
