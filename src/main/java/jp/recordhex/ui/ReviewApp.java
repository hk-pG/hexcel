package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.LayoutStore;

import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import javax.swing.JFrame;
import javax.swing.JOptionPane;

/** Starts the application and supplies the window's platform dependencies. */
public final class ReviewApp {
    private ReviewApp() {}

    public static void main(String[] args) {
        ThemeStore themeStore = ThemeStore.preferences();
        GridDisplayStore displayStore = GridDisplayStore.preferences();
        ReviewSettings.load(themeStore, displayStore,
                (theme, display) -> startWindow(args, themeStore, displayStore, theme, display));
    }

    private static void startWindow(String[] args, ThemeStore themeStore, GridDisplayStore displayStore,
            AppTheme initial, GridDisplay display) {
        try {
            ReviewTheme theme = ReviewTheme.installInitial(initial);
            JFrame frame = new JFrame();
            Clipboard board = Toolkit.getDefaultToolkit().getSystemClipboard();
            ReviewWindow window = new ReviewWindow(frame, new SwingReviewDialogs(frame), new SwingLayoutDialogs(frame),
                    new SwingGridDisplayDialogs(frame), board, EditSession::save, LayoutStore.defaultLocation(), theme);
            window.getViewActions().initializeSettings(themeStore, displayStore, display);
            window.start(args);
            frame.setVisible(true);
            window.getControls().focusGrid();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(null, e.toString(), "起動エラー", JOptionPane.ERROR_MESSAGE);
        }
    }
}
