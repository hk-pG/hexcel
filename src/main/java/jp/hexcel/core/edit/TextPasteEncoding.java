package jp.hexcel.core.edit;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.Arrays;
import jp.hexcel.core.RecordText;

/** Applies the same charset to input, overwrite boundaries and the confirmation preview. */
final class TextPasteEncoding {
    private final Charset charset;

    TextPasteEncoding(Charset charset) { this.charset = charset; }

    static String label(Charset charset) {
        return "windows-31j".equalsIgnoreCase(charset.name()) ? "MS932" : charset.name();
    }

    byte[] encode(String value, int row, int column) throws TextPasteException {
        byte[] encoded = RecordText.encode(value, charset);
        if (encoded == null)
            throw TextPasteException.at(row, column, "文字コード " + label(charset) + " では表せない文字があります。");
        try {
            if (decode(encoded).equals(value)) return encoded;
        } catch (CharacterCodingException ex) {
            // An encoded value that cannot be decoded has the same meaning as a lossy round trip.
        }
        throw TextPasteException.at(row, column, "この文字コードでは元の文字と同じ表示になりません。");
    }

    String renderSample(byte[] bytes) {
        try {
            String decoded = decode(bytes);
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

    void checkBoundaries(byte[] prior, byte[] after, int start, int end, int row, int column, boolean mapped)
            throws TextPasteException {
        if (Arrays.equals(prior, after)) return;
        if (!cutsCharacter(prior, start, end) && !cutsCharacter(after, start, end)) return;
        String alternative = mapped
                ? "項目の残りを空白で埋める設定か、HEX を使ってください。"
                : "文字の境界を選ぶか、文字貼り付けの項目指定または HEX を使ってください。";
        throw TextPasteException.at(row, column, "既存または貼り付け後の文字の途中で区切れます。" + alternative);
    }

    private boolean cutsCharacter(byte[] bytes, int start, int end) {
        boolean[] continuation = RecordText.continuationBytes(bytes, charset);
        return continuation[start] || end < continuation.length && continuation[end];
    }

    private String decode(byte[] bytes) throws CharacterCodingException {
        return charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }
}
