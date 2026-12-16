package jp.hexcel.ui;

import jp.hexcel.core.edit.TextPastePlan;
import jp.hexcel.core.layout.SavedLayout;
import jp.hexcel.ui.grid.HexGrid;
import jp.hexcel.ui.grid.PasteMode;

import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.charset.Charset;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/** Owns the window's record display and search controls for the currently selected grid. */
final class WindowControls {
    private final Supplier<HexGrid> currentGrid;
    private final Runnable widthChanged;
    private final BiConsumer<String, String> showError;

    private final JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEADING));
    private final JTextField width = new JTextField("80", 6);
    private final JComboBox<String> encoding = new JComboBox<>(new String[] { "MS932", "UTF-8" });
    private final PasteModeControl pasteMode = new PasteModeControl(this::choosePasteMode);
    private final JToggleButton preview = new JToggleButton("文字プレビュー", true);
    private final JTextField searchBox = new JTextField(12);
    private final JComboBox<String> searchMode = new JComboBox<>(new String[] { "文字列", "Hex" });

    private boolean syncing;

    WindowControls(Supplier<HexGrid> currentGrid, Runnable widthChanged, BiConsumer<String, String> showError) {
        this.currentGrid = currentGrid;
        this.widthChanged = widthChanged;
        this.showError = showError;
        buildControls();
    }

    JPanel getPanel() { return panel; }

    void setPreviewEnabled(boolean enabled) { preview.setEnabled(enabled); }

    private void buildControls() {
        panel.add(new JLabel("レコード長（バイト）"));
        panel.add(width);
        panel.add(preview);
        preview.addActionListener(e -> {
            HexGrid grid = currentGrid.get();
            if (grid == null) return;
            grid.setPreviewVisible(preview.isSelected());
            reflectPasteMode(grid);
            focusGrid();
        });
        width.addActionListener(e -> applyWidth());
        panel.add(new JLabel("文字コード"));
        panel.add(encoding);
        encoding.addActionListener(e -> {
            HexGrid grid = currentGrid.get();
            if (syncing || grid == null) return;
            grid.setCharset(selectedCharset());
            reflectPasteMode(grid);
            grid.requestFocusInWindow();
        });
        panel.add(pasteMode);
        JLabel searchLabel = new JLabel("検索");
        searchLabel.setLabelFor(searchBox);
        searchLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) { focusSearch(); }
        });
        panel.add(searchLabel);
        panel.add(searchBox);
        panel.add(searchMode);
        searchBox.setToolTipText("Enter か F3 で次、Shift+F3 で前。Esc で探索を中断");
        searchBox.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { pushSearch(); }

            public void removeUpdate(DocumentEvent e) { pushSearch(); }

            public void changedUpdate(DocumentEvent e) { pushSearch(); }
        });
        searchBox.addActionListener(e -> {
            pushSearch();
            HexGrid grid = currentGrid.get();
            if (grid == null) return;
            grid.findNext();
        });
        searchMode.addActionListener(e -> {
            pushSearch();
            if (!syncing && currentGrid.get() != null) focusSearch();
        });
    }

    /** Copies the active grid state without feeding control events back into the grid. */
    void reflect() {
        syncing = true;
        try {
            HexGrid grid = currentGrid.get();
            reflectPasteMode(grid);
            if (grid == null) return;
            preview.setSelected(grid.previewVisible());
            width.setText(Integer.toString(grid.getColumnCount()));
            for (int i = 0; i < encoding.getItemCount(); i++) {
                if (Charset.forName(encoding.getItemAt(i)).equals(grid.charset())) {
                    encoding.setSelectedIndex(i);
                    break;
                }
            }
            searchMode.setSelectedItem(grid.controls().isSearchHex() ? "Hex" : "文字列");
            searchBox.setText(grid.controls().getSearchQuery());
        } finally {
            syncing = false;
        }
    }

    private void choosePasteMode(PasteMode mode) {
        HexGrid grid = currentGrid.get();
        if (grid == null) return;
        grid.setPasteMode(mode);
        reflectPasteMode(grid);
    }

    private void reflectPasteMode(HexGrid grid) {
        pasteMode.reflect(grid != null && grid.previewVisible(), grid == null ? PasteMode.HEX : grid.pasteMode(),
                grid == null ? "" : TextPastePlan.charsetLabel(grid.charset()));
    }

    private void applyWidth() {
        HexGrid grid = currentGrid.get();
        if (syncing || grid == null) return;
        try {
            int value = Integer.parseInt(width.getText().strip());
            if (value < SavedLayout.MIN_WIDTH || value > SavedLayout.MAX_WIDTH) throw new NumberFormatException();
            grid.controls().setRecordWidth(value);
            widthChanged.run();
            grid.requestFocusInWindow();
        } catch (NumberFormatException ex) {
            showError.accept("レコード長", SavedLayout.MIN_WIDTH + "〜" + SavedLayout.MAX_WIDTH + " の整数を入力してください。");
        }
        HexGrid active = currentGrid.get();
        if (active != null) width.setText(Integer.toString(active.getColumnCount()));
    }

    private void pushSearch() {
        HexGrid grid = currentGrid.get();
        if (syncing || grid == null) return;
        grid.setSearch(searchBox.getText(), "Hex".equals(searchMode.getSelectedItem()));
    }

    private Charset selectedCharset() {
        return Charset.forName(encoding.getSelectedItem().toString());
    }

    void focusSearch() {
        HexGrid grid = currentGrid.get();
        if (grid == null) return;
        grid.controls().cancelInput();
        searchBox.requestFocusInWindow();
        searchBox.selectAll();
    }

    void focusGrid() {
        HexGrid grid = currentGrid.get();
        if (grid != null) {
            grid.controls().queueRestore();
            grid.requestFocusInWindow();
        }
    }

    String getSearchText() { return searchBox.getText(); }

    Object getSearchModeItem() { return searchMode.getSelectedItem(); }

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
}
