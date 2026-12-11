package jp.hexcel.ui;

import jp.hexcel.ui.grid.GridPalette;
import jp.hexcel.ui.grid.HexGrid;

import java.awt.Container;
import java.awt.Window;
import java.util.List;
import javax.swing.JMenuBar;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/** The current look and feel and tab palette, applied on the EDT. */
final class WindowTheme {
    @FunctionalInterface
    interface Installer {
        void install(AppTheme theme) throws Exception;
    }

    record Tab(HexGrid grid, JScrollPane scroll) {
    }

    private AppTheme current;
    private Installer installer = AppTheme::install;

    WindowTheme(AppTheme current) {
        this.current = current;
    }

    static WindowTheme installInitial(AppTheme initial) throws Exception {
        try {
            initial.install();
            return new WindowTheme(initial);
        } catch (Exception ex) {
            AppTheme.LIGHT.install();
            return new WindowTheme(AppTheme.LIGHT);
        }
    }

    AppTheme current() { return current; }

    void configureInstaller(Installer installer) {
        this.installer = installer;
    }

    boolean switchTo(AppTheme next, Container host, JMenuBar bar, List<Tab> tabs) throws Exception {
        AppTheme previous = current;
        if (next == previous) return false;
        try {
            installAndRefresh(next, host, bar, tabs);
        } catch (Exception ex) {
            current = previous;
            try {
                installAndRefresh(previous, host, bar, tabs);
            } catch (Exception rollback) {
                ex.addSuppressed(rollback);
            }
            throw ex;
        }
        return true;
    }

    private void installAndRefresh(AppTheme next, Container host, JMenuBar bar, List<Tab> tabs) throws Exception {
        installer.install(next);
        current = next;
        for (Tab tab : tabs)
            tab.grid().controls().beginThemeUpdate();
        for (Window window : Window.getWindows())
            SwingUtilities.updateComponentTreeUI(window);
        SwingUtilities.updateComponentTreeUI(host);
        SwingUtilities.updateComponentTreeUI(bar);
        host.validate();
        for (Tab tab : tabs) {
            colorTab(tab.grid(), tab.scroll());
            tab.grid().controls().finishThemeUpdate();
        }
        host.revalidate();
        host.repaint();
    }

    void colorTab(HexGrid grid, JScrollPane scroll) {
        GridPalette palette = current.palette;
        grid.applyPalette(palette);
        boolean light = current == AppTheme.LIGHT;
        scroll.getViewport().setBackground(light ? UIManager.getColor("Viewport.background") : palette.BACKGROUND());
        scroll.getRowHeader().setBackground(light ? UIManager.getColor("Viewport.background") : palette.HEADER_BG());
        for (String corner : new String[] { JScrollPane.UPPER_LEFT_CORNER, JScrollPane.UPPER_RIGHT_CORNER,
                JScrollPane.LOWER_LEFT_CORNER, JScrollPane.LOWER_RIGHT_CORNER }) {
            if (light)
                scroll.setCorner(corner, null);
            else {
                JPanel panel = new JPanel();
                panel.setBackground(palette.HEADER_BG());
                scroll.setCorner(corner, panel);
            }
        }
    }
}
