package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.LayoutField;

import java.nio.file.Path;
import java.util.List;
import javax.swing.JScrollPane;

/** The state retained for an open file or sample, including while its tab is hidden. */
final class ReviewDocument {
    final EditSession session;
    final HexGrid grid;
    final JScrollPane scroll;
    List<LayoutField> fields = List.of();
    String name;

    ReviewDocument(EditSession session, HexGrid grid, JScrollPane scroll, String name) {
        this.session = session;
        this.grid = grid;
        this.scroll = scroll;
        this.name = name;
    }

    void renameFrom(Path target) {
        Path fileName = target.getFileName();
        name = fileName == null ? target.toString() : fileName.toString();
    }

    String caption() {
        return (session.dirty() ? "* " : "") + name;
    }
}
