package jp.recordhex.ui;

import jp.recordhex.core.AtomicReplaceException;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import jp.recordhex.core.PasteResult;

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

public final class ReviewApp {
    private final JFrame frame = new JFrame();
    private final JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING));
    private final JTextField width = new JTextField("16", 6);
    private final JComboBox<String> encoding = new JComboBox<>(new String[] {"MS932", "UTF-8"});
    private final JTextField searchBox = new JTextField(12);
    private final JComboBox<String> searchMode = new JComboBox<>(new String[] {"文字列", "Hex"});
    private final JScrollPane scroll = new JScrollPane();
    private EditSession session;
    private HexGrid grid;
    private Path file;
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
        action(file, "上書き保存", KeyEvent.VK_S, shortcut, this::save);
        action(file, "別名保存…", KeyEvent.VK_S, shortcut | InputEvent.SHIFT_DOWN_MASK, this::saveAs);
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
        controls.add(new JLabel("検索"));
        controls.add(searchBox);
        controls.add(searchMode);
        searchBox.setToolTipText("Enter か F3 で次、Shift+F3 で前。Esc で探索を中断");
        searchBox.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { pushSearch(); }
            public void removeUpdate(DocumentEvent e) { pushSearch(); }
            public void changedUpdate(DocumentEvent e) { pushSearch(); }
        });
        searchBox.addActionListener(e -> {
            pushSearch();
            if (grid == null) return;
            grid.findNext();
            grid.requestFocusInWindow();
        });
        searchMode.addActionListener(e -> {
            pushSearch();
            if (grid != null) grid.requestFocusInWindow();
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
            replace(ByteSource.open(path), path, path.getFileName().toString(), 80);
        } else {
            try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("/samples/ms932.bin"))) {
                replace(ByteSource.of(in.readAllBytes()), null, "MS932 サンプル", 16);
            }
        }
        frame.setSize(1080, 400);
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
            replace(ByteSource.open(files[0].toPath()), files[0].toPath(), files[0].getName(), grid.getColumnCount());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, ex.toString(), "読み込みエラー", JOptionPane.ERROR_MESSAGE);
        }
    }

    private boolean allowDiscard() {
        return !session.dirty() || JOptionPane.showConfirmDialog(frame,
                "このレビュー版での編集内容を破棄しますか？", "編集内容の確認",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    private void save() {
        if (file == null) {
            saveAs();
            return;
        }
        writeTo(file);
    }

    private void saveAs() {
        FileDialog dialog = new FileDialog(frame, "別名で保存", FileDialog.SAVE);
        if (file != null) {
            Path parent = file.getParent();
            if (parent != null) dialog.setDirectory(parent.toString());
            dialog.setFile(file.getFileName().toString());
        }
        dialog.setVisible(true);
        File[] files = dialog.getFiles();
        dialog.dispose();
        if (files.length == 0) return;
        Path target = files[0].toPath();
        if (Files.exists(target) && !confirmOverwrite(target)) return;
        writeTo(target);
    }

    private boolean confirmOverwrite(Path target) {
        return JOptionPane.showConfirmDialog(frame,
                target.getFileName() + " は既にあります。上書きしますか？",
                "上書きの確認", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    private void writeTo(Path target) {
        grid.prepareSave();
        try {
            session.save(target);
            file = session.file();
            name = target.getFileName().toString();
        } catch (AtomicReplaceException ex) {
            if (offerSaveAs()) saveAs();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame, ex.toString(), "保存エラー", JOptionPane.ERROR_MESSAGE);
        } finally {
            grid.repaint();
            title();
        }
    }

    private boolean offerSaveAs() {
        return JOptionPane.showConfirmDialog(frame,
                "この場所ではファイルを原子的に置き換えられません。元のファイルと編集内容はそのままです。別名で保存しますか？",
                "保存できません", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    private void replace(ByteSource source, Path path, String label, int recordWidth) {
        closeSession();
        session = new EditSession(source, Toolkit.getDefaultToolkit().getSystemClipboard());
        session.bind(path);
        file = session.file();
        name = label;
        grid = new HexGrid(session, recordWidth, selectedCharset(), this::title);
        grid.setNotice(this::showPasteNotice);
        pushSearch();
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

    private void pushSearch() {
        if (grid != null) grid.setSearch(searchBox.getText(), "Hex".equals(searchMode.getSelectedItem()));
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
