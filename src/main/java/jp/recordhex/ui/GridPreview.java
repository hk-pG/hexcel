package jp.recordhex.ui;

import jp.recordhex.core.EditSession;
import jp.recordhex.core.RecordText;
import jp.recordhex.core.WrapLayout;

import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.util.Arrays;

/** Decodes and retains one logical row of character cells for this grid. */
final class GridPreview {
    private final EditSession session;
    private long cachedRow = Long.MIN_VALUE;
    private String[] cachedPreview = new String[0];

    GridPreview(EditSession session) {
        this.session = session;
    }

    String at(long logical, int column, WrapLayout layout, Charset charset) {
        if (cachedRow != logical) {
            cachedPreview = decodeRow(logical, layout, charset);
            cachedRow = logical;
        }
        return column < cachedPreview.length ? cachedPreview[column] : "";
    }

    void invalidate() { cachedRow = Long.MIN_VALUE; }

    private String[] decodeRow(long logical, WrapLayout layout, Charset charset) {
        long start = layout.index(logical, 0, session.size());
        if (start < 0) return new String[0];
        int length = (int) Math.min(layout.width(), session.size() - start);
        byte[] bytes = new byte[length];
        boolean[] readable = new boolean[length];
        for (int i = 0; i < length; i++) {
            try {
                bytes[i] = session.get(start + i);
                readable[i] = true;
            } catch (UncheckedIOException e) {
                readable[i] = false;
            }
        }
        String[] cells = new String[length];
        Arrays.fill(cells, "");
        int i = 0;
        while (i < length) {
            if (!readable[i]) {
                i++;
                continue;
            }
            int end = i + 1;
            while (end < length && readable[end])
                end++;
            String[] part = RecordText.preview(Arrays.copyOfRange(bytes, i, end), charset);
            System.arraycopy(part, 0, cells, i, part.length);
            i = end;
        }
        return cells;
    }
}
