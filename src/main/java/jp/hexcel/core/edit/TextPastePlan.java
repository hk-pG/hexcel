package jp.hexcel.core.edit;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.LongToIntFunction;
import jp.hexcel.core.WrapLayout;
import jp.hexcel.core.edit.TextPastePlacement.Run;

/** One validated text paste. Planning only reads bytes; the session commits the whole plan once. */
public final class TextPastePlan {
    private static final int MAX_WRITES = 200_000;
    private static final int MAX_CHECKED_BYTES = 1_000_000;
    private static final int MAX_SAMPLES = 6;

    public enum Tail {
        KEEP, SPACE
    }

    /** A text destination projection, independent of how the application's layouts are stored. */
    public record Slot(String name, int start, int length, boolean text) {
        public Slot {
            Objects.requireNonNull(name);
            if (start < 0 || length < 1) throw new IllegalArgumentException("項目の位置が正しくありません。");
        }

        public long end() { return start + (long) length; }
    }

    /**
     * A logical selection; dimensions are inclusive counts, not screen coordinates. Fields are
     * the current tab's applied ranges, not the saved store, which may have changed independently.
     */
    public record Target(long firstRow, int firstColumn, long rows, int columns, int width,
            List<Slot> fields) {
        public Target {
            if (firstRow < 0 || firstColumn < 0 || rows < 1 || columns < 1 || firstColumn + (long) columns > width)
                throw new IllegalArgumentException("選択範囲が正しくありません。");
            fields = List.copyOf(fields);
        }

        public long lastColumn() { return firstColumn + (long) columns - 1; }
    }

    /** An independently decoded mapped field, kept only for the confirmation preview. */
    public record Sample(long record, int sourceColumn, String rendered) {
    }

    public record Preview(long firstRecord, long lastRecord, int firstByte, int lastByte, List<Sample> samples) {
        public Preview {
            samples = List.copyOf(samples);
        }
    }

    private final long[] indexes;
    private final byte[] values;
    private final int overwrittenBytes;
    private final int affectedRecords;
    private final Preview preview;

    private TextPastePlan(long[] indexes, byte[] values, int overwrittenBytes, int affectedRecords, Preview preview) {
        this.indexes = indexes;
        this.values = values;
        this.overwrittenBytes = overwrittenBytes;
        this.affectedRecords = affectedRecords;
        this.preview = preview;
    }

    public int overwrittenBytes() { return overwrittenBytes; }

    public int changedBytes() { return indexes.length; }

    public int affectedRecords() { return affectedRecords; }

    public Preview preview() { return preview; }

    long[] indexes() { return indexes; }

    byte[] values() { return values; }

    /**
     * Empty mapping: one source column at a byte anchor. Explicit mapping: one current TEXT field
     * per source column. An empty input cell never writes or pads the mapped field.
     */
    public static TextPastePlan prepare(TextPasteInput input, Target target, List<Slot> mapping,
            Tail tail, Charset charset, long fileSize, LongToIntFunction read) throws TextPasteException {
        Objects.requireNonNull(input);
        Objects.requireNonNull(target);
        Objects.requireNonNull(tail);
        Objects.requireNonNull(charset);
        Objects.requireNonNull(read);
        var placement = new TextPastePlacement(input, target, List.copyOf(mapping), tail);
        return new Planner(input, target, placement, new TextPasteEncoding(charset), fileSize, read).prepare();
    }

    private static final class Planner {
        private final TextPasteInput input;
        private final Target target;
        private final TextPastePlacement placement;
        private final TextPasteEncoding encoding;
        private final long fileSize;
        private final LongToIntFunction read;
        private final WrapLayout layout;
        private final Changes changes = new Changes();
        private int inspected;
        private int planned;
        private int records;
        private long firstRecord = -1;
        private long lastRecord = -1;
        private int firstByte = -1;
        private int lastByte = -1;
        private final List<Sample> samples = new ArrayList<>();

