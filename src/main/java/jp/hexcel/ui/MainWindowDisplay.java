package jp.hexcel.ui;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.ui.grid.HexGrid;

import java.awt.BorderLayout;
import java.awt.Container;
import java.awt.Frame;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

/** Synchronizes the window and tab captions with the current selection and edits. */
final class MainWindowDisplay {
    private static final String APP = "Hexcel";

    private final Container host;
    private final DocumentTabs tabs;
    private final WindowControls controls;
    private final AppMenus menus;
    private final JLabel status = new JLabel("カーソル —");
    private final JTextArea rangeDetails = new JTextArea(2, 1);
    private String titleText = APP;

    MainWindowDisplay(Container host, DocumentTabs tabs, WindowControls controls, AppMenus menus) {
        this.host = host;
        this.tabs = tabs;
        this.controls = controls;
        this.menus = menus;
    }

    void addStatus() {
        // The grid stays put as the selection crosses gaps, long names or several fields.
        JPanel footer = new JPanel(new BorderLayout(8, 4));
        footer.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        JLabel label = new JLabel("選択項目");
        label.setLabelFor(rangeDetails);
        rangeDetails.setEditable(false);
        rangeDetails.setLineWrap(true);
        rangeDetails.getAccessibleContext().setAccessibleName(label.getText());
        MainWindowKeys.reserveCtrlTab(rangeDetails);
        JScrollPane details = new JScrollPane(rangeDetails, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        details.setBorder(null);
        footer.add(label, BorderLayout.WEST);
        footer.add(details, BorderLayout.CENTER);
        footer.add(status, BorderLayout.SOUTH);
        host.add(footer, BorderLayout.SOUTH);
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
        List<OpenDocument> documents = tabs.documents();
        for (int index = 0; index < documents.size(); index++) {
            OpenDocument doc = documents.get(index);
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
        OpenDocument current = tabs.getCurrent();
        titleText = current == null ? APP : current.caption() + " — " + APP;
        if (host instanceof Frame frame) frame.setTitle(titleText);
    }

    void updateActions() {
        OpenDocument current = tabs.getCurrent();
        HexGrid grid = current == null ? null : current.grid;
        boolean enabled = grid != null;
        status.setText(enabled ? grid.controls().getPositionSummary() : "カーソル —");
        String selected = enabled ? grid.controls().getSelectedRangeText() : "";
        String text = selected.isEmpty() ? "—" : selected;
        if (!text.equals(rangeDetails.getText())) {
            rangeDetails.setText(text);
            rangeDetails.setCaretPosition(0);
        }
        controls.setPreviewEnabled(enabled);
        menus.updateActions(enabled, enabled && grid.controls().isLogicalSelectionPresent());
    }

    /** Summarizes a successful multi-cell paste until the next normal selection/status update. */
    void showPasteStatus(String message) {
        status.setText(status.getText() + "  ｜  " + message);
    }

    String titleText() { return titleText; }
}
