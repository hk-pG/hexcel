package jp.recordhex.ui;

import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ItemEvent;
import java.util.Objects;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.UIManager;
import javax.swing.event.ChangeEvent;

/**
 * Editor panel for 表示 → グリッド表示設定. Shows a small two-band sample and the band
 * height and font that will actually be applied; OK returns {@link #value()}, cancel
 * discards it. The font choice is limited to the data cells' hex and character preview.
 */
final class GridSettingsPanel extends JPanel {
    private static final int MIN_MANUAL = 8;
    private static final int MAX_MANUAL = 512;
    private static final int MIN_FONT = 6;
    private static final int MAX_FONT = 96;

    private final GridFonts fonts;
    private final JRadioButton autoHeight = new JRadioButton("自動", true);
    private final JRadioButton manualHeight = new JRadioButton("手動");
    private final JSpinner heightSpinner = new JSpinner(new SpinnerNumberModel(24, MIN_MANUAL, MAX_MANUAL, 1));
    private final JLabel effective = new JLabel();
    final JRadioButton fontDefault = new JRadioButton("システム既定", true);
    final JRadioButton fontCustom = new JRadioButton("指定");
    private final JComboBox<String> familyBox = new JComboBox<>();
    private final JSpinner sizeSpinner = new JSpinner(new SpinnerNumberModel(12, MIN_FONT, MAX_FONT, 1));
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
        for (String family : fonts.families())
            familyBox.addItem(family);
        // A stored family that left the system stays selectable so OK does not silently drop it.
        if (current.customFont() && current.fontFamily != null && !fonts.available(current.fontFamily))
            familyBox.addItem(current.fontFamily);
        if (current.customFont()) {
            fontDefault.setSelected(false);
            fontCustom.setSelected(true);
            if (current.fontFamily != null) familyBox.setSelectedItem(current.fontFamily);
            sizeSpinner.setValue(Math.round(current.fontSize));
        }
        sizeSpinner.setEnabled(false);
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
        sample.setPreferredSize(new Dimension(220, 2 * bandFloor() + 12));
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

    /** Smallest band height for the font that will actually be applied; the dialog shows the same floor the grid uses. */
    private int bandFloor() {
        return getFontMetrics(sampleFont()).getHeight() + 2 * HexGrid.PREVIEW_PADDING;
    }

    private int effectiveBand() {
        if (!manualHeight.isSelected()) return bandFloor();
        return Math.max((Integer) heightSpinner.getValue(), bandFloor());
    }

    /** Font shown in the sample: the specified family when usable, else the theme's table font. */
    private Font sampleFont() {
        if (fontCustom.isSelected()) {
            String family = (String) familyBox.getSelectedItem();
            if (family != null && fonts.available(family))
                return fonts.font(family, (Integer) sizeSpinner.getValue());
        }
        Font font = UIManager.getFont("Table.font");
        return font != null ? font : getFont();
    }

    private void refreshPreview() {
        int band = effectiveBand();
        int specified = (Integer) heightSpinner.getValue();
        effective.setText(manualHeight.isSelected() && specified < bandFloor()
                ? "適用される段の高さ: " + band + " px（最小値 " + bandFloor() + " px）"
                : "適用される段の高さ: " + band + " px");
        sample.setBandHeight(band);
        sample.revalidate();
        sample.repaint();
        refreshFontInfo();
    }

    private void refreshFontInfo() {
        if (!fontCustom.isSelected()) {
            Font font = sampleFont();
            fontInfo.setText("システム既定（現在: " + font.getFontName() + " " + font.getSize() + " pt）");
            return;
        }
        String family = (String) familyBox.getSelectedItem();
        int size = (Integer) sizeSpinner.getValue();
        if (family == null || !fonts.available(family)) {
            fontInfo.setText("指定フォント「" + family + "」" + size + " pt はこの環境にありません。"
                    + "システム既定で表示されます（指定値は保持されます）。");
        } else {
            fontInfo.setText("使用フォント: " + family + " " + size + " pt");
        }
    }

    GridDisplay value() {
        String family = fontCustom.isSelected() ? (String) familyBox.getSelectedItem() : null;
        float size = fontCustom.isSelected() ? (Integer) sizeSpinner.getValue() : 0f;
        if (manualHeight.isSelected()) {
            return new GridDisplay(GridDisplay.HeightMode.MANUAL, (Integer) heightSpinner.getValue(),
                    family, size);
        }
        return new GridDisplay(GridDisplay.HeightMode.AUTO, 0, family, size);
    }

    /** Two-band miniature of a data cell: character line over hex line. */
    private final class SampleBand extends JPanel {
        // -1 until refreshPreview runs; the fonts catalog is only assigned in the constructor.
        private int band = -1;

        void setBandHeight(int height) { band = height; }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Font primary = sampleFont();
            Font fallback = GridFonts.glyphFallback(primary);
            FontMetrics fm = g.getFontMetrics(primary);
            int bandHeight = band >= 0 ? band : bandFloor();
            drawBand(g, primary, fallback, fm, "Aあ4F", 0, bandHeight);
            drawBand(g, primary, fallback, fm, "4F A0", bandHeight, getHeight() - bandHeight);
        }

        private void drawBand(Graphics g, Font primary, Font fallback, FontMetrics fm, String text,
                int y, int height) {
            int baseline = y + (height - fm.getHeight()) / 2 + fm.getAscent();
            g.setColor(getForeground());
            int width = GlyphText.width(g, text, primary, fallback);
            int x = Math.max(4, (getWidth() - width) / 2);
            GlyphText.draw(g, text, x, baseline, primary, fallback);
        }
    }
}
