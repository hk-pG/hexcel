package jp.recordhex.ui;

import jp.recordhex.core.ByteSource;
import jp.recordhex.core.EditSession;
import jp.recordhex.core.LayoutLoad;
import jp.recordhex.core.LayoutStore;
import jp.recordhex.core.PasteResult;
import jp.recordhex.core.SavedLayout;
import jp.recordhex.ui.ReviewFileActions.SaveFile;

import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import javax.swing.*;

/**
 * One window, one tab per file. Each tab keeps its own session, grid, and scroll pane, so a
 * switch does not rebuild the caret, the rectangle, the scroll, the search, or the undo stack.
 */
public final class ReviewApp {
    private static final String APP = "Hexcel";

    private final Container host;
    private final ReviewDialogs dialogs;
    private final LayoutDialogs layoutDialogs;
    private final GridDisplayDialogs gridDisplayDialogs;
    private final ReviewFiles files;
    private final ReviewDrop drop;
    private final ReviewFileActions fileActions;

    private final ReviewMenus menus;
    private final ReviewControls controls;
    private final JLabel status = new JLabel("カーソル —");
    private final ReviewTabs tabs;
    /** Per-user saved layouts; storage is injectable. View-only, independent of data save. */
    private final LayoutStore layouts;
    private final ReviewTheme theme;
    private final ReviewSettings settings;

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
            ReviewApp app = new ReviewApp(frame, new SwingReviewDialogs(frame), new SwingLayoutDialogs(frame),
                    new SwingGridDisplayDialogs(frame), board, EditSession::save, LayoutStore.defaultLocation(), theme);
            app.settings.configureTheme(themeStore);
            app.menus.selectTheme(theme.current());
            app.settings.configureDisplay(displayStore);
            app.settings.setInitialDisplay(display);
            app.start(args);
            frame.setVisible(true);
            app.controls.focusGrid();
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
        this(host, dialogs, LayoutDialogs.NONE, GridDisplayDialogs.NONE, clipboard, saveFile, layouts,
                new ReviewTheme(AppTheme.LIGHT));
    }

    ReviewApp(Container host, ReviewDialogs dialogs, LayoutDialogs layoutDialogs,
            GridDisplayDialogs gridDisplayDialogs, Clipboard clipboard, LayoutStore layouts) {
        this(host, dialogs, layoutDialogs, gridDisplayDialogs, clipboard, EditSession::save, layouts,
                new ReviewTheme(AppTheme.LIGHT));
    }

    private ReviewApp(Container host, ReviewDialogs dialogs, LayoutDialogs layoutDialogs,
            GridDisplayDialogs gridDisplayDialogs, Clipboard clipboard, SaveFile saveFile, LayoutStore layouts,
            ReviewTheme theme) {
        this.theme = theme;
        this.host = Objects.requireNonNull(host);
        this.dialogs = Objects.requireNonNull(dialogs);
        this.layoutDialogs = Objects.requireNonNull(layoutDialogs);
        this.gridDisplayDialogs = Objects.requireNonNull(gridDisplayDialogs);
        Objects.requireNonNull(clipboard);
        this.layouts = Objects.requireNonNull(layouts);
        settings = new ReviewSettings((title, message) -> this.dialogs.notice(title, message, true));
        tabs = new ReviewTabs(this::applySelection, this::closeDocument);
        fileActions = new ReviewFileActions(tabs, this.dialogs, saveFile, this::refresh);
        files = new ReviewFiles(tabs, clipboard, this::createDocument, this::applyOpeningLayout);
        drop = new ReviewDrop(files, this.dialogs);
        controls = new ReviewControls(this::grid, this::updateActions, this.dialogs::error);
        menus = new ReviewMenus();
        menus.addFileMenu(this::open, fileActions::save, fileActions::saveAs, fileActions::closeActive);
        menus.addEditMenu(tabs.getPane(), onGrid(grid -> grid.edits().history(false)),
                onGrid(grid -> grid.edits().history(true)),
                onGrid(grid -> grid.edits().copy()), onGrid(grid -> grid.edits().paste()), controls::focusSearch,
                onGrid(grid -> grid.edits().insertRecord()), onGrid(grid -> grid.edits().deleteRecord()),
                this::updateActions);
        menus.addLayoutMenu(this::saveLayout, this::applySavedLayout);
        menus.addViewMenu(this::switchTheme, this::openGridDisplay);
        ReviewWindowKeys.bindWindowKeys(tabs.getPane(), this::cycle, onGrid(HexGrid::findNext),
                onGrid(HexGrid::findPrevious),
                onGrid(HexGrid::escape));
        host.setLayout(new BorderLayout());
        host.add(controls.getPanel(), BorderLayout.NORTH);
        host.add(tabs.getPane(), BorderLayout.CENTER);
        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        host.add(status, BorderLayout.SOUTH);
        if (host instanceof JFrame frame) {
            frame.setJMenuBar(menus.getBar());
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            ReviewWindowKeys.reserveCtrlTab(frame);
            ReviewWindowKeys.reserveCtrlTab(frame.getRootPane());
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

    private Runnable onGrid(Consumer<HexGrid> action) {
        return () -> {
            HexGrid grid = grid();
            if (grid != null) action.accept(grid);
        };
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
        GridDisplay chosen = gridDisplayDialogs.chooseGridDisplay(settings.display(), settings.fonts());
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

    void switchTheme(AppTheme next) {
        if (!SwingUtilities.isEventDispatchThread()) throw new IllegalStateException("Theme requires EDT");
        boolean changed;
        try {
            changed = theme.switchTo(next, host, menus.getBar(),
                    tabs.documents().stream().map(doc -> new ReviewTheme.Tab(doc.grid, doc.scroll)).toList());
        } catch (Exception ex) {
            menus.selectTheme(theme.current());
            dialogs.error("テーマを変更できません", ex.toString());
            return;
        }
        menus.selectTheme(theme.current());
        if (changed) settings.saveAppliedTheme(next);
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

    void openPath(Path path) throws IOException { files.openPath(path); }

    void openDropped(List<Path> paths) { drop.openDropped(paths); }

    void openSample() throws IOException { files.openSample(); }

    void openSource(ByteSource source, Path path, String label) { files.openSource(source, path, label); }

    private ReviewDocument createDocument(EditSession session, String label, int width, Charset charset) {
        HexGrid grid = new HexGrid(session, width, charset, () -> refresh(session));
        // JTable keeps Ctrl+Tab as its own traversal keys and would consume them before tab order.
        ReviewWindowKeys.reserveCtrlTab(grid);
        FileDrop.install(grid, this::openDropped);
        FileDrop.install(grid.rowHeader(), this::openDropped);
        grid.edits().setNotice(this::showPasteNotice);
        grid.setColumnNamePrompter((column, currentName) -> layoutDialogs.editColumnName(column + 1, currentName));
        grid.setFonts(settings.fonts());
        grid.applyDisplay(settings.display());
        grid.getSelectionModel().addListSelectionListener(e -> updateActions());
        grid.getColumnModel().getSelectionModel().addListSelectionListener(e -> updateActions());
        JScrollPane scroll = new JScrollPane(grid);
        scroll.setRowHeaderView(grid.rowHeader());
        theme.colorTab(grid, scroll);
        return new ReviewDocument(session, grid, scroll, label);
    }

    private void applyOpeningLayout(ReviewDocument doc, Path path) {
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
            if (exists && !layoutDialogs.confirmLayoutOverwrite(key)) return; // cancelled overwrite keeps old layout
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
        SavedLayout chosen = layoutDialogs.chooseSavedLayout(load.layouts());
        if (chosen == null) return; // cancelled; saved settings untouched
        applySavedLayout(doc, chosen);
    }

    /** Applies a saved layout to {@code doc}: record length, column names, and export fields together. Does not save. */
    private void applySavedLayout(ReviewDocument doc, SavedLayout saved) {
        doc.grid.applyLayout(saved.width(), saved.names());
        doc.fields = saved.fields();
        updateActions();
        controls.reflect(); // sync the width field and other controls to the applied layout
        doc.grid.requestFocusInWindow();
    }

    void cycle(int direction) { tabs.cycle(direction); }

    private void applySelection() {
        controls.reflect();
        title();
        updateActions();
        controls.focusGrid();
    }

    boolean closeAll() { return fileActions.closeAll(); }

    private void closeDocument(ReviewDocument doc) { fileActions.closeDocument(doc); }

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
        controls.setPreviewEnabled(enabled);
        menus.updateActions(enabled, enabled && grid.hasLogicalSelection());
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

    String searchText() { return controls.getSearchText(); }

    Object searchModeItem() { return controls.getSearchModeItem(); }

    void applyWidthText(String text) { controls.applyWidthText(text); }

    void applyCharset(String name) { controls.applyCharset(name); }

    void applySearch(String text, boolean hex) { controls.applySearch(text, hex); }

    JTabbedPane tabs() { return tabs.getPane(); }

    JMenuItem menuItem(String label) { return menus.menuItem(label); }

    JButton closeButton(int index) { return tabs.getCloseButton(index); }
}
