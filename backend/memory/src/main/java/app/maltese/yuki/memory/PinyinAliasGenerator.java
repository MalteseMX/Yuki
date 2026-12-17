package app.maltese.yuki.memory;

import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType;
import net.sourceforge.pinyin4j.format.exception.BadHanyuPinyinOutputFormatCombination;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Deterministic zero-LLM-cost generator for normalized entity names and tone-free Pinyin
 * search aliases so Chinese entity names (e.g. {@code 上海}, {@code 王明}) match Latin/Pinyin
 * queries and tool outputs ({@code shanghai}, {@code wang ming}, {@code sh}).
 */
public final class PinyinAliasGenerator {

    private static final HanyuPinyinOutputFormat FORMAT = createFormat();

    private PinyinAliasGenerator() {
    }

    private static HanyuPinyinOutputFormat createFormat() {
        HanyuPinyinOutputFormat fmt = new HanyuPinyinOutputFormat();
        fmt.setCaseType(HanyuPinyinCaseType.LOWERCASE);
        fmt.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
        fmt.setVCharType(HanyuPinyinVCharType.WITH_V);
        return fmt;
    }

    public static String normalizeName(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    public static List<String> generateSearchAliases(String primaryName, List<String> explicitAliases) {
        Set<String> out = new LinkedHashSet<>();
        addVariants(out, primaryName);
        if (explicitAliases != null) {
            for (String alias : explicitAliases) {
                addVariants(out, alias);
            }
        }
        return List.copyOf(out);
    }

    private static void addVariants(Set<String> out, String raw) {
        String norm = normalizeName(raw);
        if (norm.isEmpty()) {
            return;
        }
        out.add(norm);
        if (!containsHan(norm)) {
            return;
        }

        StringBuilder compact = new StringBuilder();
        StringBuilder spaced = new StringBuilder();
        StringBuilder initials = new StringBuilder();
        int hanCount = 0;

        for (int i = 0; i < norm.length(); i++) {
            char ch = norm.charAt(i);
            if (isHan(ch)) {
                hanCount++;
                String py = toSinglePinyin(ch);
                if (py != null && !py.isEmpty()) {
                    compact.append(py);
                    if (!spaced.isEmpty() && spaced.charAt(spaced.length() - 1) != ' ') {
                        spaced.append(' ');
                    }
                    spaced.append(py);
                    initials.append(py.charAt(0));
                }
            } else {
                compact.append(ch);
                spaced.append(ch);
            }
        }

        String compactStr = compact.toString().trim().replaceAll("\\s+", "");
        String spacedStr = spaced.toString().trim().replaceAll("\\s+", " ");
        if (!compactStr.isEmpty()) {
            out.add(compactStr);
        }
        if (!spacedStr.isEmpty() && !spacedStr.equals(compactStr)) {
            out.add(spacedStr);
        }
        if (hanCount >= 2 && hanCount <= 8 && initials.length() == hanCount) {
            out.add(initials.toString());
        }
    }

    private static String toSinglePinyin(char ch) {
        try {
            String[] candidates = PinyinHelper.toHanyuPinyinStringArray(ch, FORMAT);
            if (candidates != null && candidates.length > 0 && candidates[0] != null) {
                return candidates[0].trim();
            }
        } catch (BadHanyuPinyinOutputFormatCombination ignored) {
        }
        return null;
    }

    public static boolean containsHan(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (isHan(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHan(char ch) {
        return Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN;
    }

    public static List<String> mergeDistinct(List<String> existing, List<String> incoming) {
        Set<String> merged = new LinkedHashSet<>();
        if (existing != null) {
            for (String s : existing) {
                if (s != null && !s.isBlank()) {
                    merged.add(s.trim());
                }
            }
        }
        if (incoming != null) {
            for (String s : incoming) {
                if (s != null && !s.isBlank()) {
                    merged.add(s.trim());
                }
            }
        }
        return new ArrayList<>(merged);
    }
}
