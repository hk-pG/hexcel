package jp.hexcel.ui.grid;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.util.function.IntConsumer;
import javax.swing.JViewport;
import jp.hexcel.core.layout.LayoutField;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableColumnModel;

/** Paints column headings and delegates name edits for one grid. */
final class GridColumnHeader extends JTableHeader {
    private final Access access;
    private ColumnNamePrompter columnNamePrompter = (column, current) -> null;
    private JPopupMenu headerMenu;
    private int headerPopupColumn = -1;
    private final JMenuItem editName = new JMenuItem("列名を編集");
    private IntConsumer editRange;

    GridColumnHeader(TableColumnModel columnModel, Access access) {
        super(columnModel);
        this.access = access;
        // Range text follows the visible part of a span. Do not reuse stale label pixels on scroll.
        addHierarchyListener(e -> {
            if (getParent() instanceof JViewport viewport)
                viewport.setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
        });
    }

    interface Access {
        GridMetrics metrics();

        GridPalette palette();

        String columnName(int column);

        GridNamedRanges ranges();

        boolean canEditName(int column);

        void setColumnName(int column, String name);
    }

    @Override
    public Dimension getPreferredSize() {
        GridMetrics metrics = access == null ? null : access.metrics();
        if (metrics == null) return super.getPreferredSize();
        return new Dimension(getColumnModel().getTotalColumnWidth(), metrics.headerHeight());
    }

    void setRangeEditor(IntConsumer action) {
        editRange = action;
        editName.setText("範囲名を編集…");
    }

    void editColumnNameAt(int column) {
        if (!access.canEditName(column)) return;
        if (editRange != null) {
            editRange.accept(column);
            return;
        }
        String next = columnNamePrompter.prompt(column, access.columnName(column));
        if (next != null) access.setColumnName(column, next);
    }

    void setColumnNamePrompter(ColumnNamePrompter prompter) {
        columnNamePrompter = prompter == null ? (column, current) -> null : prompter;
    }

    /** Asks the user for a column name. Returns null to cancel, "" to clear, else the new name. */
    @FunctionalInterface
    interface ColumnNamePrompter {
        String prompt(int column, String currentName);
    }

    JPopupMenu columnNameMenu() { return headerMenu; }

    void refreshMenuUI() {
        if (headerMenu != null) SwingUtilities.updateComponentTreeUI(headerMenu);
    }

    void installMenu() {
        setDefaultRenderer(new HeaderRenderer());
        JPopupMenu menu = new JPopupMenu();
        headerMenu = menu;
        editName.addActionListener(e -> editColumnNameAt(headerPopupColumn));
        menu.add(editName);
        MouseAdapter trigger = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) { maybePopup(e); }

            @Override
            public void mouseReleased(MouseEvent e) { maybePopup(e); }

            private void maybePopup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int column = columnAtPoint(e.getPoint());
                if (column < 0) return;
                headerPopupColumn = column;
                menu.show(GridColumnHeader.this, e.getX(), e.getY());
            }
        };
        addMouseListener(trigger);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        if (access.ranges().visible(getColumnModel().getColumnCount()))
            GridRangeBand.paint(this, graphics, access);
    }

    /** Paints fixed baselines with the same theme font used to size the whole header. */
    private final class HeaderRenderer extends DefaultTableCellRenderer {
        private String number;
        private String name;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                boolean focus, int row, int column) {
            super.getTableCellRendererComponent(table, value, selected, focus, row, column);
            GridMetrics metrics = access.metrics();
            GridPalette palette = access.palette();
            setBackground(palette == GridPalette.LIGHT ? table.getBackground()
                    : GridColumnHeader.this.getBackground());
            setForeground(palette == GridPalette.LIGHT ? table.getForeground()
                    : GridColumnHeader.this.getForeground());
            LayoutField field = access.ranges().at(column);
            String columnName = field == null ? access.columnName(column) : "";
            String headerText = GridColumnNames.headerText(column,
                    field == null ? columnName : GridNamedRanges.description(field));
            setToolTipText(headerText);
            setFont(metrics.headingFont());
            setBorder(null);
            setText("");
            number = Integer.toString(column + 1);
            name = metrics.visibleColumnName(columnName, getColumnModel().getColumn(column).getWidth());
            getAccessibleContext().setAccessibleName(headerText);
            return this;
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            GridMetrics metrics = access.metrics();
            graphics.setFont(metrics.headingFont());
            graphics.setColor(getForeground());
            drawLine(graphics, number, 0, metrics);
            if (!name.isEmpty()) drawLine(graphics, name, 1, metrics);
        }

        private void drawLine(Graphics graphics, String text, int line, GridMetrics metrics) {
            int x = (getWidth() - metrics.headings().stringWidth(text)) / 2;
            graphics.drawString(text, x, metrics.headerBaseline(line));
        }
    }
}
