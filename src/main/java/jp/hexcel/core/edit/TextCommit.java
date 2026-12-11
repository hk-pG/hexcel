package jp.hexcel.core.edit;

/**
 * Outcome of one character overwrite. {@code byteLength} is the encoded size when the text fits,
 * including a commit whose bytes already match. A rejection reports length 0.
 */
public record TextCommit(Status status, int byteLength) {
    public enum Status {
        APPLIED, UNCHANGED, REJECTED
    }

    static TextCommit applied(int byteLength) { return new TextCommit(Status.APPLIED, byteLength); }

    static TextCommit unchanged(int byteLength) { return new TextCommit(Status.UNCHANGED, byteLength); }

    static TextCommit rejected() { return new TextCommit(Status.REJECTED, 0); }

    public TextCommit {
        if (byteLength < 0 || (status == Status.REJECTED && byteLength != 0)) {
            throw new IllegalArgumentException();
        }
    }
}
