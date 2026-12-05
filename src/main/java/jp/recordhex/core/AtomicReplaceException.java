package jp.recordhex.core;

import java.io.IOException;

/**
 * The target could not be replaced as one file-system operation.
 * The previous file, when there was one, is left in place.
 */
public final class AtomicReplaceException extends IOException {
    public AtomicReplaceException(Throwable cause) {
        super("原子的に置き換えられません", cause);
    }
}
