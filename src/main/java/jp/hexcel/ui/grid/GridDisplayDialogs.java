package jp.hexcel.ui.grid;

import java.awt.Dimension;
import java.awt.Frame;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.Toolkit;
import javax.swing.JOptionPane;

@FunctionalInterface
public interface GridDisplayDialogs {
    GridDisplayDialogs NONE = (current, fonts) -> null;

    static GridDisplayDialogs swing(Frame frame) { return new SwingGridDisplayDialogs(frame); }

    /**
     * Grid display settings (band height, font). Returns the confirmed settings or null
     * when the user cancels; a cancel must leave the current settings untouched.
     * {@code fonts} lists the families offered for the data cells.
     */
    GridDisplay chooseGridDisplay(GridDisplay current, GridFonts fonts);
}

final class SwingGridDisplayDialogs implements GridDisplayDialogs {
    private final Frame frame;

    SwingGridDisplayDialogs(Frame frame) {
        this.frame = frame;
    }

    @Override
    public GridDisplay chooseGridDisplay(GridDisplay current, GridFonts fonts) {
        GridSettingsPanel panel = new GridSettingsPanel(current, fonts);
        GraphicsConfiguration screen = frame.getGraphicsConfiguration();
        Rectangle bounds = screen.getBounds();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(screen);
        // Leave room for the confirmation buttons, title bar and platform decorations.
        var scroll = panel.scrollPane(new Dimension(
                Math.max(1, bounds.width - insets.left - insets.right - 80),
                Math.max(1, bounds.height - insets.top - insets.bottom - 120)));
        int result = JOptionPane.showConfirmDialog(frame, scroll, "グリッド表示設定",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return result == JOptionPane.OK_OPTION ? panel.value() : null;
    }
}
