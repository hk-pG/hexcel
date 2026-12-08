package jp.recordhex.ui;

import javax.swing.UIDefaults;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.metal.DefaultMetalTheme;

/** Only public JDK Swing APIs; no native theme integration. */
final class DarkMetalTheme extends DefaultMetalTheme {
    private static final ColorUIResource BASE = new ColorUIResource(0x282F39);
    private static final ColorUIResource FIELD = new ColorUIResource(0x181C22);
    private static final ColorUIResource TEXT = new ColorUIResource(0xF0F3F6);
    private static final ColorUIResource MUTED = new ColorUIResource(0xBEC8D4);
    private static final ColorUIResource SELECT = new ColorUIResource(0x244970);
    private static final ColorUIResource EDGE = new ColorUIResource(0x667483);

    public String getName() { return "Hexcel Dark"; }

    protected ColorUIResource getPrimary1() { return EDGE; }

    protected ColorUIResource getPrimary2() { return SELECT; }

    protected ColorUIResource getPrimary3() { return SELECT; }

    protected ColorUIResource getSecondary1() { return EDGE; }

    protected ColorUIResource getSecondary2() { return EDGE; }

    protected ColorUIResource getSecondary3() { return BASE; }

    protected ColorUIResource getBlack() { return TEXT; }

    protected ColorUIResource getWhite() { return FIELD; }

    public ColorUIResource getControlTextColor() { return TEXT; }

    public ColorUIResource getSystemTextColor() { return TEXT; }

    public ColorUIResource getUserTextColor() { return TEXT; }

    public ColorUIResource getMenuTextColor() { return TEXT; }

    public ColorUIResource getMenuSelectedForeground() { return TEXT; }

    public ColorUIResource getHighlightedTextColor() { return TEXT; }

    public ColorUIResource getInactiveControlTextColor() { return MUTED; }

    public ColorUIResource getInactiveSystemTextColor() { return MUTED; }

    public ColorUIResource getMenuDisabledForeground() { return MUTED; }

    public ColorUIResource getWindowBackground() { return FIELD; }

    public ColorUIResource getTextHighlightColor() { return SELECT; }

    public ColorUIResource getFocusColor() { return TEXT; }

    public void addCustomEntriesToTable(UIDefaults defaults) {
        super.addCustomEntriesToTable(defaults);
        defaults.putDefaults(new Object[] {
                "ToolTip.background", BASE, "ToolTip.foreground", TEXT,
                "TextField.caretForeground", TEXT, "TextField.inactiveForeground", MUTED,
                "ComboBox.disabledForeground", MUTED, "ComboBox.disabledBackground", BASE,
                "TabbedPane.selected", SELECT, "TabbedPane.contentAreaColor", BASE,
                "Table.focusCellForeground", TEXT, "Table.focusCellBackground", SELECT
        });
    }
}
