package app.maltese.yuki.common.crypto;

/**
 * Fast, dependency-free token estimator for context budgeting and TPM pre-reservation.
 *
 * <p>Uses ~1.5 chars per token for CJK ideographs and ~4 chars per token for ASCII/Latin text.
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    public static int estimateText(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjkChars = 0;
        int otherChars = 0;
        for (int i = 0; i < text.length(); i++) {
            int cp = text.codePointAt(i);
            if (Character.isSupplementaryCodePoint(cp)) {
                i++;
            }
            if (isCjk(cp)) {
                cjkChars++;
            } else {
                otherChars++;
            }
        }
        int cjkTokens = (cjkChars * 2 + 2) / 3;
        int otherTokens = (otherChars + 3) / 4;
        return Math.max(1, cjkTokens + otherTokens);
    }

    private static boolean isCjk(int cp) {
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }
}
