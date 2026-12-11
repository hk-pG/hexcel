package jp.hexcel.ui.grid;

import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.UIManager;
import javax.swing.table.TableColumn;

/** Applies the palette and column dimensions to the table. */
final class GridAppearance {
    private GridAppearance() {}

    static void apply(JTable table, GridColumnHeader columnHeader, GridRowHeader rowHeader, GridPalette colors) {
        if (colors == GridPalette.LIGHT)
            applySystemColors(table);
        else
            applyDarkColors(table, colors);
        table.setGridColor(colors.GRID());
        columnHeader.refreshMenuUI();
        if (table.getDefaultRenderer(Object.class) instanceof JComponent renderer) renderer.updateUI();
        if (table.getTableHeader().getDefaultRenderer() instanceof JComponent renderer) renderer.updateUI();
        if (rowHeader != null) rowHeader.refresh();
        table.revalidate();
        table.repaint();
    }

    /** Preserve the original light appearance, including platform-specific header colors. */
    private static void applySystemColors(JTable table) {
        table.setBackground(UIManager.getColor("Table.background"));
        table.setForeground(UIManager.getColor("Table.foreground"));
        table.setSelectionBackground(UIManager.getColor("Table.selectionBackground"));
        table.setSelectionForeground(UIManager.getColor("Table.selectionForeground"));
        table.getTableHeader().setBackground(UIManager.getColor("TableHeader.background"));
        table.getTableHeader().setForeground(UIManager.getColor("TableHeader.foreground"));
    }

    private static void applyDarkColors(JTable table, GridPalette colors) {
        table.setBackground(colors.BACKGROUND());
        table.setForeground(colors.INK());
        table.setSelectionBackground(colors.SELECT_BG());
        table.setSelectionForeground(colors.INK());
        table.getTableHeader().setBackground(colors.HEADER_BG());
        table.getTableHeader().setForeground(colors.HEADER_INK());
    }

    static void resizeColumns(JTable table, int side) {
        for (int i = 0; i < table.getColumnCount(); i++) {
            TableColumn column = table.getColumnModel().getColumn(i);
            column.setMinWidth(side);
            column.setMaxWidth(side);
            column.setPreferredWidth(side);
            column.setWidth(side);
        }
    }
}
