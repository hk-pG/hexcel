package jp.hexcel.ui;

import jp.hexcel.ui.grid.GridPalette;

import javax.swing.UIManager;
import javax.swing.plaf.metal.MetalLookAndFeel;

enum AppTheme {
    LIGHT("light", GridPalette.LIGHT), DARK("dark", GridPalette.DARK);

    final String value;
    final GridPalette palette;

    AppTheme(String value, GridPalette palette) {
        this.value = value;
        this.palette = palette;
    }

    static AppTheme parse(String value) { return "dark".equals(value) ? DARK : LIGHT; }

    void install() throws Exception {
        if (this == DARK) {
            MetalLookAndFeel.setCurrentTheme(new DarkMetalTheme());
            UIManager.setLookAndFeel(new MetalLookAndFeel());
        } else {
            MetalLookAndFeel.setCurrentTheme(new javax.swing.plaf.metal.OceanTheme());
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        }
    }
}
