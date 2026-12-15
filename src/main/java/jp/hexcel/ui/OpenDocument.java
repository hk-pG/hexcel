package jp.hexcel.ui;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.layout.LayoutField;
import jp.hexcel.ui.grid.HexGrid;

import java.nio.file.Path;
import java.util.List;
import javax.swing.JScrollPane;

/** The state retained for an open file or sample, including while its tab is hidden. */
final class OpenDocument {
    final EditSession session;
    final HexGrid grid;
    final JScrollPane scroll;
    private List<LayoutField> fields = List.of();
    String name;

    OpenDocument(EditSession session, HexGrid grid, JScrollPane scroll, String name) {
        this.session = session;
        this.grid = grid;
        this.scroll = scroll;
        this.name = name;
    }

    List<LayoutField> fields() { return fields; }

    void setFields(List<LayoutField> replacement) {
        var validated = LayoutField.validateRanges(grid.getColumnCount(), replacement);
        grid.controls().setNamedRanges(validated);
        fields = validated;
    }

    void renameFrom(Path target) {
        Path fileName = target.getFileName();
        name = fileName == null ? target.toString() : fileName.toString();
    }

    String caption() {
        return (session.dirty() ? "* " : "") + name;
    }
}
