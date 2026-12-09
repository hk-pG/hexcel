package jp.recordhex.ui;

import jp.recordhex.core.AtomicReplaceException;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import jp.recordhex.core.LayoutField;
import jp.recordhex.core.LayoutLoad;
import jp.recordhex.core.LayoutStore;
import jp.recordhex.core.PasteResult;
import jp.recordhex.core.SavedLayout;
import jp.recordhex.ui.ReviewDialogs.CloseChoice;

import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * One window, one tab per file. Each tab keeps its own session, grid, and scroll pane, so a
 * switch does not rebuild the caret, the rectangle, the scroll, the search, or the undo stack.
 */
public final class ReviewApp {
    private static final String APP = "Hexcel";
    private static final Charset MS932 = Charset.forName("MS932");

    private final Container host;
    private final ReviewDialogs dialogs;
    private final Clipboard clipboard;
    private final SaveFile saveFile;

    @FunctionalInterface
    interface SaveFile {
        void save(EditSession session, Path target) throws IOException;
    }

    private final JMenuBar bar = new JMenuBar();
    private final List<JMenuItem> documentActions = new ArrayList<>();
    private final JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEADING));
    private final JTextField width = new JTextField("80", 6);
    private final JComboBox<String> encoding = new JComboBox<>(new String[] { "MS932", "UTF-8" });
    private final JToggleButton preview = new JToggleButton("文字プレビュー", true);
    private final JTextField searchBox = new JTextField(12);
    private final JComboBox<String> searchMode = new JComboBox<>(new String[] { "文字列", "Hex" });
    private JMenuItem deleteRecordItem;
    private final JLabel status = new JLabel("カーソル —");
    private final JTabbedPane tabs = new JTabbedPane();
    private final List<Doc> docs = new ArrayList<>();
    /** Per-user saved layouts; storage is injectable. View-only, independent of data save. */
    private final LayoutStore layouts;
    private AppTheme theme = AppTheme.LIGHT;
    private ThemeStore themeStore;
    private GridDisplay display = GridDisplay.SYSTEM;
    private GridDisplayStore displayStore;
    private GridFonts fonts = GridFonts.system();
    private final JRadioButtonMenuItem lightTheme = new JRadioButtonMenuItem("ライト", true);
    private final JRadioButtonMenuItem darkTheme = new JRadioButtonMenuItem("ダーク");

    @FunctionalInterface
    interface ThemeInstaller {
        void install(AppTheme theme) throws Exception;
    }

    private long displaySave;
    private long themeSave;
    private ThemeInstaller themeInstaller = AppTheme::install;
    private Doc current;
    private boolean adjusting;
    private boolean syncing;
    private String titleText = APP;

    public static void main(String[] args) {
        ThemeStore themeStore = ThemeStore.preferences();
        GridDisplayStore displayStore = GridDisplayStore.preferences();
        loadSettings(themeStore, displayStore,
                (theme, display) -> startWindow(args, themeStore, displayStore, theme, display));
    }

    static void loadSettings(ThemeStore themes, GridDisplayStore displays,
            java.util.function.BiConsumer<AppTheme, GridDisplay> onLoaded) {
        Thread.ofPlatform().name("hexcel-startup-settings").start(() -> {
            AppTheme theme = ThemeStore.load(themes);
            GridDisplay display = GridDisplayStore.load(displays);
            SwingUtilities.invokeLater(() -> onLoaded.accept(theme, display));
        });
    }

    private static void startWindow(String[] args, ThemeStore themeStore, GridDisplayStore displayStore,
            AppTheme initial, GridDisplay display) {
        try {
            try {
                initial.install();
            } catch (Exception ex) {
                initial = AppTheme.LIGHT;
                initial.install();
            }
            JFrame frame = new JFrame();
            Clipboard board = Toolkit.getDefaultToolkit().getSystemClipboard();
            ReviewApp app = new ReviewApp(frame, new SwingReviewDialogs(frame), board,
                    LayoutStore.defaultLocation());
            app.themeStore = themeStore;
            app.theme = initial;
            app.selectThemeMenu();
            app.displayStore = displayStore;
            app.display = display;
            app.start(args);
            frame.setVisible(true);
            app.focusGrid();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(null, e.toString(), "起動エラー", JOptionPane.ERROR_MESSAGE);
        }
    }

    ReviewApp(Container host, ReviewDialogs dialogs, Clipboard clipboard) {
        this(host, dialogs, clipboard, EditSession::save, LayoutStore.defaultLocation());
    }

    ReviewApp(Container host, ReviewDialogs dialogs, Clipboard clipboard, SaveFile saveFile) {
        this(host, dialogs, clipboard, saveFile, LayoutStore.defaultLocation());
    }

    ReviewApp(Container host, ReviewDialogs dialogs, Clipboard clipboard, LayoutStore layouts) {
        this(host, dialogs, clipboard, EditSession::save, layouts);
    }

    ReviewApp(Container host, ReviewDialogs dialogs, Clipboard clipboard, SaveFile saveFile, LayoutStore layouts) {
        this.host = Objects.requireNonNull(host);
        this.saveFile = Objects.requireNonNull(saveFile);
        this.dialogs = Objects.requireNonNull(dialogs);
        this.clipboard = Objects.requireNonNull(clipboard);
        this.layouts = Objects.requireNonNull(layouts);
        buildMenus();
        buildControls();
        bindWindowKeys();
        host.setLayout(new BorderLayout());
        host.add(controls, BorderLayout.NORTH);
        host.add(tabs, BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        host.add(status, BorderLayout.SOUTH);
        if (host instanceof JFrame frame) {
            frame.setJMenuBar(bar);
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            reserveCtrlTab(frame);
            reserveCtrlTab(frame.getRootPane());
            frame.addWindowListener(new WindowAdapter() {
                public void windowClosing(WindowEvent e) {
                    if (closeAll()) frame.dispose();
                }
            });
        }
        tabs.addChangeListener(e -> {
            if (!adjusting) applySelection();
        });
        FileDrop.install(host, this::openDropped);
        FileDrop.install(tabs, this::openDropped);
        title();
        updateActions();
    }

    void start(String[] args) throws IOException {
        if (args.length > 0) openPath(Path.of(args[0]));
        if (host instanceof Window window) {
            window.setSize(1080, 400);
            if (window instanceof Frame frame) frame.setLocationByPlatform(true);
        }
    }

    private void buildMenus() {
        JMenu file = new JMenu("ファイル");
        JMenu edit = new JMenu("編集");
        int shortcut = menuShortcutMask();
        action(file, "開く…", KeyEvent.VK_O, shortcut, this::open, false);
        action(file, "上書き保存", KeyEvent.VK_S, shortcut, this::save, true);
        action(file, "別名保存…", KeyEvent.VK_S, shortcut | InputEvent.SHIFT_DOWN_MASK, this::saveAs, true);
        file.addSeparator();
        action(file, "閉じる", KeyEvent.VK_W, shortcut, this::closeActive, true);
        action(edit, "元に戻す", KeyEvent.VK_Z, shortcut, () -> {
            if (current != null) current.grid.edits().history(false);
        }, true);
        action(edit, "やり直す", KeyEvent.VK_Z, shortcut | InputEvent.SHIFT_DOWN_MASK, () -> {
            if (current != null) current.grid.edits().history(true);
        }, true);
        action(edit, "コピー", KeyEvent.VK_C, shortcut, () -> {
            if (current != null) current.grid.edits().copy();
        }, true);
        action(edit, "貼り付け", KeyEvent.VK_V, shortcut, () -> {
            if (current != null) current.grid.edits().paste();
        }, true);
        action(edit, "検索欄へ移動", KeyEvent.VK_F, shortcut, this::focusSearch, true);
        JMenuItem insertRow = edit.add(new RowShortcutMenuItem("行を挿入"));
        insertRow.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, shortcut | InputEvent.SHIFT_DOWN_MASK));
        insertRow.addActionListener(e -> {
            if (current != null) current.grid.edits().insertRecord();
        });
        documentActions.add(insertRow);
        JMenuItem deleteRecord = edit.add(new RowShortcutMenuItem("レコードを削除"));
        deleteRecord.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, shortcut));
        deleteRecord.addActionListener(e -> {
            if (current != null) current.grid.edits().deleteRecord();
        });
        documentActions.add(deleteRecord);
        this.deleteRecordItem = deleteRecord;
        bindRowShortcuts(insertRow, deleteRecord);
        // re-evaluate enablement when the menu opens; selection may have changed
        edit.addMenuListener(new javax.swing.event.MenuListener() {
            public void menuSelected(javax.swing.event.MenuEvent e) { updateActions(); }

            public void menuDeselected(javax.swing.event.MenuEvent e) {}

            public void menuCanceled(javax.swing.event.MenuEvent e) {}
        });
        bar.add(file);
        bar.add(edit);
        JMenu layout = new JMenu("レイアウト");
        JMenuItem saveLayout = layout.add("レイアウトを保存");
        saveLayout.addActionListener(e -> saveLayout());
        documentActions.add(saveLayout);
        JMenuItem savedLayouts = layout.add("保存済みレイアウト");
        savedLayouts.addActionListener(e -> applySavedLayout());
        documentActions.add(savedLayouts);
        bar.add(layout);
        JMenu view = new JMenu("表示");
        JMenu themes = new JMenu("テーマ");
        ButtonGroup group = new ButtonGroup();
        group.add(lightTheme);
        group.add(darkTheme);
        themes.add(lightTheme);
        themes.add(darkTheme);
        lightTheme.addActionListener(e -> switchTheme(AppTheme.LIGHT));
        darkTheme.addActionListener(e -> switchTheme(AppTheme.DARK));
        view.add(themes);
        view.addSeparator();
        view.add("グリッド表示設定…").addActionListener(e -> openGridDisplay());
        bar.add(view);
    }

    void configureTheme(ThemeStore store, ThemeInstaller installer) {
        themeStore = store;
        themeInstaller = installer;
    }

    void configureDisplay(GridDisplayStore store) {
        displayStore = store;
    }

    void configureFonts(GridFonts fonts) {
        this.fonts = Objects.requireNonNull(fonts);
    }

    GridDisplay display() { return display; }

    /**
     * 表示 → グリッド表示設定. Confirming applies the result to every open tab and to tabs
     * opened later, then persists it; cancelling discards the dialog state.
     */
    private void openGridDisplay() {
        GridDisplay chosen = dialogs.chooseGridDisplay(display, fonts);
        if (chosen == null) return;
        applyDisplay(chosen);
    }

    void applyDisplay(GridDisplay next) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Display requires EDT");
        display = Objects.requireNonNull(next);
        for (Doc doc : docs)
            doc.grid.applyDisplay(next);
        if (displayStore != null) {
            long request = ++displaySave;
            SettingsPersistence.save(displayStore::write, next.serialize(), ex -> {
                if (request == displaySave) dialogs.notice("表示設定を保存できません",
                        "今回の設定は使用できます。次回起動時の設定を保存できませんでした。\n" + ex, true);
            });
        }
    }

    AppTheme theme() { return theme; }

    private void selectThemeMenu() {
        lightTheme.setSelected(theme == AppTheme.LIGHT);
        darkTheme.setSelected(theme == AppTheme.DARK);
    }

    void switchTheme(AppTheme next) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Theme requires EDT");
        AppTheme previous = theme;
        if (next == previous) {
            selectThemeMenu();
            return;
        }
        try {
            themeInstaller.install(next);
            theme = next;
            refreshTheme();
        } catch (Exception ex) {
            theme = previous;
            try {
                themeInstaller.install(previous);
                refreshTheme();
            } catch (Exception rollback) {
                ex.addSuppressed(rollback);
            }
            selectThemeMenu();
            dialogs.error("テーマを変更できません", ex.toString());
            return;
        }
        selectThemeMenu();
        if (themeStore != null) {
            long request = ++themeSave;
            SettingsPersistence.save(themeStore::write, next.value, ex -> {
                if (request == themeSave) dialogs.notice("テーマ設定を保存できません",
                        "今回のテーマは使用できます。次回起動時の設定を保存できませんでした。\n" + ex, true);
            });
        }
    }

    private void refreshTheme() {
        for (Doc doc : docs)
            doc.grid.beginThemeUpdate();
        for (Window window : Window.getWindows())
            SwingUtilities.updateComponentTreeUI(window);
        SwingUtilities.updateComponentTreeUI(host);
        SwingUtilities.updateComponentTreeUI(bar);
        host.validate();
        for (Doc doc : docs) {
            colorDocument(doc.grid, doc.scroll);
            doc.grid.finishThemeUpdate();
        }
        host.revalidate();
        host.repaint();
    }

    private void colorDocument(HexGrid grid, JScrollPane scroll) {
        GridPalette palette = theme.palette;
        grid.applyPalette(palette);
        boolean light = theme == AppTheme.LIGHT;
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

    private void action(JMenu menu, String label, int key, int modifier, Runnable run, boolean needsDocument) {
        JMenuItem item = menu.add(label);
        item.setAccelerator(KeyStroke.getKeyStroke(key, modifier));
        item.addActionListener(e -> run.run());
        if (needsDocument) documentActions.add(item);
    }

    /** Menu accelerators must defer to search, width and column-name text editors. */
    static final class RowShortcutMenuItem extends JMenuItem {
        RowShortcutMenuItem(String label) { super(label); }

        @Override
        protected boolean processKeyBinding(KeyStroke key, KeyEvent event, int condition, boolean pressed) {
            return !textHasFocus() && super.processKeyBinding(key, event, condition, pressed);
        }
    }

    private static boolean textHasFocus() {
        return KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .getFocusOwner() instanceof javax.swing.text.JTextComponent;
    }

    private void bindRowShortcuts(JMenuItem insert, JMenuItem delete) {
        InputMap map = tabs.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actions = tabs.getActionMap();
        // Control remains available on macOS alongside the toolkit's Command modifier.
        for (int modifier : new int[] { InputEvent.CTRL_DOWN_MASK, menuShortcutMask() }) {
            bindRowShortcut(map, actions, insert, "insert-record", KeyEvent.VK_EQUALS,
                    modifier | InputEvent.SHIFT_DOWN_MASK);
            for (int key : new int[] { KeyEvent.VK_ADD, KeyEvent.VK_PLUS, KeyEvent.VK_SEMICOLON }) {
                bindRowShortcut(map, actions, insert, "insert-record", key, modifier);
                bindRowShortcut(map, actions, insert, "insert-record", key, modifier | InputEvent.SHIFT_DOWN_MASK);
            }
            for (int key : new int[] { KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT }) {
                bindRowShortcut(map, actions, delete, "delete-record", key, modifier);
            }
        }
    }

    private static void bindRowShortcut(InputMap map, ActionMap actions, JMenuItem item,
            String name, int key, int modifiers) {
        map.put(KeyStroke.getKeyStroke(key, modifiers), name);
        actions.put(name, new AbstractAction() {
            @Override
            public boolean isEnabled() { return item.isEnabled() && !textHasFocus(); }

            @Override
            public void actionPerformed(ActionEvent e) {
                if (isEnabled()) item.doClick(0);
            }
        });
    }

    private void buildControls() {
        controls.add(new JLabel("レコード長（バイト）"));
        controls.add(width);
        controls.add(preview);
        preview.addActionListener(e -> {
            if (current == null) return;
            current.grid.setPreviewVisible(preview.isSelected());
            focusGrid();
        });
        width.addActionListener(e -> applyWidth());
        controls.add(new JLabel("文字コード"));
        controls.add(encoding);
        encoding.addActionListener(e -> {
            if (syncing || current == null) return;
            current.grid.setCharset(selectedCharset());
            current.grid.requestFocusInWindow();
        });
        JLabel searchLabel = new JLabel("検索");
        searchLabel.setLabelFor(searchBox);
        searchLabel.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) { focusSearch(); }
        });
        controls.add(searchLabel);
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
            if (current == null) return;
            current.grid.findNext();
        });
        searchMode.addActionListener(e -> {
            pushSearch();
            if (!syncing && current != null) focusSearch();
        });
    }

    /**
     * Ctrl+Tab moves to the right and Ctrl+Shift+Tab to the left, in display order, wrapping
     * at the ends. F3 and Esc follow the visible tab so a hidden tab does not consume them.
     */
    private void bindWindowKeys() {
        InputMap window = tabs.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        InputMap inside = tabs.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        ActionMap actions = tabs.getActionMap();
        KeyStroke next = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK);
        KeyStroke previous = KeyStroke.getKeyStroke(KeyEvent.VK_TAB,
                InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);
        bind(window, actions, next, "next-tab", () -> cycle(1));
        bind(window, actions, previous, "previous-tab", () -> cycle(-1));
        // A focused grid is inside the tab. Its JTable traversal keys are cleared, then this map
        // receives Ctrl+Tab. The window map still covers the search field, which is not a descendant.
        inside.put(next, "next-tab");
        inside.put(previous, "previous-tab");
        bind(window, actions, KeyStroke.getKeyStroke("F3"), "find-next", () -> {
            if (current != null) current.grid.findNext();
        });
        bind(window, actions, KeyStroke.getKeyStroke("shift F3"), "find-previous", () -> {
            if (current != null) current.grid.findPrevious();
        });
        bind(window, actions, KeyStroke.getKeyStroke("ESCAPE"), "escape-tab", () -> {
            if (current != null) current.grid.escape();
        });
        reserveCtrlTab(tabs);
    }

    private static void bind(InputMap map, ActionMap actions, KeyStroke key, String name, Runnable run) {
        map.put(key, name);
        actions.put(name, new AbstractAction() {
            public void actionPerformed(ActionEvent e) { run.run(); }
        });
    }

    /** Keeps Ctrl+Tab for tab order. Plain Tab still moves focus. */
    static void reserveCtrlTab(Component component) {
        removeTraversal(component, KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,
                AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK));
        removeTraversal(component, KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS,
                AWTKeyStroke.getAWTKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
    }

    private static void removeTraversal(Component component, int id, AWTKeyStroke key) {
        Set<AWTKeyStroke> keys = new HashSet<>(component.getFocusTraversalKeys(id));
        keys.remove(key);
        component.setFocusTraversalKeys(id, keys);
    }

    /**
     * The menu shortcut reported by the toolkit. A headless run has no toolkit shortcut, so the
     * platform default is used: Command on macOS, Control elsewhere.
     */
    static int menuShortcutMask() {
        try {
            return Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        } catch (HeadlessException ex) {
            String os = System.getProperty("os.name", "");
            return os.regionMatches(true, 0, "Mac", 0, 3) ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
        }
    }

    private void open() {
        Path path = dialogs.chooseOpen();
        if (path == null) return;
        try {
            openPath(path);
        } catch (IOException ex) {
            dialogs.error("読み込みエラー", ex.toString());
        }
    }

    /** Opens {@code path}, or selects the tab already bound to the same normalized path. */
    void openPath(Path path) throws IOException {
        Path key = path.toAbsolutePath().normalize();
        int existing = findPath(key);
        if (existing >= 0) {
            if (tabs.getSelectedIndex() != existing) tabs.setSelectedIndex(existing);
            return;
        }
        add(ByteSource.open(key), key, key.getFileName().toString(), inheritedWidth(), inheritedCharset());
    }

    /**
     * Opens dropped paths in the order supplied by the OS. Existing paths select their tab, and
     * each successful open leaves that tab selected, so the last opened item stays active.
     * Failures are skipped and reported together once. If all fail, the selected tab is unchanged.
     */
    void openDropped(List<Path> paths) {
        Objects.requireNonNull(paths);
        if (!SwingUtilities.isEventDispatchThread()) {
            List<Path> copy = new ArrayList<>(paths);
            SwingUtilities.invokeLater(() -> openDropped(copy));
            return;
        }
        List<String> failures = new ArrayList<>();
        int opened = 0;
        for (Path path : paths) {
            String reason = dropFailure(path);
            if (reason == null) {
                try {
                    openPath(path);
                    opened++;
                } catch (IOException | RuntimeException ex) {
                    reason = reason(ex);
                }
            }
            if (reason != null) failures.add(display(path) + ": " + reason);
        }
        if (!failures.isEmpty()) {
            dialogs.notice("開けなかったファイル", String.join("\n", failures), opened > 0);
        }
    }

    /** Null when the path can be opened as a file. Folders and missing entries are skipped. */
    private static String dropFailure(Path path) {
        if (path == null) return "パスがありません";
        try {
            if (!Files.exists(path)) return "ファイルが見つかりません";
            if (Files.isDirectory(path)) return "フォルダーです";
            if (!Files.isRegularFile(path)) return "通常のファイルではありません";
        } catch (SecurityException ex) {
            return "アクセスできません";
        }
        return null;
    }

    private static String reason(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    private static String display(Path path) {
        if (path == null) return "(不明)";
        Path name = path.getFileName();
        return name == null ? path.toString() : name.toString();
    }

    /** Review launch. The sample has no save path and keeps the historical width of 16. */
    void openSample() throws IOException {
        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream("/samples/ms932.bin"))) {
            add(ByteSource.of(in.readAllBytes()), null, "MS932 サンプル", 16, MS932);
        }
    }

    /** A document with no path of its own. The next file opened from the UI still uses {@link #openPath}. */
    void openSource(ByteSource source, Path path, String label) {
        Path key = path == null ? null : path.toAbsolutePath().normalize();
        if (key != null) {
            int existing = findPath(key);
            if (existing >= 0) {
                closeQuietly(source);
                if (tabs.getSelectedIndex() != existing) tabs.setSelectedIndex(existing);
                return;
            }
        }
        add(source, key, label, inheritedWidth(), inheritedCharset());
    }

    private int inheritedWidth() {
        return current == null ? 80 : current.grid.getColumnCount();
    }

    private Charset inheritedCharset() {
        return current == null ? MS932 : current.grid.charset();
    }

    private int findPath(Path key) {
        for (int i = 0; i < docs.size(); i++) {
            if (key.equals(docs.get(i).session.file())) return i;
        }
        return -1;
    }

    private void add(ByteSource source, Path path, String label, int width, Charset charset) {
        EditSession session = new EditSession(source, clipboard);
        session.bind(path);
        HexGrid grid = new HexGrid(session, width, charset, () -> refresh(session));
        // JTable keeps Ctrl+Tab as its own traversal keys and would consume them before tab order.
        reserveCtrlTab(grid);
        FileDrop.install(grid, this::openDropped);
        FileDrop.install(grid.rowHeader(), this::openDropped);
        grid.edits().setNotice(this::showPasteNotice);
        grid.setColumnNamePrompter((column, currentName) -> dialogs.editColumnName(column + 1, currentName));
        grid.setFonts(fonts);
        grid.applyDisplay(display);
        grid.getSelectionModel().addListSelectionListener(e -> updateActions());
        grid.getColumnModel().getSelectionModel().addListSelectionListener(e -> updateActions());
        JScrollPane scroll = new JScrollPane(grid);
        scroll.setRowHeaderView(grid.rowHeader());
        colorDocument(grid, scroll);
        Doc doc = new Doc(session, grid, scroll, label);
        docs.add(doc);
        adjusting = true;
        try {
            tabs.addTab(caption(doc), doc.scroll);
            int index = docs.size() - 1;
            tabs.setTabComponentAt(index, header(doc));
            tabs.setToolTipTextAt(index, path == null ? label : path.toString());
            tabs.setSelectedIndex(index);
        } finally {
            adjusting = false;
        }
        applySelection();
        // A saved layout for this file name takes precedence over the inherited/default record
        // length when opening a NEW tab. Re-selecting an existing tab never reaches here.
        SavedLayout saved = savedLayoutFor(path);
        if (saved != null) applySavedLayout(doc, saved);
    }

    /** Matching saved layout for a newly opened file, or null. Reports store problems. */
    private SavedLayout savedLayoutFor(Path path) {
        if (path == null) return null;
        Path name = path.getFileName();
        if (name == null || name.toString().isEmpty()) return null;
        LayoutLoad load = layouts.load();
        notifyLayoutProblems(load);
        String key = name.toString();
        for (SavedLayout layout : load.layouts()) {
            if (layout.key().equals(key)) return layout;
        }
        return null;
    }

    private void notifyLayoutProblems(LayoutLoad load) {
        if (load == null || load.problems().isEmpty()) return;
        dialogs.notice("レイアウト設定", String.join("\n", load.problems()), true);
    }

    // ---- saved layouts (view-only; never changes data, unsaved state, history, or bindings) ----

    private void saveLayout() {
        Doc doc = current;
        if (doc == null) return;
        Path file = doc.session.file();
        Path name = file == null ? null : file.getFileName();
        if (name == null || name.toString().isEmpty()) {
            dialogs.error("レイアウトを保存", "ファイル名が決まってから保存できます。先にファイルを保存してください。");
            return;
        }
        String key = name.toString();
        try {
            SavedLayout layout = new SavedLayout(key, doc.grid.getColumnCount(),
                    doc.grid.columnNamesSnapshot(), doc.fields);
            LayoutLoad load = layouts.load();
            notifyLayoutProblems(load);
            boolean exists = load.layouts().stream().anyMatch(l -> l.key().equals(key));
            if (exists && !dialogs.confirmLayoutOverwrite(key)) return; // cancelled overwrite keeps old layout
            layouts.saveLayout(layout);
        } catch (java.io.IOException | RuntimeException ex) {
            dialogs.error("レイアウトを保存", ex.toString());
        }
    }

    private void applySavedLayout() {
        Doc doc = current;
        if (doc == null) return;
        LayoutLoad load = layouts.load();
        notifyLayoutProblems(load);
        SavedLayout chosen = dialogs.chooseSavedLayout(load.layouts());
        if (chosen == null) return; // cancelled; saved settings untouched
        applySavedLayout(doc, chosen);
    }

    /** Applies a saved layout to {@code doc}: record length, column names, and export fields together. Does not save. */
    private void applySavedLayout(Doc doc, SavedLayout saved) {
        doc.grid.applyLayout(saved.width(), saved.names());
        doc.fields = saved.fields();
        updateActions();
        reflect(); // sync the width field and other controls to the applied layout
        doc.grid.requestFocusInWindow();
    }

    private JComponent header(Doc doc) {
        JLabel label = new JLabel(caption(doc));
        doc.label = label;
        JButton close = new JButton("\u00d7");
        close.setFocusable(false);
        close.setMargin(new Insets(0, 2, 0, 2));
        close.setToolTipText("閉じる");
        close.addActionListener(e -> {
            int index = docs.indexOf(doc);
            if (index >= 0) closeIndex(index);
        });
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEADING, 2, 0));
        panel.setOpaque(false);
        panel.add(label);
        panel.add(close);
        return panel;
    }

    /** Right is positive. One tab, or a step that lands on the current tab, leaves the nibble. */
    void cycle(int direction) {
        int n = docs.size();
        if (n < 2) return;
        int index = tabs.getSelectedIndex();
        if (index < 0) index = 0;
        int step = direction < 0 ? -1 : 1;
        tabs.setSelectedIndex(Math.floorMod(index + step, n));
    }

    private void applySelection() {
        int index = tabs.getSelectedIndex();
        Doc next = index < 0 || index >= docs.size() ? null : docs.get(index);
        if (current != null && current != next) current.grid.cancelInput();
        current = next;
        reflect();
        title();
        updateActions();
        if (current != null) {
            current.grid.queueViewRestore();
            current.grid.requestFocusInWindow();
        }
    }

    private void reflect() {
        syncing = true;
        try {
            if (current == null) return;
            preview.setSelected(current.grid.previewVisible());
            width.setText(Integer.toString(current.grid.getColumnCount()));
            for (int i = 0; i < encoding.getItemCount(); i++) {
                if (Charset.forName(encoding.getItemAt(i)).equals(current.grid.charset())) {
                    encoding.setSelectedIndex(i);
                    break;
                }
            }
            searchMode.setSelectedItem(current.grid.hexSearch() ? "Hex" : "文字列");
            searchBox.setText(current.grid.searchQuery());
        } finally {
            syncing = false;
        }
    }

    private void applyWidth() {
        if (syncing || current == null) return;
        try {
            int value = Integer.parseInt(width.getText().strip());
            if (value < SavedLayout.MIN_WIDTH || value > SavedLayout.MAX_WIDTH) throw new NumberFormatException();
            current.grid.rewrap(value);
            updateActions();
            current.grid.requestFocusInWindow();
        } catch (NumberFormatException ex) {
            dialogs.error("レコード長", SavedLayout.MIN_WIDTH + "〜" + SavedLayout.MAX_WIDTH + " の整数を入力してください。");
        }
        width.setText(Integer.toString(current.grid.getColumnCount()));
    }

    private void pushSearch() {
        if (syncing || current == null) return;
        current.grid.setSearch(searchBox.getText(), "Hex".equals(searchMode.getSelectedItem()));
    }

    private Charset selectedCharset() {
        return Charset.forName(encoding.getSelectedItem().toString());
    }

    private void save() {
        if (current != null) save(current);
    }

    private void saveAs() {
        if (current != null) saveAs(current);
    }

    private boolean save(Doc doc) {
        Path file = doc.session.file();
        if (file == null) return saveAs(doc);
        return writeTo(doc, file);
    }

    private boolean saveAs(Doc doc) {
        Path target = dialogs.chooseSave(doc.session.file());
        if (target == null) return false;
        try {
            if (Files.exists(target) && !dialogs.confirmOverwrite(target)) return false;
        } catch (SecurityException ex) {
            dialogs.error("保存エラー", ex.toString());
            return false;
        }
        return writeTo(doc, target);
    }

    private boolean writeTo(Doc doc, Path target) {
        doc.grid.prepareSave();
        boolean saved = false;
        try {
            saveFile.save(doc.session, target);
            Path fileName = target.getFileName();
            doc.name = fileName == null ? target.toString() : fileName.toString();
            saved = true;
        } catch (AtomicReplaceException ex) {
            saved = dialogs.offerAlternateSave() && saveAs(doc);
        } catch (IOException ex) {
            dialogs.error("保存エラー", ex.toString());
        } finally {
            doc.grid.repaint();
            refresh(doc.session);
        }
        return saved;
    }

    private void closeActive() {
        int index = tabs.getSelectedIndex();
        if (index >= 0) closeIndex(index);
    }

    /** Closes every tab from the selected one. A cancel or a failed save stops and leaves the rest. */
    boolean closeAll() {
        int guard = docs.size() + 1;
        while (!docs.isEmpty()) {
            if (guard-- == 0) return false;
            int index = tabs.getSelectedIndex();
            if (index < 0) index = 0;
            if (!closeIndex(index)) return false;
        }
        return true;
    }

    private boolean closeIndex(int index) {
        Doc doc = docs.get(index);
        if (doc.session.dirty()) {
            CloseChoice choice = dialogs.confirmClose(doc.name);
            if (choice == CloseChoice.SAVE) {
                if (!save(doc)) return false;
            } else if (choice != CloseChoice.DISCARD) {
                return false;
            }
        }
        detach(index);
        return true;
    }

    private void detach(int index) {
        Doc doc = docs.get(index);
        Doc stay = doc == current ? null : current;
        docs.remove(index);
        adjusting = true;
        try {
            tabs.remove(index);
        } finally {
            adjusting = false;
        }
        doc.grid.escape();
        release(doc);
        if (current == doc) current = null;
        if (docs.isEmpty()) {
            applySelection();
            return;
        }
        int next = stay == null ? Math.min(index, docs.size() - 1) : docs.indexOf(stay);
        if (tabs.getSelectedIndex() != next)
            tabs.setSelectedIndex(next);
        else
            applySelection();
    }

    private void release(Doc doc) {
        try {
            doc.session.close();
        } catch (IOException ex) {
            dialogs.error("閉じる", ex.toString());
        }
    }

    private static void closeQuietly(ByteSource source) {
        try {
            source.close();
        } catch (IOException ignored) {
            // The tab already open keeps its own source.
        }
    }

    private void showPasteNotice(PasteResult result) {
        String message = result.message();
        if (message == null) return;
        dialogs.notice("貼り付け", message, result.kind() == PasteResult.Kind.APPLIED);
    }

    private void refresh(EditSession session) {
        for (Doc doc : docs) {
            if (doc.session != session) continue;
            int index = docs.indexOf(doc);
            if (doc.label != null) doc.label.setText(caption(doc));
            tabs.setTitleAt(index, caption(doc));
            Path path = doc.session.file();
            tabs.setToolTipTextAt(index, path == null ? doc.name : path.toString());
            if (doc == current) {
                title();
                updateActions();
            }
            return;
        }
    }

    private static String caption(Doc doc) {
        return (doc.session.dirty() ? "* " : "") + doc.name;
    }

    private void title() {
        titleText = current == null ? APP : caption(current) + " — " + APP;
        if (host instanceof Frame frame) frame.setTitle(titleText);
    }

    private void updateActions() {
        boolean enabled = current != null;
        status.setText(enabled ? current.grid.positionSummary() : "カーソル —");
        preview.setEnabled(enabled);
        for (JMenuItem item : documentActions)
            item.setEnabled(enabled);
        if (deleteRecordItem != null) {
            deleteRecordItem.setEnabled(enabled && current.grid.hasLogicalSelection());
        }
    }

    private void focusSearch() {
        if (current == null) return;
        current.grid.cancelInput();
        searchBox.requestFocusInWindow();
        searchBox.selectAll();
    }

    private void focusGrid() {
        if (current != null) {
            current.grid.queueViewRestore();
            current.grid.requestFocusInWindow();
        }
    }

    int tabCount() { return docs.size(); }

    int selectedIndex() { return tabs.getSelectedIndex(); }

    void select(int index) { tabs.setSelectedIndex(index); }

    HexGrid grid() { return current == null ? null : current.grid; }

    EditSession session() { return current == null ? null : current.session; }

    HexGrid gridAt(int index) { return docs.get(index).grid; }

    EditSession sessionAt(int index) { return docs.get(index).session; }

    JScrollPane scrollAt(int index) { return docs.get(index).scroll; }

    String tabTitle(int index) { return docs.get(index).label.getText(); }

    String titleText() { return titleText; }

    String searchText() { return searchBox.getText(); }

    Object searchModeItem() { return searchMode.getSelectedItem(); }

    void applyWidthText(String text) {
        width.setText(text);
        width.postActionEvent();
    }

    void applyCharset(String name) {
        encoding.setSelectedItem(name);
    }

    void applySearch(String text, boolean hex) {
        searchMode.setSelectedItem(hex ? "Hex" : "文字列");
        searchBox.setText(text);
    }

    JTabbedPane tabs() { return tabs; }

    JMenuItem menuItem(String label) {
        for (int i = 0; i < bar.getMenuCount(); i++) {
            JMenuItem found = findMenuItem(bar.getMenu(i), label);
            if (found != null) return found;
        }
        throw new IllegalArgumentException(label);
    }

    private static JMenuItem findMenuItem(JMenu menu, String label) {
        for (int j = 0; j < menu.getItemCount(); j++) {
            JMenuItem item = menu.getItem(j);
            if (item != null && label.equals(item.getText())) return item;
            if (item instanceof JMenu child) {
                JMenuItem found = findMenuItem(child, label);
                if (found != null) return found;
            }
        }
        return null;
    }

    JButton closeButton(int index) {
        return (JButton) ((Container) tabs.getTabComponentAt(index)).getComponent(1);
    }

    private static final class Doc {
        final EditSession session;
        final HexGrid grid;
        final JScrollPane scroll;
        List<LayoutField> fields = List.of();
        JLabel label;
        String name;

        Doc(EditSession session, HexGrid grid, JScrollPane scroll, String name) {
            this.session = session;
            this.grid = grid;
            this.scroll = scroll;
            this.name = name;
        }
    }
}
