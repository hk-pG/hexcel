package jp.hexcel.core.layout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import jp.hexcel.core.edit.ByteSource;
import jp.hexcel.core.edit.EditSession;
import jp.hexcel.core.WrapLayout;

/** Synchronous, streaming export. Call from a worker and keep the source stable until it returns. */
public final class LayoutExport {
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    private static final HexFormat BYTE_HEX = HEX.withDelimiter(" ");

    public record Result(long invalidText, long invalidPacked, long truncated) {
    }

    /** Suppressed on the original cancellation or write failure when partial output may remain. */
    public static final class CleanupException extends IOException {
        public CleanupException(Path temp, Throwable cause) {
            super("一時ファイルを削除できませんでした。次の場所を確認してください。\n" + temp, cause);
        }
    }

    @FunctionalInterface
    public interface Progress {
        void update(long completed, long total);
    }

    private LayoutExport() {}

    /** For UI compatibility warnings only; TSV itself does not impose this limit. */
    public static final int EXCEL_MAX_COLUMNS = 16_384;
    public static final int EXCEL_MAX_FIELDS = EXCEL_MAX_COLUMNS - LayoutField.EXPORT_HEADERS.size();

    /** Creates an export-only field for each contiguous gap in a snapshot of the active layout. */
    public static List<LayoutField> candidateFields(int width, List<LayoutField> fields) {
        List<LayoutField> candidates = new ArrayList<>();
        int next = 0;
        for (LayoutField field : LayoutField.validateRanges(width, fields)) {
            appendGap(candidates, next, field.start());
            candidates.add(field);
            next = field.start() + field.length();
        }
        appendGap(candidates, next, width);
        return List.copyOf(candidates);
    }

    private static void appendGap(List<LayoutField> fields, int start, int end) {
        if (start >= end) return;
        String range = start + 1 == end ? Integer.toString(end) : (start + 1) + "-" + end;
        fields.add(new LayoutField("未命名 (" + range + ")", start, end - start, LayoutField.Type.HEX, 0, 0));
    }

    /**
     * Exports the session's logical bytes, including edits. The caller must prevent concurrent
     * mutations and closure until this call returns. Rendering may read the app's synchronized file
     * source or immutable in-memory source while the session is stable.
     */
    public static Result writeSession(EditSession session, SavedLayout layout, Charset charset, Path destination,
            Collection<Path> protectedPaths, BooleanSupplier cancelled, Progress progress)
            throws IOException {
        List<Path> paths = new ArrayList<>(protectedPaths);
        if (session.file() != null) paths.add(session.file());
        ByteSource source = new ByteSource() {
            public long size() { return session.size(); }

            public byte get(long index) { return session.get(index); }
        };
        return write(source, layout, charset, destination, paths, cancelled, progress);
    }

    /**
     * Checks paths for the save dialog before confirming overwrite. Include all open files and
     * the layout settings file in {@code protectedPaths}. The same check runs again before commit.
     */
    public static void checkDestination(Path destination, Collection<Path> protectedPaths) throws IOException {
        Path target = destination.toAbsolutePath();
        Path parent = target.getParent();
        if (parent == null || Files.isDirectory(target)) throw new IOException("出力先がファイルではありません: " + target);
        Path entry = parent.toRealPath().resolve(target.getFileName());
        for (Path path : protectedPaths) {
            if (sameDestination(entry, path.toAbsolutePath())) {
                throw new IOException("開いているファイルまたはレイアウト設定には出力できません: " + target);
            }
        }
    }

    private static boolean sameDestination(Path target, Path protectedPath) throws IOException {
        if (target.equals(protectedPath.normalize())) return true;
        try {
            if (Files.isSameFile(target, protectedPath)) return true;
        } catch (NoSuchFileException missing) {
            // Either entry may not exist yet, as with a fresh layout settings file.
        }
        try {
            return target.equals(protectedPath.getParent().toRealPath().resolve(protectedPath.getFileName()));
        } catch (NoSuchFileException missing) {
            return false;
        }
    }

    /** Replaces a destination already approved by the caller. Does not close the source. */
    public static Result write(ByteSource source, SavedLayout layout, Charset charset, Path destination,
            Collection<Path> protectedPaths, BooleanSupplier cancelled, Progress progress)
            throws IOException {
        return write(source, layout, charset, destination, protectedPaths, cancelled, progress, ExportIo.STANDARD);
    }

