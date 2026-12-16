package jp.hexcel.core.edit;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.LongToIntFunction;
import jp.hexcel.core.RecordText;
import jp.hexcel.core.WrapLayout;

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

    private record Run(int column, byte[] bytes, int sourceColumn, int scopeStart, int scopeLength) {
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
        return new Planner(input, target, List.copyOf(mapping), tail, charset, fileSize, read).prepare();
    }

    private static final class Planner {
        private final TextPasteInput input;
        private final Target target;
        private final List<Slot> mapping;
        private final Tail tail;
        private final Charset charset;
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

        Planner(TextPasteInput input, Target target, List<Slot> mapping, Tail tail,
                Charset charset, long fileSize, LongToIntFunction read) {
            this.input = input;
            this.target = target;
            this.mapping = mapping;
            this.tail = tail;
            this.charset = charset;
            this.fileSize = fileSize;
            this.read = read;
            this.layout = new WrapLayout(target.width());
        }

        TextPastePlan prepare() throws TextPasteException {
            validateMapping();
            for (int srcRow = 0; srcRow < input.rowCount(); srcRow++)
                planRow(srcRow);
            return changes.toPlan(planned, records, new Preview(firstRecord, lastRecord, firstByte, lastByte, samples));
        }

        private void validateMapping() throws TextPasteException {
            boolean anchor = target.rows() == 1 && target.columns() == 1;
            if (!anchor && target.rows() != input.rowCount())
                throw new TextPasteException("貼り付け元と選択の行数が違います。起点1セル、または同じ行数を選んでください。");
            if (mapping.isEmpty()) {
                if (input.columnCount() != 1 || target.columns() != 1 || tail != Tail.KEEP)
                    throw new TextPasteException("複数列を貼るには、対応する TEXT 項目を指定してください。");
                return;
            }
            if (mapping.size() != input.columnCount())
                throw new TextPasteException("すべてのコピー元の列に貼り付け先の TEXT 項目を割り当ててください。");
            // Layout types are not needed here. Validate only the projected byte coordinates.
            long previousEnd = 0;
            for (Slot slot : mapping.stream().sorted(Comparator.comparingInt(Slot::start)).toList()) {
                if (slot.start() < previousEnd || slot.end() > target.width())
                    throw new TextPasteException("貼り付け先が重複しているか、現在のレコード長に収まりません。");
                previousEnd = slot.end();
            }
            var available = new HashSet<>(target.fields());
            for (int c = 0; c < mapping.size(); c++) {
                Slot field = mapping.get(c);
                if (!field.text() || !available.contains(field))
                    throw new TextPasteException(1, c + 1, "現在のレイアウトの TEXT 項目を指定してください。");
                if (target.columns() != 1
                        && (field.start() < target.firstColumn() || field.end() - 1L > target.lastColumn()))
                    throw new TextPasteException(1, c + 1, "項目全体が含まれるように貼り付け先を選んでください。");
            }
        }

        private void planRow(int row) throws TextPasteException {
            long logicalRow;
            try {
                logicalRow = Math.addExact(target.firstRow(), row);
            } catch (ArithmeticException ex) {
                logicalRow = -1;
            }
            long first = layout.index(logicalRow, 0, fileSize);
            int length = first < 0 ? 0 : (int) Math.min(target.width(), fileSize - first);
            var runs = new ArrayList<Run>();
            for (int column = 0; column < input.columnCount(); column++) {
                String value = input.cell(row, column);
                if (value.isEmpty()) continue;
                byte[] encoded = encode(value, row, column);
                Run run = place(encoded, row, column, length);
                if (run.bytes().length > MAX_WRITES - planned) throw tooLarge();
                planned += run.bytes().length;
                runs.add(run);
            }
            if (runs.isEmpty()) return;
            if (firstRecord < 0) firstRecord = logicalRow;
            lastRecord = logicalRow;
            records++;
            // Read-order offsets keep the first changed byte deterministic for Undo/Redo.
            runs.sort(Comparator.comparingInt(Run::column));
            for (Run run : runs)
                planRun(first, logicalRow, run, row);
        }

        private void planRun(long first, long logicalRow, Run run, int row) throws TextPasteException {
            if (run.scopeLength() > MAX_CHECKED_BYTES - inspected) throw tooLarge();
            inspected += run.scopeLength();
            long origin = first + run.scopeStart();
            byte[] prior = new byte[run.scopeLength()];
            for (int i = 0; i < prior.length; i++)
                prior[i] = (byte) read.applyAsInt(origin + i);
            byte[] after = prior.clone();
            int start = run.column() - run.scopeStart();
            int end = start + run.bytes().length;
            System.arraycopy(run.bytes(), 0, after, start, run.bytes().length);
            checkBoundaries(prior, after, start, end, row, run.sourceColumn());
            firstByte = firstByte < 0 ? run.column() : Math.min(firstByte, run.column());
            lastByte = Math.max(lastByte, run.column() + run.bytes().length - 1);
            if (!mapping.isEmpty() && samples.size() < MAX_SAMPLES)
                samples.add(new Sample(logicalRow, run.sourceColumn(), renderSample(after)));
            for (int at = start; at < end; at++)
                if (prior[at] != after[at]) changes.add(origin + at, after[at]);
        }

        private String renderSample(byte[] bytes) {
            try {
                String decoded = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                boolean cut = decoded.codePointCount(0, decoded.length()) > 48;
                int end = cut ? decoded.offsetByCodePoints(0, 48) : decoded.length();
                var value = new StringBuilder();
                decoded.substring(0, end).codePoints().forEach(cp -> {
                    if (Character.isISOControl(cp))
                        value.append("⟨").append(String.format("%02X", cp)).append("⟩");
                    else
                        value.appendCodePoint(cp);
                });
                return "「" + value + (cut ? "…" : "") + "」";
            } catch (CharacterCodingException ex) {
                return "（項目の一部に復号できないバイトが残ります）";
            }
        }

        private byte[] encode(String value, int row, int column) throws TextPasteException {
            byte[] encoded = RecordText.encode(value, charset);
            if (encoded == null)
                throw failure(row, column, "文字コード " + charsetLabel(charset) + " では表せない文字があります。");
            try {
                String decoded = charset.newDecoder().decode(ByteBuffer.wrap(encoded)).toString();
                if (!decoded.equals(value))
                    throw failure(row, column, "この文字コードでは元の文字と同じ表示になりません。");
            } catch (CharacterCodingException ex) {
                throw failure(row, column, "この文字コードでは元の文字と同じ表示になりません。");
            }
            return encoded;
        }

        private Run place(byte[] encoded, int row, int column, int length) throws TextPasteException {
            int start = target.firstColumn();
            int reserve = encoded.length;
            if (!mapping.isEmpty()) {
                Slot field = mapping.get(column);
                start = field.start();
                if (encoded.length > field.length()) throw widthFailure(row, column, encoded.length, field.length());
                // A field edit needs the entire declared field to exist, even when not padding.
                reserve = field.length();
            } else {
                int capacity = target.width() - start;
                if (encoded.length > capacity) throw widthFailure(row, column, encoded.length, capacity);
                long end = start + (long) encoded.length;
                for (Slot field : target.fields()) {
                    if (field.start() < end && field.end() > start &&
                            (!field.text() || field.start() > start || field.end() < end
                                    || field.end() > target.width()))
                        throw failure(row, column, "文字が項目の境界または TEXT 以外の項目にかかります。");
                }
            }
            if (reserve > length - start)
                throw widthFailure(row, column, reserve, Math.max(0, length - start));
            if (tail == Tail.SPACE && reserve > encoded.length) {
                if (reserve > MAX_WRITES - planned) throw tooLarge();
                int contentLength = encoded.length;
                encoded = Arrays.copyOf(encoded, reserve);
                Arrays.fill(encoded, contentLength, reserve, (byte) 0x20);
            }
            // A declared TEXT item is independent of adjacent bytes; a bare caret uses the row.
            return mapping.isEmpty() ? new Run(start, encoded, column, 0, length)
                    : new Run(start, encoded, column, start, reserve);
        }

        private void checkBoundaries(byte[] prior, byte[] after, int start, int end,
                int row, int column) throws TextPasteException {
            if (Arrays.equals(prior, after)) return;
            boolean[] beforeCuts = RecordText.continuationBytes(prior, charset);
            boolean[] afterCuts = RecordText.continuationBytes(after, charset);
            if (beforeCuts[start] || end < prior.length && beforeCuts[end]
                    || afterCuts[start] || end < after.length && afterCuts[end]) {
                String alternative = mapping.isEmpty()
                        ? "文字の境界を選ぶか、文字貼り付けの項目指定または HEX を使ってください。"
                        : "項目の残りを空白で埋める設定か、HEX を使ってください。";
                throw failure(row, column, "既存または貼り付け後の文字の途中で区切れます。" + alternative);
            }
        }
    }

    public static String charsetLabel(Charset charset) {
        return "windows-31j".equalsIgnoreCase(charset.name()) ? "MS932" : charset.name();
    }

    private static TextPasteException failure(int row, int column, String reason) {
        return new TextPasteException(row + 1, column + 1, reason);
    }

    private static TextPasteException widthFailure(int row, int column, int needed, int available) {
        return failure(row, column, "貼り付け先に収まりません（必要 " + needed + " バイト、空き " + available + " バイト）。");
    }

    private static TextPasteException tooLarge() {
        return new TextPasteException("書き換える範囲が大きすぎます。分けて貼り付けてください。");
    }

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
