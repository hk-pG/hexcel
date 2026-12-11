package jp.hexcel.ui;

import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.layout.LayoutStore;
import jp.hexcel.ui.grid.GridDisplay;
import jp.hexcel.ui.grid.GridDisplayDialogs;

import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import javax.swing.JFrame;
import javax.swing.JOptionPane;

/** Starts the application and supplies the window's platform dependencies. */
public final class HexcelApp {
    private HexcelApp() {}

    public static void main(String[] args) {
        ThemeStore themeStore = ThemeStore.preferences();
        GridDisplayStore displayStore = GridDisplayStore.preferences();
        WindowSettings.load(themeStore, displayStore,
                (theme, display) -> startWindow(args, themeStore, displayStore, theme, display));
    }

    private static void startWindow(String[] args, ThemeStore themeStore, GridDisplayStore displayStore,
            AppTheme initial, GridDisplay display) {
        try {
            WindowTheme theme = WindowTheme.installInitial(initial);
            JFrame frame = new JFrame();
            Clipboard board = Toolkit.getDefaultToolkit().getSystemClipboard();
            MainWindow window = new MainWindow(frame, new SwingAppDialogs(frame), new SwingLayoutDialogs(frame),
                    GridDisplayDialogs.swing(frame), board, EditSession::save, LayoutStore.defaultLocation(), theme);
            window.getViewActions().initializeSettings(themeStore, displayStore, display);
            window.start(args);
            frame.setVisible(true);
            window.getControls().focusGrid();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(null, e.toString(), "起動エラー", JOptionPane.ERROR_MESSAGE);
        }
    }
}
