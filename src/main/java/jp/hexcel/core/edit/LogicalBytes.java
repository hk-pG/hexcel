package jp.hexcel.core.edit;

/**
 * The bytes the user currently sees.
 * <p>
 * A row insert is a splice, not a rewrite of the tail. Source spans keep the file offset of each
 * existing byte, so a later insert can move that byte without putting it in {@link #overrides}.
 * {@code changed} is therefore false for a byte that only moved. Inserted spans are 0x20 and are
 * new content: they stay changed until the insert is undone, even while the value remains 0x20.
 * A value edit is an override at a logical index and is dropped when the value returns to that
 * byte's own baseline (the source byte, or 0x20 for an inserted byte).
 * <p>
 * After a successful save the source is the saved file and every span covers it. Undoing a saved
 * insert removes that source range, so the tail keeps its source offsets and is not an override.
 * The document is dirty while any source byte is uncovered, even if no displayed byte is an override.
 */
final class LogicalBytes {
    static final byte INSERTED = 0x20;

    private ByteSource source;
    private final ByteSpans spans;
    private final ByteOverrides overrides = new ByteOverrides();

    private final ByteSplices splices;

    LogicalBytes(ByteSource source) {
        this.source = source;
        spans = new ByteSpans(source.size());
        splices = new ByteSplices(spans, overrides);
    }

    ByteSplices splices() { return splices; }

    long size() { return spans.getSize(); }

    boolean dirty() {
        return !overrides.isEmpty() || !spans.coversSource(source.size());
    }

    /** Swaps the channel after a failed replace. The bytes on disk are still this baseline. */
    void rebind(ByteSource source) {
        if (source.size() != this.source.size()) throw new IllegalStateException("読み直したファイル長が一致しません");
        this.source = source;
    }

    boolean changed(long index) {
        if (index < 0 || index >= size()) return false;
        return spans.getSourceOffset(index) < 0 || overrides.contains(index);
    }

    byte get(long index) {
        Byte override = overrides.get(index);
        return override != null ? override : baseline(index);
    }

    /** The read source; identity distinguishes pre-save from post-save restoration. */
    ByteSource source() {
        return source;
    }

    /** The value this logical byte has when it is not an override. */
    byte baseline(long index) {
        long offset = spans.getSourceOffset(index);
        return offset < 0 ? INSERTED : source.get(offset);
    }

    /**
     * Stores {@code value} unless it already equals this byte's live baseline.
     * The baseline is read now, not the one captured when the command was created, so a save can
     * retarget the source and the same command still clears the override when the saved byte returns.
     */
    void setValue(long index, byte value) {
        if (value == baseline(index))
            overrides.remove(index);
        else
            overrides.put(index, value);
    }
}
