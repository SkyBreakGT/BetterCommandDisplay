package com.bcd.bettercommanddisplay.client;

public final class BcdLangDetect {
    private BcdLangDetect() {
    }

    public static final String AUTO = "auto";
    public static final String OTHER = "other";

    public static String detect(String text) {
        if (text == null || text.isEmpty()) {
            return OTHER;
        }
        int han = 0;
        int kana = 0;
        int hangul = 0;
        int cyrillic = 0;
        int arabic = 0;
        int latin = 0;
        int meaningful = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
            if (block == null) {
                continue;
            }
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                    || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                    || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS) {
                han++;
                meaningful++;
            } else if (block == Character.UnicodeBlock.HIRAGANA || block == Character.UnicodeBlock.KATAKANA) {
                kana++;
                meaningful++;
            } else if (block == Character.UnicodeBlock.HANGUL_SYLLABLES
                    || block == Character.UnicodeBlock.HANGUL_JAMO) {
                hangul++;
                meaningful++;
            } else if (block == Character.UnicodeBlock.CYRILLIC) {
                cyrillic++;
                meaningful++;
            } else if (block == Character.UnicodeBlock.ARABIC) {
                arabic++;
                meaningful++;
            } else if (block == Character.UnicodeBlock.BASIC_LATIN) {
                if (Character.isLetter(c)) {
                    latin++;
                    meaningful++;
                }
            }
        }
        if (meaningful < 2) {
            return OTHER;
        }
        if (kana > 0) {
            return "ja";
        }
        if (hangul > 0) {
            return "ko";
        }
        if (cyrillic > 0) {
            return "ru";
        }
        if (arabic > 0) {
            return "ar";
        }
        if (han > 0) {
            return "zh";
        }
        if (latin > 0) {
            return "en";
        }
        return OTHER;
    }

    public static String normalize(String code) {
        if (code == null) {
            return AUTO;
        }
        String c = code.trim().toLowerCase(java.util.Locale.ROOT).replace('-', '_');
        if (c.isEmpty()) {
            return AUTO;
        }
        if (c.startsWith("auto")) {
            return AUTO;
        }
        if (c.startsWith("zh") || c.equals("chinese") || c.equals("cn")) {
            return "zh";
        }
        if (c.startsWith("ja") || c.equals("japanese") || c.equals("jp")) {
            return "ja";
        }
        if (c.startsWith("ko") || c.equals("korean") || c.equals("kr")) {
            return "ko";
        }
        if (c.startsWith("en")) {
            return "en";
        }
        if (c.startsWith("ru")) {
            return "ru";
        }
        if (c.startsWith("ar")) {
            return "ar";
        }
        return c;
    }
}
