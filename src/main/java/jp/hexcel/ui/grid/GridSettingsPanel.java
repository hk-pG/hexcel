package jp.hexcel.ui.grid;

import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.ItemEvent;
import java.util.Objects;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.event.ChangeEvent;

/**
 * Editor panel for 表示 → グリッド表示設定. Shows a small two-band sample and the band
 * height and font that will actually be applied; OK returns {@link #value()}, cancel
 * discards it. The font choice is limited to the data cells' hex and character preview.
 */
final class GridSettingsPanel extends JPanel {
    private final GridFonts fonts;
    private final JRadioButton autoHeight = new JRadioButton("自動", true);
    private final JRadioButton manualHeight = new JRadioButton("手動");
    private final JSpinner heightSpinner = new JSpinner(
            new SpinnerNumberModel(24, GridDisplay.MIN_HEIGHT, GridDisplay.MAX_HEIGHT, 1));
    private final JLabel effective = new JLabel();
    final JRadioButton fontDefault = new JRadioButton("システム既定", true);
    final JRadioButton fontCustom = new JRadioButton("指定");
    private final JComboBox<String> familyBox = new JComboBox<>();
    private final JSpinner sizeSpinner = new JSpinner(
            new SpinnerNumberModel(12d, GridDisplay.MIN_FONT_SIZE, GridDisplay.MAX_FONT_SIZE, 1d));
    private final JLabel fontInfo = new JLabel();
    private final SampleBand sample = new SampleBand();

    GridSettingsPanel(GridDisplay current, GridFonts fonts) {
        Objects.requireNonNull(current);
        this.fonts = Objects.requireNonNull(fonts);
        setLayout(new GridBagLayout());
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        initHeightControls(current);
        initFontControls(current);
        addRows();
        refreshPreview();
    }

    private void initHeightControls(GridDisplay current) {
        ButtonGroup heights = new ButtonGroup();
        heights.add(autoHeight);
        heights.add(manualHeight);
        heightSpinner.setEnabled(false);
        manualHeight.addItemListener(e -> heightSpinner.setEnabled(e.getStateChange() == ItemEvent.SELECTED));
        Runnable refresh = this::refreshPreview;
        autoHeight.addItemListener(e -> refresh.run());
        manualHeight.addItemListener(e -> refresh.run());
        heightSpinner.addChangeListener((ChangeEvent e) -> refresh.run());
        if (current.heightMode == GridDisplay.HeightMode.MANUAL && current.heightPx > 0) {
            autoHeight.setSelected(false);
            manualHeight.setSelected(true);
            heightSpinner.setValue(current.heightPx);
        }
    }

