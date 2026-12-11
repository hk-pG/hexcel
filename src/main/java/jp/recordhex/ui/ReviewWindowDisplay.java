package jp.recordhex.ui;

import jp.recordhex.core.EditSession;

import java.awt.BorderLayout;
import java.awt.Container;
import java.awt.Frame;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JLabel;

/** Synchronizes the window and tab captions with the current selection and edits. */
final class ReviewWindowDisplay {
    private static final String APP = "Hexcel";

    private final Container host;
    private final ReviewTabs tabs;
    private final ReviewControls controls;
    private final ReviewMenus menus;
    private final JLabel status = new JLabel("カーソル —");
    private String titleText = APP;

    ReviewWindowDisplay(Container host, ReviewTabs tabs, ReviewControls controls, ReviewMenus menus) {
        this.host = host;
        this.tabs = tabs;
        this.controls = controls;
        this.menus = menus;
    }

    void addStatus() {
        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        host.add(status, BorderLayout.SOUTH);
    }

    void applySelection() {
        controls.reflect();
        refreshWindow();
        controls.focusGrid();
    }

    void reflectSavedLayout() {
        updateActions();
        controls.reflect();
    }

    void refresh(EditSession session) {
        List<ReviewDocument> documents = tabs.documents();
        for (int index = 0; index < documents.size(); index++) {
            ReviewDocument doc = documents.get(index);
            if (doc.session != session) continue;
            tabs.refresh(index);
            if (doc == tabs.getCurrent()) refreshWindow();
            return;
        }
    }

    void refreshWindow() {
        title();
        updateActions();
    }

    private void title() {
        ReviewDocument current = tabs.getCurrent();
        titleText = current == null ? APP : current.caption() + " — " + APP;
        if (host instanceof Frame frame) frame.setTitle(titleText);
    }

    void updateActions() {
        ReviewDocument current = tabs.getCurrent();
        HexGrid grid = current == null ? null : current.grid;
        boolean enabled = grid != null;
        status.setText(enabled ? grid.navigation().positionSummary() : "カーソル —");
        controls.setPreviewEnabled(enabled);
        menus.updateActions(enabled, enabled && grid.navigation().hasLogicalSelection());
    }

    String titleText() { return titleText; }
}