        Planner(TextPasteInput input, Target target, TextPastePlacement placement,
                TextPasteEncoding encoding, long fileSize, LongToIntFunction read) {
            this.input = input;
            this.target = target;
            this.placement = placement;
            this.encoding = encoding;
            this.fileSize = fileSize;
            this.read = read;
            this.layout = new WrapLayout(target.width());
        }

        TextPastePlan prepare() throws TextPasteException {
            for (int srcRow = 0; srcRow < input.rowCount(); srcRow++)
                planRow(srcRow);
            return changes.toPlan(planned, records, new Preview(firstRecord, lastRecord, firstByte, lastByte, samples));
        }

        private void planRow(int row) throws TextPasteException {
            long logicalRow = logicalRow(row);
            long first = layout.index(logicalRow, 0, fileSize);
            int length = first < 0 ? 0 : (int) Math.min(target.width(), fileSize - first);
            var runs = rowRuns(row, length);
            if (runs.isEmpty()) return;
            if (firstRecord < 0) firstRecord = logicalRow;
            lastRecord = logicalRow;
            records++;
            // Read-order offsets keep the first changed byte deterministic for Undo/Redo.
            runs.sort(Comparator.comparingInt(Run::column));
            for (Run run : runs)
                planRun(first, logicalRow, run, row);
        }

        private long logicalRow(int sourceRow) {
            try {
                return Math.addExact(target.firstRow(), sourceRow);
            } catch (ArithmeticException ex) {
                return -1;
            }
        }

        private List<Run> rowRuns(int row, int recordBytes) throws TextPasteException {
            var runs = new ArrayList<Run>();
            for (int column = 0; column < input.columnCount(); column++) {
                String value = input.cell(row, column);
                if (value.isEmpty()) continue;
                byte[] encoded = encoding.encode(value, row, column);
                Run run = placement.place(encoded, row, column, recordBytes, MAX_WRITES - planned);
                planned += run.bytes().length;
                runs.add(run);
            }
            return runs;
        }

        private void planRun(long first, long logicalRow, Run run, int row) throws TextPasteException {
            TextPastePlacement.requireBudget(run.scopeLength(), MAX_CHECKED_BYTES - inspected);
            inspected += run.scopeLength();
            long origin = first + run.scopeStart();
            byte[] prior = new byte[run.scopeLength()];
            for (int i = 0; i < prior.length; i++)
                prior[i] = (byte) read.applyAsInt(origin + i);
            byte[] after = prior.clone();
            int start = run.column() - run.scopeStart();
            int end = start + run.bytes().length;
            System.arraycopy(run.bytes(), 0, after, start, run.bytes().length);
            encoding.checkBoundaries(prior, after, start, end, row, run.sourceColumn(), placement.mapped());
            firstByte = firstByte < 0 ? run.column() : Math.min(firstByte, run.column());
            lastByte = Math.max(lastByte, run.column() + run.bytes().length - 1);
            if (placement.mapped() && samples.size() < MAX_SAMPLES)
                samples.add(new Sample(logicalRow, run.sourceColumn(), encoding.renderSample(after)));
            for (int at = start; at < end; at++)
                if (prior[at] != after[at]) changes.add(origin + at, after[at]);
        }

    }

    public static String charsetLabel(Charset charset) { return TextPasteEncoding.label(charset); }

    /** Primitive writes only; bounds checks precede allocation at each growth point. */
    private static final class Changes {
        private long[] indexes = new long[0];
        private byte[] values = new byte[0];
        private int size;

        void add(long index, byte value) {
            if (size == indexes.length) {
                int capacity = Math.min(MAX_WRITES, Math.max(16, indexes.length * 2));
                indexes = Arrays.copyOf(indexes, capacity);
                values = Arrays.copyOf(values, capacity);
            }
            indexes[size] = index;
            values[size++] = value;
        }

        TextPastePlan toPlan(int planned, int records, Preview preview) {
            return new TextPastePlan(Arrays.copyOf(indexes, size), Arrays.copyOf(values, size), planned, records,
                    preview);
        }
    }
}