    private void initFontControls(GridDisplay current) {
        ButtonGroup fontChoice = new ButtonGroup();
        fontChoice.add(fontDefault);
        fontChoice.add(fontCustom);
        familyBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list,
                        value instanceof String family ? fonts.label(family) : value,
                        index, selected, focus);
            }
        });
        var choices = fonts.families().stream().filter(family -> !GridFonts.internal(family)).toList();
        choices.forEach(familyBox::addItem);
        // Keep the original ID when restoring a choice outside the catalog.
        if (current.customFont() && !choices.contains(current.fontFamily)) familyBox.addItem(current.fontFamily);
        if (current.customFont()) {
            fontDefault.setSelected(false);
            fontCustom.setSelected(true);
            if (current.fontFamily != null) familyBox.setSelectedItem(current.fontFamily);
            sizeSpinner.setValue((double) current.fontSize);
        }
        familyBox.setEnabled(current.customFont());
        sizeSpinner.setEnabled(current.customFont());
        fontCustom.addItemListener(e -> {
            boolean on = e.getStateChange() == ItemEvent.SELECTED;
            familyBox.setEnabled(on);
            sizeSpinner.setEnabled(on);
            refreshPreview();
        });
        familyBox.addItemListener(e -> refreshPreview());
        sizeSpinner.addChangeListener((ChangeEvent e) -> refreshPreview());
    }

    private void addRows() {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 0, 2, 0);
        add(new JLabel("1段の高さ"), at(c, 0));
        JPanel heightRow = new JPanel();
        heightRow.add(autoHeight);
        heightRow.add(manualHeight);
        heightRow.add(new JLabel("  "));
        heightRow.add(heightSpinner);
        heightRow.add(new JLabel(" px（論理ピクセル）"));
        add(heightRow, at(c, 1));
        add(effective, at(c, 2));
        add(new JLabel("フォント（データセルのHexと文字プレビュー）"), at(c, 3));
        JPanel fontRow = new JPanel();
        fontRow.add(fontDefault);
        fontRow.add(fontCustom);
        fontRow.add(new JLabel("  "));
        fontRow.add(familyBox);
        fontRow.add(sizeSpinner);
        fontRow.add(new JLabel(" pt"));
        add(fontRow, at(c, 4));
        add(fontInfo, at(c, 5));
        c.gridy = 6;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        add(sample, c);
        c.gridy = 7;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        add(new JLabel("文字プレビューの上段・下段と、Hexのみ表示のセルに共通で適用されます。"), c);
    }

    private static GridBagConstraints at(GridBagConstraints c, int row) {
        c.gridy = row;
        return c;
    }

    JScrollPane scrollPane(Dimension available) {
        JScrollPane scroll = new JScrollPane(this);
        Dimension preferred = scroll.getPreferredSize();
        scroll.setPreferredSize(new Dimension(Math.min(preferred.width + 20, available.width),
                Math.min(preferred.height, available.height)));
        return scroll;
    }

    private void refreshPreview() {
        GridDisplay display = value();
        GridMetrics metrics = GridMetrics.resolve(sample, display, fonts, null, null, SampleBand.HEX.length, 1,
                true, false);
        sample.updateMetrics(metrics);
        int band = metrics.bandHeight();
        int floor = metrics.minBandHeight();
        effective.setText(manualHeight.isSelected() && (Integer) heightSpinner.getValue() < floor
                ? "適用される段の高さ: " + band + " px（最小値 " + floor + " px）"
                : "適用される段の高さ: " + band + " px");
        refreshFontInfo(display, metrics.dataFont());
    }

    private void refreshFontInfo(GridDisplay display, Font font) {
        String actual = GridFonts.displayName(font.getFontName()) + " " + font.getSize2D() + " pt";
        if (!display.customFont()) {
            fontInfo.setText("システム既定（現在 " + actual + "）");
        } else if (!fonts.available(display.fontFamily)) {
            fontInfo.setText("指定「" + GridFonts.displayName(display.fontFamily) + "」" + display.fontSize
                    + " pt は未導入（現在 " + actual + "）");
        } else {
            fontInfo.setText("使用フォント " + actual);
        }
    }

    GridDisplay value() {
        String family = fontCustom.isSelected() ? (String) familyBox.getSelectedItem() : null;
        float size = fontCustom.isSelected() ? ((Number) sizeSpinner.getValue()).floatValue() : 0f;
        if (manualHeight.isSelected()) {
            return new GridDisplay(GridDisplay.HeightMode.MANUAL, (Integer) heightSpinner.getValue(),
                    family, size);
        }
        return new GridDisplay(GridDisplay.HeightMode.AUTO, 0, family, size);
    }

    /** One row of the preview, using the same cell dimensions and painting as the data grid. */
    private static final class SampleBand extends JPanel {
        private static final String[] CHARACTERS = { "A", "あ", "４" };
        private static final String[] HEX = { "41", "82", "34" };
        private GridMetrics metrics;

        void updateMetrics(GridMetrics next) {
            metrics = next;
            revalidate();
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            return metrics == null ? super.getPreferredSize()
                    : new Dimension(HEX.length * metrics.columnWidth(), metrics.rowHeight());
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (metrics == null) return;
            int side = metrics.columnWidth();
            int stride = metrics.rowHeight();
            for (int column = 0; column < HEX.length; column++) {
                Rectangle cell = new Rectangle(column * side, 0, side - GridMetrics.GRID_LINE,
                        stride - GridMetrics.GRID_LINE);
                metrics.paintData(graphics, CHARACTERS[column], metrics.previewBand(cell, true), getForeground(), true);
                metrics.paintData(graphics, HEX[column], metrics.previewBand(cell, false), getForeground(), true);
                graphics.setColor(getForeground());
                graphics.drawLine(cell.x + cell.width, 0, cell.x + cell.width, cell.height);
                graphics.drawLine(cell.x, cell.height, cell.x + cell.width, cell.height);
            }
        }
    }
}
