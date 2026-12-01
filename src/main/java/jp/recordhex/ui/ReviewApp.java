package jp.recordhex.ui;

import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.Objects;
import javax.swing.*;

public final class ReviewApp {
    private final JFrame frame = new JFrame();
    private final JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING));
    private final JTextField width = new JTextField("16", 6);
    private final JComboBox<String> encoding = new JComboBox<>(new String[] {"MS932", "UTF-8"});
    private final JScrollPane scroll = new JScrollPane();
    private EditSession session;
    private HexGrid grid;
    private String name;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                new ReviewApp().start(args);
            } catch (Exception e) {
                JOptionPane.showMessageDialog(null, e.toString(), "起動エラー", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    private void start(String[] args) throws IOException {
        JMenuBar bar = new JMenuBar();
        JMenu file = new JMenu("ファイル");
        JMenu edit = new JMenu("編集");
        int shortcut = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        action(file, "開く…", KeyEvent.VK_O, shortcut, this::open);
        action(edit, "元に戻す", KeyEvent.VK_Z, shortcut, () -> grid.history(false));
        action(edit, "やり直す", KeyEvent.VK_Z, shortcut | InputEvent.SHIFT_DOWN_MASK, () -> grid.history(true));
        action(edit, "コピー", KeyEvent.VK_C, shortcut, () -> grid.copy());
        action(edit, "貼り付け", KeyEvent.VK_V, shortcut, () -> grid.paste());
        JMenuItem insertRow = edit.add("行を挿入");
        insertRow.addActionListener(e -> grid.insertRecord());
        bar.add(file);
        bar.add(edit);
        frame.setJMenuBar(bar);
        controls.add(new JLabel("レコード長（バイト）"));
        controls.add(width);
        width.addActionListener(e -> {
            try {
                int value = Integer.parseInt(width.getText().strip());
                if (value < 1 || value > 16384) throw new NumberFormatException();
                grid.rewrap(value);
                grid.requestFocusInWindow();
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(frame, "1〜16384 の整数を入力してください。");
            }
            width.setText(Integer.toString(grid.getColumnCount()));
        });
        controls.add(new JLabel("文字コード"));
        controls.add(encoding);
        encoding.addActionListener(e -> {
            if (grid == null) return;
            grid.setCharset(selectedCharset());
            grid.requestFocusInWindow();
        });
        frame.add(controls, BorderLayout.NORTH);
        frame.add(scroll, BorderLayout.CENTER);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                if (allowDiscard()) {
                    closeSession();
                    frame.dispose();
                }
            }
        });
        if (args.length > 0) {
            Path path = Path.of(args[0]);
            replace(ByteSource.open(path), path.getFileName().toString(), 80);
        } else {
            try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("/samples/ms932.bin"))) {
                replace(ByteSource.of(in.readAllBytes()), "MS932 サンプル", 16);
            }
        }
        frame.setSize(880, 400);
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        grid.requestFocusInWindow();
    }

    private void action(JMenu menu, String label, int key, int modifier, Runnable run) {
        JMenuItem item = menu.add(label);
        item.setAccelerator(KeyStroke.getKeyStroke(key, modifier));
        item.addActionListener(e -> run.run());
    }

    private void open() {
        FileDialog dialog = new FileDialog(frame, "ファイルを開く", FileDialog.LOAD);
        dialog.setVisible(true);
        File[] files = dialog.getFiles();
        dialog.dispose();
        if (files.length == 0 || !allowDiscard()) return;
        try {
            replace(ByteSource.open(files[0].toPath()), files[0].getName(), grid.getColumnCount());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, ex.toString(), "読み込みエラー", JOptionPane.ERROR_MESSAGE);
        }
    }

    private boolean allowDiscard() {
        return !session.dirty() || JOptionPane.showConfirmDialog(frame,
                "このレビュー版での編集内容を破棄しますか？", "編集内容の確認",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    private void replace(ByteSource source, String label, int recordWidth) {
        closeSession();
        session = new EditSession(source, Toolkit.getDefaultToolkit().getSystemClipboard());
        name = label;
        grid = new HexGrid(session, recordWidth, selectedCharset(), this::title);
        grid.setNotice(this::showPasteNotice);
        width.setText(Integer.toString(recordWidth));
        scroll.setViewportView(grid);
        title();
        grid.requestFocusInWindow();
    }

    private void showPasteNotice(PasteResult result) {
        String message = result.message();
        if (message == null) return;
        int type = result.kind() == PasteResult.Kind.APPLIED
                ? JOptionPane.WARNING_MESSAGE : JOptionPane.ERROR_MESSAGE;
        JOptionPane.showMessageDialog(frame, message, "貼り付け", type);
    }

    private Charset selectedCharset() {
        return Charset.forName(encoding.getSelectedItem().toString());
    }

    private void title() {
        frame.setTitle((session.dirty() ? "* " : "") + name + " — Record Hex Editor（操作レビュー版）");
    }

    private void closeSession() {
        if (session != null) {
            try {
                session.close();
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(frame, ex.toString());
            }
        }
    }
}
