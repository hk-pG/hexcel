package jp.hexcel.ui;

import java.awt.FlowLayout;
import java.util.function.Consumer;
import javax.swing.ButtonGroup;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import jp.hexcel.ui.grid.PasteMode;

/** Two visible paste modes. Reflecting a tab never changes its mode or reads the clipboard. */
final class PasteModeControl extends JPanel {
    private final JToggleButton hex = new JToggleButton("HEX");
    private final JToggleButton text = new JToggleButton("文字");

    PasteModeControl(Consumer<PasteMode> change) {
        super(new FlowLayout(FlowLayout.LEADING, 2, 0));
        JLabel label = new JLabel("貼り付け");
        label.setLabelFor(hex);
        add(label);
        var group = new ButtonGroup();
        group.add(hex);
        group.add(text);
        add(hex);
        add(text);
        getAccessibleContext().setAccessibleName("グリッドの貼り付け方式");
        hex.getAccessibleContext().setAccessibleName("グリッドに HEX として貼り付け");
        hex.addActionListener(e -> change.accept(PasteMode.HEX));
        text.addActionListener(e -> change.accept(PasteMode.TEXT));
        reflect(false, PasteMode.HEX, "");
    }

    void reflect(boolean preview, PasteMode mode, String charset) {
        hex.setSelected(!preview || mode == PasteMode.HEX);
        text.setSelected(preview && mode == PasteMode.TEXT);
        hex.setEnabled(preview);
        text.setEnabled(preview);
        text.getAccessibleContext().setAccessibleName("グリッドに文字として貼り付け " + charset);
        String tip = preview ? "貼り付ける文字を " + charset + " でバイトに変換します。"
                : "文字プレビューをオンにすると文字貼り付けを選べます。";
        setToolTipText(tip);
        text.setToolTipText(tip);
        hex.setToolTipText(preview ? "貼り付け元を大文字・小文字の2桁HEXとして読みます。" : tip);
    }
}
