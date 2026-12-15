package jp.hexcel.ui.grid;

import java.awt.Graphics;
import java.awt.Rectangle;
import javax.swing.table.JTableHeader;
import jp.hexcel.core.layout.LayoutField;

/** Paint once per intersecting field, above the individual byte-cell renderers. */
final class GridRangeBand {
    private GridRangeBand() {}

    static void paint(JTableHeader header, Graphics graphics, GridColumnHeader.Access access) {
        Rectangle visible = header.getVisibleRect();
        int columns = header.getColumnModel().getColumnCount();
        int first = header.getColumnModel().getColumnIndexAtX(visible.x);
        if (visible.isEmpty() || first < 0) return;
        int last = header.getColumnModel().getColumnIndexAtX(visible.x + visible.width - 1);
        if (last < 0) last = columns - 1;
        for (LayoutField field : access.ranges().intersecting(first, last)) {
            int end = field.start() + field.length() - 1;
            Rectangle span = header.getHeaderRect(field.start())
                    .union(header.getHeaderRect(Math.min(end, columns - 1)));
            Rectangle part = span.intersection(visible);
            if (part.isEmpty() || !graphics.hitClip(part.x, part.y, part.width, part.height)) continue;
            boolean left = part.x > span.x;
            boolean right = part.x + part.width < span.x + span.width || end >= columns;
            paintField(graphics, access, part, field.name(), left, right);
        }
    }

    private static void paintField(Graphics graphics, GridColumnHeader.Access access, Rectangle part, String name,
            boolean left, boolean right) {
        GridMetrics metrics = access.metrics();
        int y = GridMetrics.HEADER_PADDING + metrics.headings().getHeight();
        int height = metrics.headerHeight() - y;
        Graphics band = graphics.create(part.x, y, part.width, height);
        try {
            GridPalette palette = access.palette();
            band.setColor(palette.HEADER_BG());
            band.fillRect(0, 0, part.width, height);
            band.setColor(palette.GRID());
            if (!left) band.drawLine(0, 0, 0, height - 1);
            if (!right) band.drawLine(part.width - 1, 0, part.width - 1, height - 1);
            band.drawLine(0, height - 1, part.width - 1, height - 1);
            band.setColor(palette.HEADER_INK());
            band.setFont(metrics.headingFont());
            String label = label(metrics, name, part.width, left, right);
            int x = (part.width - metrics.headings().stringWidth(label)) / 2;
            band.drawString(label, x, metrics.headerBaseline(1) - y);
        } finally {
            band.dispose();
        }
    }

    /** A short field may not even fit one kanji and an ellipsis; its full name is in the selection panel. */
    static String label(GridMetrics metrics, String name, int width, boolean left, boolean right) {
        String before = left ? "‹" : "";
        String after = right ? "›" : "";
        int available = width - metrics.headings().stringWidth(before + after);
        String shown = metrics.visibleColumnName(name, available);
        if (shown.isEmpty() || shown.equals("…")) shown = "◆";
        String label = before + shown + after;
        if (metrics.headings().stringWidth(label) <= width - 2) return label;
        return metrics.headings().stringWidth("◆") <= width - 2 ? "◆" : "";
    }
}
