package com.bcd.llmaddon;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class BertTokenizer {
    public static final String CLS = "[CLS]";
    public static final String SEP = "[SEP]";
    public static final String PAD = "[PAD]";
    public static final String UNK = "[UNK]";

    private final Map<String, Integer> vocab = new HashMap<>();
    private final int maxLen;

    public BertTokenizer(Path vocabFile, int maxLen) throws IOException {
        this.maxLen = maxLen;
        try (BufferedReader r = Files.newBufferedReader(vocabFile, java.nio.charset.StandardCharsets.UTF_8)) {
            String line;
            int id = 0;
            while ((line = r.readLine()) != null) {
                vocab.put(line.trim(), id++);
            }
        }
    }

    public int vocabSize() {
        return vocab.size();
    }

    public int[] encode(String text) {
        List<String> tokens = new ArrayList<>();
        tokens.add(CLS);
        for (String token : basicTokenize(text)) {
            for (String sub : wordpiece(token)) {
                tokens.add(sub);
                if (tokens.size() >= maxLen - 1) {
                    break;
                }
            }
            if (tokens.size() >= maxLen - 1) {
                break;
            }
        }
        tokens.add(SEP);
        int[] ids = new int[tokens.size()];
        for (int i = 0; i < tokens.size(); i++) {
            ids[i] = vocab.getOrDefault(tokens.get(i), vocab.getOrDefault(UNK, 100));
        }
        return ids;
    }

    private List<String> basicTokenize(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isChinese(c)) {
                flush(cur, out);
                out.add(String.valueOf(c));
            } else if (isWhitespace(c) || isPunctuation(c)) {
                flush(cur, out);
                if (isPunctuation(c)) {
                    out.add(String.valueOf(c));
                }
            } else {
                cur.append(Character.toLowerCase(c));
            }
        }
        flush(cur, out);
        return out;
    }

    private void flush(StringBuilder sb, List<String> out) {
        if (sb.length() > 0) {
            out.add(sb.toString());
            sb.setLength(0);
        }
    }

    private List<String> wordpiece(String token) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < token.length()) {
            int end = token.length();
            String sub = null;
            while (start < end) {
                String piece = token.substring(start, end);
                if (start > 0) {
                    piece = "##" + piece;
                }
                if (vocab.containsKey(piece)) {
                    sub = piece;
                    break;
                }
                end--;
            }
            if (sub == null) {
                out.add(UNK);
                break;
            }
            out.add(sub);
            start = end;
        }
        return out;
    }

    private static boolean isChinese(char c) {
        Character.UnicodeBlock ub = Character.UnicodeBlock.of(c);
        return ub == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || ub == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || ub == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
                || ub == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || ub == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || ub == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
                || ub == Character.UnicodeBlock.GENERAL_PUNCTUATION;
    }

    private static boolean isWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || Character.isWhitespace(c);
    }

    private static boolean isPunctuation(char c) {
        int cp = c;
        if ((cp >= 33 && cp <= 47) || (cp >= 58 && cp <= 64)
                || (cp >= 91 && cp <= 96) || (cp >= 123 && cp <= 126)) {
            return true;
        }
        return Character.getType(c) == Character.CONNECTOR_PUNCTUATION
                || Character.getType(c) == Character.DASH_PUNCTUATION
                || Character.getType(c) == Character.END_PUNCTUATION
                || Character.getType(c) == Character.FINAL_QUOTE_PUNCTUATION
                || Character.getType(c) == Character.INITIAL_QUOTE_PUNCTUATION
                || Character.getType(c) == Character.OTHER_PUNCTUATION
                || Character.getType(c) == Character.START_PUNCTUATION;
    }
}