    static Result write(ByteSource source, SavedLayout layout, Charset charset, Path destination,
            Collection<Path> protectedPaths, BooleanSupplier cancelled, Progress progress, ExportIo io)
            throws IOException {
        if (layout.fields().isEmpty()) throw new IllegalArgumentException("エクスポートする項目がありません");
        checkCancelled(cancelled);
        Path target = destination.toAbsolutePath();
        List<Path> protectedCopy = List.copyOf(protectedPaths);
        checkDestination(target, protectedCopy);
        Path temp = Files.createTempFile(target.getParent(), ".hexcel-export-", ".tmp");
        try {
            Result result = writeTemp(temp, source, layout, charset, cancelled, progress);
            checkDestination(target, protectedCopy);
            // Preserve the previous output's mode. For a symlink, the move replaces only its entry.
            if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                io.preservePermissions(temp, target, null);
            }
            checkCancelled(cancelled);
            io.replace(temp, target);
            return result;
        } catch (IOException | RuntimeException | Error failure) {
            try {
                io.deleteTemporary(temp);
            } catch (IOException | SecurityException cleanupFailure) {
                failure.addSuppressed(new CleanupException(temp, cleanupFailure));
            }
            throw failure;
        }
    }

    private static Result writeTemp(Path temp, ByteSource source, SavedLayout layout, Charset charset,
            BooleanSupplier cancelled, Progress progress) throws IOException {
        try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            return serialize(out, source, layout, charset, cancelled, progress);
        } catch (UncheckedIOException e) {
            for (Throwable suppressed : e.getSuppressed())
                e.getCause().addSuppressed(suppressed);
            throw e.getCause();
        }
    }

    private static Result serialize(Writer out, ByteSource source, SavedLayout layout, Charset charset,
            BooleanSupplier cancelled, Progress progress) throws IOException {
        writeHeader(out, layout.fields());

        WrapLayout wrap = new WrapLayout(layout.width());
        byte[] record = new byte[wrap.width()];
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        long size = source.size();
        long rows = wrap.rows(size);
        RecordWriter records = new RecordWriter(out, decoder, layout.fields(), record);
        progress.update(0, rows);
        for (long row = 0; row < rows; row++) {
            checkCancelled(cancelled);
            WrapLayout.Range range = wrap.recordRange(row, row, size);
            int length = Math.toIntExact(range.end() - range.start());
            for (int i = 0; i < length; i++)
                record[i] = source.get(range.start() + i);
            records.write(row + 1, length);
            progress.update(row + 1, rows);
        }
        return records.result();
    }

    /** Keep the grid labels intact. Generated suffixes must not steal a later literal heading. */
    private static void writeHeader(Writer out, List<LayoutField> fields) throws IOException {
        var reserved = new HashSet<String>();
        fields.forEach(field -> reserved.add(field.name()));
        var nextSuffix = new HashMap<String, Integer>();
        LayoutField.EXPORT_HEADERS.forEach(header -> nextSuffix.put(header, 2));
        out.write(String.join("\t", LayoutField.EXPORT_HEADERS));
        for (LayoutField field : fields) {
            String label = field.name();
            Integer suffix = nextSuffix.putIfAbsent(label, 2);
            String heading = label;
            if (suffix != null) {
                do {
                    heading = label + " (" + suffix++ + ")";
                } while (!reserved.add(heading));
                nextSuffix.put(label, suffix);
            }
            out.write('\t');
            writeEscaped(out, heading);
        }
        out.write('\n');
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    private static void writeEscaped(Writer out, String value) throws IOException {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            // Quoted TSV importers would treat a literal opening quote as cell syntax.
            if (i == 0 && c == '"') {
                out.write("\\u0022");
                continue;
            }
            switch (c) {
            case '\\' -> out.write("\\\\");
            case '\t' -> out.write("\\t");
            case '\r' -> out.write("\\r");
            case '\n' -> out.write("\\n");
            default -> writeCharacter(out, c);
            }
        }
    }

    private static void writeCharacter(Writer out, char c) throws IOException {
        if (c == '\0' || (c >= 0x80 && Character.isISOControl(c))) {
            out.write("\\u");
            out.write(HEX.toHexDigits(c));
        } else if (c < 0x20 || c == 0x7F) {
            out.write("\\^");
            out.write(c ^ 0x40);
        } else {
            out.write(c);
        }
    }

    private static final class RecordWriter {
        private final Writer out;
        private final CharsetDecoder decoder;
        private final List<LayoutField> fields;
        private final byte[] record;
        private long invalidText;
        private long invalidPacked;
        private long truncated;

        RecordWriter(Writer out, CharsetDecoder decoder, List<LayoutField> fields, byte[] record) {
            this.out = out;
            this.decoder = decoder;
            this.fields = fields;
            this.record = record;
        }

        void write(long number, int length) throws IOException {
            String row = Long.toString(number);
            out.write(row);
            out.write("\t文字");
            for (LayoutField field : fields) {
                out.write('\t');
                writeValue(field, length);
            }
            out.write('\n');
            out.write(row);
            out.write("\tHEX");
            for (LayoutField field : fields) {
                out.write('\t');
                int end = Math.min(length, field.start() + field.length());
                if (end > field.start()) BYTE_HEX.formatHex(out, record, field.start(), end);
            }
            out.write('\n');
        }

        private void writeValue(LayoutField field, int length) throws IOException {
            if (field.start() + field.length() > length) {
                truncated++;
                out.write("[TRUNCATED]");
                return;
            }
            switch (field.type()) {
            case TEXT -> {
                String text = FieldDecoder.text(decoder, record, field);
                if (text == null) {
                    invalidText++;
                    out.write("[INVALID_TEXT]");
                } else {
                    writeEscaped(out, text);
                }
            }
            case PACKED -> {
                String number = FieldDecoder.packed(record, field);
                if (number == null) {
                    invalidPacked++;
                    out.write("[INVALID_PACKED]");
                } else {
                    out.write(number);
                }
            }
            case HEX -> {
            }
            }
        }

        Result result() {
            return new Result(invalidText, invalidPacked, truncated);
        }
    }
}
