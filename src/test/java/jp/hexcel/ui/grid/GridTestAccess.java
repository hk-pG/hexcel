package jp.hexcel.ui.grid;

import java.awt.Font;
import java.awt.FontMetrics;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jp.hexcel.core.edit.EditSession;

/** Grid setup and observations shared with the window integration tests. */
public final class GridTestAccess {
    private GridTestAccess() {}

    public static HexGrid newGrid(EditSession session, int width) {
        return new HexGrid(session, width, () -> {
        });
    }

    public static void reveal(HexGrid grid, long index) {
        grid.navigation().reveal(index);
    }

    public static long byteIndexAt(HexGrid grid, int row, int column) {
        return grid.navigation().indexAt(row, column);
    }

    public static long selectedByteIndex(HexGrid grid) {
        return grid.navigation().getSelectedIndex();
    }

    public static void inputHexDigit(HexGrid grid, int digit) {
        grid.input().input(digit);
    }

    public static void editRangeAt(HexGrid grid, int column) {
        grid.columnHeader().editColumnNameAt(column);
    }

    public static void setColumnName(HexGrid grid, int column, String name) {
        grid.columnNames().updateHeader(column, name);
    }

    public static String columnName(HexGrid grid, int column) {
        return grid.columnNames().get(column);
    }

    public static long currentSearchHit(HexGrid grid) {
        return grid.search().getCurrentHit();
    }

    public static boolean isSearchRunning(HexGrid grid) {
        return grid.search().isRunning();
    }

    public static RuntimeException searchFailure(HexGrid grid) {
        return grid.search().getFailure();
    }

    public static void setSearchBudget(HexGrid grid, int budget) {
        grid.search().setBudget(budget);
    }

    public static void setSearchChunkHook(HexGrid grid, Runnable hook) {
        grid.search().setChunkHook(hook);
    }

    public static GridPalette palette(HexGrid grid) {
        return grid.palette();
    }

    public static int bandHeight(HexGrid grid) {
        return grid.geometry().getMetrics().bandHeight();
    }

    public static FontMetrics headingMetrics(HexGrid grid) {
        return grid.geometry().getMetrics().headings();
    }

    public static int headerPadding() {
        return GridMetrics.HEADER_PADDING;
    }

    public static int displayHeight(GridDisplay display) {
        return display.heightPx;
    }

    public static GridDisplay manualDisplay(int height, String family, float size) {
        return new GridDisplay(GridDisplay.HeightMode.MANUAL, height, family, size);
    }

    public static GridDisplay automaticDisplay(String family, float size) {
        return new GridDisplay(GridDisplay.HeightMode.AUTO, 0, family, size);
    }

    public static GridFonts testFonts() {
        return new FakeFonts();
    }

    private static final class FakeFonts implements GridFonts {
        private final Map<String, Font> fonts = new HashMap<>();

        FakeFonts() {
            fonts.put("Fake Serif", new Font(Font.SERIF, Font.PLAIN, 12));
            fonts.put("Fake Mono", new Font(Font.MONOSPACED, Font.PLAIN, 12));
            fonts.put(".System", new Font(Font.DIALOG, Font.PLAIN, 12));
        }

        public List<String> families() { return List.of(".System", "Fake Mono", "Fake Serif"); }

        public boolean available(String family) { return fonts.containsKey(family); }

        public Font font(String family, float points) {
            return fonts.get(family).deriveFont(points);
        }
    }

}
