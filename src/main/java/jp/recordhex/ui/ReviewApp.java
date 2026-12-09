package jp.recordhex.ui;

import jp.recordhex.core.AtomicReplaceException;
import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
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
    private final ReviewTabs tabs;
    /** Per-user saved layouts; storage is injectable. View-only, independent of data save. */
    private final LayoutStore layouts;
    private final ReviewTheme theme;
    private final ReviewSettings settings;
    private final JRadioButtonMenuItem lightTheme = new JRadioButtonMenuItem("ライト", true);
    private final JRadioButtonMenuItem darkTheme = new JRadioButtonMenuItem("ダーク");

    private boolean syncing;
    private String titleText = APP;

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
            ReviewApp app = new ReviewApp(frame, new SwingReviewDialogs(frame), board, EditSession::save,
                    LayoutStore.defaultLocation(), theme);
            app.settings.configureTheme(themeStore);
            app.selectThemeMenu();
            app.settings.configureDisplay(displayStore);
            app.settings.setInitialDisplay(display);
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
        this(host, dialogs, clipboard, saveFile, layouts, new ReviewTheme(AppTheme.LIGHT));
    }

    private ReviewApp(Container host, ReviewDialogs dialogs, Clipboard clipboard, SaveFile saveFile,
            LayoutStore layouts, ReviewTheme theme) {
        this.theme = theme;
        this.host = Objects.requireNonNull(host);
        this.saveFile = Objects.requireNonNull(saveFile);
        this.dialogs = Objects.requireNonNull(dialogs);
        this.clipboard = Objects.requireNonNull(clipboard);
        this.layouts = Objects.requireNonNull(layouts);
        settings = new ReviewSettings((title, message) -> this.dialogs.notice(title, message, true));
        tabs = new ReviewTabs(this::applySelection, this::closeDocument);
        buildMenus();
        buildControls();
        bindWindowKeys();
        host.setLayout(new BorderLayout());
        host.add(controls, BorderLayout.NORTH);
        host.add(tabs.getPane(), BorderLayout.CENTER);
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
        FileDrop.install(host, this::openDropped);
        FileDrop.install(tabs.getPane(), this::openDropped);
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
            HexGrid grid = grid();
            if (grid != null) grid.edits().history(false);
        }, true);
        action(edit, "やり直す", KeyEvent.VK_Z, shortcut | InputEvent.SHIFT_DOWN_MASK, () -> {
            HexGrid grid = grid();
            if (grid != null) grid.edits().history(true);
        }, true);
        action(edit, "コピー", KeyEvent.VK_C, shortcut, () -> {
            HexGrid grid = grid();
            if (grid != null) grid.edits().copy();
        }, true);
        action(edit, "貼り付け", KeyEvent.VK_V, shortcut, () -> {
            HexGrid grid = grid();
            if (grid != null) grid.edits().paste();
        }, true);
        action(edit, "検索欄へ移動", KeyEvent.VK_F, shortcut, this::focusSearch, true);
        JMenuItem insertRow = edit.add(new RowShortcutMenuItem("行を挿入"));
        insertRow.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, shortcut | InputEvent.SHIFT_DOWN_MASK));
        insertRow.addActionListener(e -> {
            HexGrid grid = grid();
            if (grid != null) grid.edits().insertRecord();
        });
        documentActions.add(insertRow);
        JMenuItem deleteRecord = edit.add(new RowShortcutMenuItem("レコードを削除"));
        deleteRecord.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, shortcut));
        deleteRecord.addActionListener(e -> {
            HexGrid grid = grid();
            if (grid != null) grid.edits().deleteRecord();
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

    void configureTheme(ThemeStore store, ReviewTheme.Installer installer) {
        settings.configureTheme(store);
        theme.configureInstaller(installer);
    }

    void configureDisplay(GridDisplayStore store) {
        settings.configureDisplay(store);
    }

    void configureFonts(GridFonts fonts) {
        settings.configureFonts(fonts);
    }

    GridDisplay display() { return settings.display(); }

    /**
     * 表示 → グリッド表示設定. Confirming applies the result to every open tab and to tabs
     * opened later, then persists it; cancelling discards the dialog state.
     */
    private void openGridDisplay() {
        GridDisplay chosen = dialogs.chooseGridDisplay(settings.display(), settings.fonts());
        if (chosen == null) return;
        applyDisplay(chosen);
    }

    void applyDisplay(GridDisplay next) {
        settings.applyDisplay(next, chosen -> {
            for (ReviewDocument doc : tabs.documents())
                doc.grid.applyDisplay(chosen);
        });
    }

    AppTheme theme() { return theme.current(); }

    private void selectThemeMenu() {
        lightTheme.setSelected(theme.current() == AppTheme.LIGHT);
        darkTheme.setSelected(theme.current() == AppTheme.DARK);
    }

    void switchTheme(AppTheme next) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Theme requires EDT");
        boolean changed;
        try {
            changed = theme.switchTo(next, host, bar,
                    tabs.documents().stream().map(doc -> new ReviewTheme.Tab(doc.grid, doc.scroll)).toList());
        } catch (Exception ex) {
            selectThemeMenu();
            dialogs.error("テーマを変更できません", ex.toString());
            return;
        }
        selectThemeMenu();
        if (changed) settings.saveAppliedTheme(next);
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
        InputMap map = tabs.getPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actions = tabs.getPane().getActionMap();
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
            HexGrid grid = grid();
            if (grid == null) return;
            grid.setPreviewVisible(preview.isSelected());
            focusGrid();
        });
        width.addActionListener(e -> applyWidth());
        controls.add(new JLabel("文字コード"));
        controls.add(encoding);
        encoding.addActionListener(e -> {
            HexGrid grid = grid();
            if (syncing || grid == null) return;
            grid.setCharset(selectedCharset());
            grid.requestFocusInWindow();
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
            HexGrid grid = grid();
            if (grid == null) return;
            grid.findNext();
        });
        searchMode.addActionListener(e -> {
            pushSearch();
            if (!syncing && tabs.getCurrent() != null) focusSearch();
        });
    }

    /**
     * Ctrl+Tab moves to the right and Ctrl+Shift+Tab to the left, in display order, wrapping
     * at the ends. F3 and Esc follow the visible tab so a hidden tab does not consume them.
     */
    private void bindWindowKeys() {
        InputMap window = tabs.getPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        InputMap inside = tabs.getPane().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        ActionMap actions = tabs.getPane().getActionMap();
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
            HexGrid grid = grid();
            if (grid != null) grid.findNext();
        });
        bind(window, actions, KeyStroke.getKeyStroke("shift F3"), "find-previous", () -> {
            HexGrid grid = grid();
            if (grid != null) grid.findPrevious();
        });
        bind(window, actions, KeyStroke.getKeyStroke("ESCAPE"), "escape-tab", () -> {
            HexGrid grid = grid();
            if (grid != null) grid.escape();
        });
        reserveCtrlTab(tabs.getPane());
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
            if (tabs.getSelectedIndex() != existing) tabs.select(existing);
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
                if (tabs.getSelectedIndex() != existing) tabs.select(existing);
                return;
            }
        }
        add(source, key, label, inheritedWidth(), inheritedCharset());
    }

    private int inheritedWidth() {
        HexGrid grid = grid();
        return grid == null ? 80 : grid.getColumnCount();
    }

    private Charset inheritedCharset() {
        HexGrid grid = grid();
        return grid == null ? MS932 : grid.charset();
    }

    private int findPath(Path key) {
        List<ReviewDocument> documents = tabs.documents();
        for (int i = 0; i < documents.size(); i++) {
            if (key.equals(documents.get(i).session.file())) return i;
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
        grid.setFonts(settings.fonts());
        grid.applyDisplay(settings.display());
        grid.getSelectionModel().addListSelectionListener(e -> updateActions());
        grid.getColumnModel().getSelectionModel().addListSelectionListener(e -> updateActions());
        JScrollPane scroll = new JScrollPane(grid);
        scroll.setRowHeaderView(grid.rowHeader());
        theme.colorTab(grid, scroll);
        ReviewDocument doc = new ReviewDocument(session, grid, scroll, label);
        tabs.add(doc);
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
        ReviewDocument doc = tabs.getCurrent();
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
        ReviewDocument doc = tabs.getCurrent();
        if (doc == null) return;
        LayoutLoad load = layouts.load();
        notifyLayoutProblems(load);
        SavedLayout chosen = dialogs.chooseSavedLayout(load.layouts());
        if (chosen == null) return; // cancelled; saved settings untouched
        applySavedLayout(doc, chosen);
    }

    /** Applies a saved layout to {@code doc}: record length, column names, and export fields together. Does not save. */
    private void applySavedLayout(ReviewDocument doc, SavedLayout saved) {
        doc.grid.applyLayout(saved.width(), saved.names());
        doc.fields = saved.fields();
        updateActions();
        reflect(); // sync the width field and other controls to the applied layout
        doc.grid.requestFocusInWindow();
    }

    void cycle(int direction) { tabs.cycle(direction); }

    private void applySelection() {
        reflect();
        title();
        updateActions();
        focusGrid();
    }

    private void reflect() {
        syncing = true;
        try {
            HexGrid grid = grid();
            if (grid == null) return;
            preview.setSelected(grid.previewVisible());
            width.setText(Integer.toString(grid.getColumnCount()));
            for (int i = 0; i < encoding.getItemCount(); i++) {
                if (Charset.forName(encoding.getItemAt(i)).equals(grid.charset())) {
                    encoding.setSelectedIndex(i);
                    break;
                }
            }
            searchMode.setSelectedItem(grid.hexSearch() ? "Hex" : "文字列");
            searchBox.setText(grid.searchQuery());
        } finally {
            syncing = false;
        }
    }

    private void applyWidth() {
        HexGrid grid = grid();
        if (syncing || grid == null) return;
        try {
            int value = Integer.parseInt(width.getText().strip());
            if (value < SavedLayout.MIN_WIDTH || value > SavedLayout.MAX_WIDTH) throw new NumberFormatException();
            grid.rewrap(value);
            updateActions();
            grid.requestFocusInWindow();
        } catch (NumberFormatException ex) {
            dialogs.error("レコード長", SavedLayout.MIN_WIDTH + "〜" + SavedLayout.MAX_WIDTH + " の整数を入力してください。");
        }
        HexGrid active = grid();
        if (active != null) width.setText(Integer.toString(active.getColumnCount()));
    }

    private void pushSearch() {
        HexGrid grid = grid();
        if (syncing || grid == null) return;
        grid.setSearch(searchBox.getText(), "Hex".equals(searchMode.getSelectedItem()));
    }

    private Charset selectedCharset() {
        return Charset.forName(encoding.getSelectedItem().toString());
    }

    private void save() {
        ReviewDocument doc = tabs.getCurrent();
        if (doc != null) save(doc);
    }

    private void saveAs() {
        ReviewDocument doc = tabs.getCurrent();
        if (doc != null) saveAs(doc);
    }

    private boolean save(ReviewDocument doc) {
        Path file = doc.session.file();
        if (file == null) return saveAs(doc);
        return writeTo(doc, file);
    }

    private boolean saveAs(ReviewDocument doc) {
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

    private boolean writeTo(ReviewDocument doc, Path target) {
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
        if (index >= 0) closeDocument(tabs.documents().get(index));
    }

    /** Closes every tab from the selected one. A cancel or a failed save stops and leaves the rest. */
    boolean closeAll() {
        int guard = tabs.documents().size() + 1;
        while (!tabs.documents().isEmpty()) {
            if (guard-- == 0) return false;
            int index = Math.max(0, tabs.getSelectedIndex());
            if (!closeDocument(tabs.documents().get(index))) return false;
        }
        return true;
    }

    private boolean closeDocument(ReviewDocument doc) {
        if (doc.session.dirty()) {
            CloseChoice choice = dialogs.confirmClose(doc.name);
            if (choice == CloseChoice.SAVE) {
                if (!save(doc)) return false;
            } else if (choice != CloseChoice.DISCARD) {
                return false;
            }
        }
        tabs.remove(doc, this::release);
        return true;
    }

    private void release(ReviewDocument doc) {
        doc.grid.escape();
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
        List<ReviewDocument> documents = tabs.documents();
        for (int index = 0; index < documents.size(); index++) {
            ReviewDocument doc = documents.get(index);
            if (doc.session != session) continue;
            tabs.refresh(index);
            if (doc == tabs.getCurrent()) {
                title();
                updateActions();
            }
            return;
        }
    }

    private void title() {
        ReviewDocument current = tabs.getCurrent();
        titleText = current == null ? APP : current.caption() + " — " + APP;
        if (host instanceof Frame frame) frame.setTitle(titleText);
    }

    private void updateActions() {
        HexGrid grid = grid();
        boolean enabled = grid != null;
        status.setText(enabled ? grid.positionSummary() : "カーソル —");
        preview.setEnabled(enabled);
        for (JMenuItem item : documentActions)
            item.setEnabled(enabled);
        if (deleteRecordItem != null) {
            deleteRecordItem.setEnabled(enabled && grid.hasLogicalSelection());
        }
    }

    private void focusSearch() {
        HexGrid grid = grid();
        if (grid == null) return;
        grid.cancelInput();
        searchBox.requestFocusInWindow();
        searchBox.selectAll();
    }

    private void focusGrid() {
        HexGrid grid = grid();
        if (grid != null) {
            grid.queueViewRestore();
            grid.requestFocusInWindow();
        }
    }

    int tabCount() { return tabs.documents().size(); }

    int selectedIndex() { return tabs.getSelectedIndex(); }

    void select(int index) { tabs.select(index); }

    HexGrid grid() {
        ReviewDocument doc = tabs.getCurrent();
        return doc == null ? null : doc.grid;
    }

    EditSession session() {
        ReviewDocument doc = tabs.getCurrent();
        return doc == null ? null : doc.session;
    }

    HexGrid gridAt(int index) { return tabs.documents().get(index).grid; }

    EditSession sessionAt(int index) { return tabs.documents().get(index).session; }

    JScrollPane scrollAt(int index) { return tabs.documents().get(index).scroll; }

    String tabTitle(int index) { return tabs.getTabTitle(index); }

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

    JTabbedPane tabs() { return tabs.getPane(); }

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

    JButton closeButton(int index) { return tabs.getCloseButton(index); }
}
