package jp.recordhex.ui;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ItemEvent;
import java.util.Objects;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.UIManager;
import javax.swing.event.ChangeEvent;

/**
 * Editor panel for 表示 → グリッド表示設定. Shows a small two-band sample and the band
 * height that will actually be applied; OK returns {@link #value()}, cancel discards it.
 */
final class GridSettingsPanel extends JPanel {
    private static final int MIN_MANUAL = 8;
    private static final int MAX_MANUAL = 512;

    private final GridDisplay current;
    private final JRadioButton autoHeight = new JRadioButton("自動", true);
    private final JRadioButton manualHeight = new JRadioButton("手動");
    private final JSpinner heightSpinner = new JSpinner(new SpinnerNumberModel(24, MIN_MANUAL, MAX_MANUAL, 1));
    private final JLabel effective = new JLabel();
    private final SampleBand sample = new SampleBand();

    GridSettingsPanel(GridDisplay current) {
        this.current = Objects.requireNonNull(current);
        setLayout(new GridBagLayout());
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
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

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 0, 2, 0);
        add(new JLabel("1段の高さ"), c);
        c.gridy = 1;
        JPanel radios = new JPanel();
        radios.add(autoHeight);
        radios.add(manualHeight);
        radios.add(new JLabel("  "));
        radios.add(heightSpinner);
        radios.add(new JLabel(" px（論理ピクセル）"));
        add(radios, c);
        c.gridy = 2;
        add(effective, c);
        c.gridy = 3;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        sample.setPreferredSize(new Dimension(220, 2 * bandFloor() + 12));
        add(sample, c);
        c.gridy = 4;
        c.fill = GridBagConstraints.NONE;
        c.weightx = 0;
        add(new JLabel("文字プレビューの上段・下段と、Hexのみ表示のセルに共通で適用されます。"), c);
        refreshPreview();
    }

    /** Smallest band height for the current table font; the dialog shows the same floor the grid uses. */
    private int bandFloor() {
        FontMetrics metrics = getFontMetrics(UIManager.getFont("Table.font"));
        return metrics.getHeight() + 2 * HexGrid.PREVIEW_PADDING;
    }

    private int effectiveBand() {
        if (!manualHeight.isSelected()) return bandFloor();
        return Math.max((Integer) heightSpinner.getValue(), bandFloor());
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
    }

    GridDisplay value() {
        if (manualHeight.isSelected()) {
            return new GridDisplay(GridDisplay.HeightMode.MANUAL, (Integer) heightSpinner.getValue(),
                    currentFontFamily(), currentFontSize());
        }
        return new GridDisplay(GridDisplay.HeightMode.AUTO, 0, currentFontFamily(), currentFontSize());
    }

    // Font section hooks; the font picker reports its selection through these.
    String currentFontFamily() { return current.fontFamily; }

    float currentFontSize() { return current.fontSize; }

    /** Two-band miniature of a data cell: character line over hex line. */
    private final class SampleBand extends JPanel {
        private int band = bandFloor();

        void setBandHeight(int height) { band = height; }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            g.setFont(UIManager.getFont("Table.font"));
            FontMetrics fm = g.getFontMetrics();
            int mid = getHeight() / 2;
            drawBand(g, fm, "Aあ", 0, mid);
            drawBand(g, fm, "A4", mid, getHeight() - mid);
        }

        private void drawBand(Graphics g, FontMetrics fm, String text, int y, int height) {
            int baseline = y + (height - fm.getHeight()) / 2 + fm.getAscent();
            int x = Math.max(4, (getWidth() - fm.stringWidth(text)) / 2);
            g.setColor(getForeground());
            g.drawString(text, x, baseline);
        }
    }
}
