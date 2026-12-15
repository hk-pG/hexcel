package jp.hexcel.ui;

import java.awt.BorderLayout;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import jp.hexcel.core.layout.LayoutExport;

/** Native destination chooser and an application-modal, cooperatively cancellable export. */
final class SwingLayoutExport {
    private SwingLayoutExport() {}

    static Charset chooseCharset(Frame owner, Charset current, int width) {
        JComboBox<String> choices = new JComboBox<>(new String[] { "MS932", "UTF-8" });
        choices.setEditable(true);
        choices.setSelectedItem(current.name());
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.add(new JLabel("現在のレコード長（" + width + "バイト）でタブ全体を区切って出力します。"), BorderLayout.NORTH);
        panel.add(new JLabel("確定済みの未保存編集も含みます。出力はUTF-8のTSVです。"), BorderLayout.SOUTH);
        JLabel charsetLabel = new JLabel("入力文字コード");
        charsetLabel.setLabelFor(choices);
        panel.add(charsetLabel, BorderLayout.WEST);
        panel.add(choices, BorderLayout.CENTER);
        while (JOptionPane.showConfirmDialog(owner, panel, "TSVエクスポート",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                return Charset.forName(choices.getEditor().getItem().toString().strip());
            } catch (IllegalCharsetNameException | UnsupportedCharsetException invalid) {
                JOptionPane.showMessageDialog(owner, "利用できる入力文字コードを指定してください。",
                        "文字コードを確認", JOptionPane.ERROR_MESSAGE);
            }
        }
        return null;
    }

    static Path chooseDestination(Frame owner, Path suggestion) {
        FileDialog dialog = new FileDialog(owner, "TSVの出力先", FileDialog.SAVE);
        try {
            if (suggestion.getParent() != null) dialog.setDirectory(suggestion.getParent().toString());
            dialog.setFile(suggestion.getFileName().toString());
            dialog.setVisible(true);
            File[] files = dialog.getFiles();
            return files.length == 0 ? null : files[0].toPath();
        } finally {
            dialog.dispose();
        }
    }

    static LayoutExport.Result run(Frame owner, LayoutDialogs.ExportTask task) throws IOException {
        JDialog dialog = new JDialog(owner, "TSVエクスポート中", true);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        JProgressBar progress = new JProgressBar();
        progress.setStringPainted(true);
        JButton cancel = new JButton("キャンセル");
        AtomicBoolean cancelled = new AtomicBoolean();
        Runnable requestCancel = () -> {
            cancelled.set(true);
            cancel.setEnabled(false);
            progress.setString("キャンセル中…");
        };
        cancel.addActionListener(e -> requestCancel.run());
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) { requestCancel.run(); }
        });
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.add(new JLabel("書き出し中はタブを編集・保存・終了できません。"), BorderLayout.NORTH);
        panel.add(progress, BorderLayout.CENTER);
        panel.add(cancel, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);

        SwingWorker<LayoutExport.Result, Void> worker = new SwingWorker<>() {
            @Override
            protected LayoutExport.Result doInBackground() throws IOException {
                return task.run(cancelled::get, (completed, total) -> setProgress(percent(completed, total)));
            }

            @Override
            protected void done() { dialog.dispose(); }
        };
        worker.addPropertyChangeListener(event -> {
            if ("progress".equals(event.getPropertyName())) progress.setValue((int) event.getNewValue());
        });
        worker.execute();
        dialog.setVisible(true);
        return completedResult(worker);
    }

    private static LayoutExport.Result completedResult(SwingWorker<LayoutExport.Result, Void> worker)
            throws IOException {
        try {
            return worker.get(); // done() closes the dialog only after output or cancellation cleanup.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("TSVエクスポートの結果を取得できませんでした。", interrupted);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof CancellationException cancelFailure) throw cancelFailure;
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw new IOException(cause);
        }
    }

    static int percent(long completed, long total) {
        if (completed == total) return 100;
        return Math.min(99, (int) (100.0 * completed / total));
    }
}
