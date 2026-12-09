package jp.recordhex.ui;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.prefs.Preferences;
import javax.swing.SwingUtilities;

/** Orders preference writes off the EDT and lets queued writes finish when the window closes. */
final class SettingsPersistence {
    private static final ThreadPoolExecutor WRITES = new ThreadPoolExecutor(
            0, 1, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
            Thread.ofPlatform().name("hexcel-preferences").daemon(false).factory());

    private SettingsPersistence() {
    }

    @FunctionalInterface
    interface Writer {
        void write(String value) throws Exception;
    }

    static void save(Writer writer, String value, Consumer<Exception> onFailure) {
        WRITES.execute(() -> {
            try {
                writer.write(value);
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> onFailure.accept(ex));
            }
        });
    }

    static void write(Preferences prefs, String key, String value) throws Exception {
        String previous = prefs.get(key, null);
        prefs.put(key, value);
        try {
            prefs.flush();
        } catch (Exception failure) {
            try {
                if (previous == null)
                    prefs.remove(key);
                else
                    prefs.put(key, previous);
                prefs.flush();
            } catch (Exception rollback) {
                failure.addSuppressed(rollback);
                throw new IllegalStateException("以前の保存値の復元も確認できません。", failure);
            }
            throw failure;
        }
    }
}
