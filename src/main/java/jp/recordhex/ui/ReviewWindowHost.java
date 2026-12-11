package jp.recordhex.ui;

import java.awt.BorderLayout;
import java.awt.Container;
import java.awt.Frame;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.swing.JFrame;
import javax.swing.WindowConstants;

/** Installs the window's Swing components and connects the host's events. */
final class ReviewWindowHost {
    private final Container host;

    ReviewWindowHost(Container host) {
        this.host = host;
    }

    void install(ReviewControls controls, ReviewTabs tabs, ReviewMenus menus, ReviewWindowDisplay display,
            BooleanSupplier closeAll, Consumer<List<Path>> openDropped) {
        host.setLayout(new BorderLayout());
        host.add(controls.getPanel(), BorderLayout.NORTH);
        host.add(tabs.getPane(), BorderLayout.CENTER);
        display.addStatus();
        if (host instanceof JFrame frame) {
            frame.setJMenuBar(menus.getBar());
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            ReviewWindowKeys.reserveCtrlTab(frame);
            ReviewWindowKeys.reserveCtrlTab(frame.getRootPane());
            frame.addWindowListener(new WindowAdapter() {
                public void windowClosing(WindowEvent e) {
                    if (closeAll.getAsBoolean()) frame.dispose();
                }
            });
        }
        FileDrop.install(host, openDropped);
        FileDrop.install(tabs.getPane(), openDropped);
        display.refreshWindow();
    }

    void sizeForStartup() {
        if (host instanceof Window window) {
            window.setSize(1080, 400);
            if (window instanceof Frame frame) frame.setLocationByPlatform(true);
        }
    }
}
