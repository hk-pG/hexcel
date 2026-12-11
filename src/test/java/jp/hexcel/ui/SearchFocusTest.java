package jp.hexcel.ui;

import jp.hexcel.ui.grid.GridDisplayDialogs;
import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.io.RandomAccessFile;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class SearchFocusTest {
    @Test
    void typingAfterScrollAndFindStaysInSearch(@TempDir Path dir) throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a desktop or Xvfb");
        Path path = dir.resolve("large.bin");
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            file.setLength(30_000_000);
        }
        var frame = new JFrame();
        var holder = new MainWindowFixture[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                var app = new MainWindowFixture(frame, new SwingAppDialogs(frame), new SwingLayoutDialogs(frame),
                        GridDisplayDialogs.swing(frame), new Clipboard("test"),
                        jp.hexcel.core.layout.LayoutStore.inMemory());
                holder[0] = app;
                try {
                    app.openPath(path);
                } catch (java.io.IOException ex) {
                    throw new java.io.UncheckedIOException(ex);
                }
                frame.setSize(1080, 400);
                frame.setVisible(true);
                var bar = app.scrollAt(0).getVerticalScrollBar();
                bar.setValue(bar.getMaximum());
                app.grid().requestFocusInWindow();
            });
            Robot robot = new Robot();
            robot.setAutoDelay(35);
            robot.waitForIdle();
            Point[] gridAt = new Point[1];
            JTextField[] search = new JTextField[1];
            Point[] at = new Point[1];
            SwingUtilities.invokeAndWait(() -> {
                gridAt[0] = holder[0].scrollAt(0).getViewport().getLocationOnScreen();
                var controls = (JPanel) ((BorderLayout) frame.getContentPane().getLayout())
                        .getLayoutComponent(BorderLayout.NORTH);
                for (Component c : controls.getComponents()) {
                    if (c instanceof JLabel l && "検索".equals(l.getText())) {
                        search[0] = (JTextField) l.getLabelFor();
                        at[0] = search[0].getLocationOnScreen();
                    }
                }
            });
            assertNotNull(search[0], "search field");
            click(robot, gridAt[0]);
            awaitFocus(holder[0].grid());
            click(robot, at[0]);
            awaitFocus(search[0]);
            for (int key : new int[] { KeyEvent.VK_H, KeyEvent.VK_I, KeyEvent.VK_T, KeyEvent.VK_MINUS,
                    KeyEvent.VK_A, KeyEvent.VK_A, KeyEvent.VK_ENTER }) {
                robot.keyPress(key);
                robot.keyRelease(key);
            }
            robot.waitForIdle();
            awaitFocus(search[0]);
            for (int i = 0; i < 2; i++) {
                robot.keyPress(KeyEvent.VK_B);
                robot.keyRelease(KeyEvent.VK_B);
            }
            robot.waitForIdle();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("hit-aabb", holder[0].searchText().toLowerCase(Locale.ROOT));
                assertFalse(holder[0].session().dirty());
                holder[0].grid().requestFocusInWindow();
            });
            robot.waitForIdle();
            awaitFocus(holder[0].grid());
            int mod = MainWindowKeys.menuShortcutMask() == InputEvent.META_DOWN_MASK ? KeyEvent.VK_META
                    : KeyEvent.VK_CONTROL;
            robot.keyPress(mod);
            robot.keyPress(KeyEvent.VK_F);
            robot.keyRelease(KeyEvent.VK_F);
            robot.keyRelease(mod);
            awaitFocus(search[0]);
            robot.keyPress(KeyEvent.VK_A);
            robot.keyRelease(KeyEvent.VK_A);
            robot.waitForIdle();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("a", holder[0].searchText().toLowerCase(Locale.ROOT));
                assertFalse(holder[0].session().dirty());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (holder[0] != null) holder[0].grid().escape();
                frame.dispose();
            });
            if (holder[0] != null) holder[0].session().close();
        }
    }

    private static void click(Robot robot, Point location) {
        robot.mouseMove(location.x + 5, location.y + 5);
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
    }

    /** Native focus can arrive after the AWT event queue has become idle. */
    private static void awaitFocus(Component target) throws Exception {
        long start = System.nanoTime();
        boolean[] focused = { false };
        do {
            SwingUtilities.invokeAndWait(() -> focused[0] = target.isFocusOwner());
            if (focused[0]) return;
            Thread.sleep(20);
        } while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5));
        fail("Did not receive keyboard focus: " + target.getClass().getSimpleName());
    }
}
