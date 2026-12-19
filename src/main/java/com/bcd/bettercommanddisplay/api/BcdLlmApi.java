package com.bcd.bettercommanddisplay.api;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.client.BcdExecutors;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

public final class BcdLlmApi {
    private BcdLlmApi() {
    }

    private static final long TIMEOUT_MS = 500;

    public static void searchSemanticAsync(String query, int limit, Consumer<List<LexiconEntry>> callback) {
        if (query == null || query.isBlank() || callback == null) {
            if (callback != null) {
                callback.accept(List.of());
            }
            return;
        }
        BcdSemanticProvider provider;
        try {
            provider = BcdApi.semanticProvider();
        } catch (Throwable ignored) {
            callback.accept(List.of());
            return;
        }
        if (provider == null || !provider.available()) {
            callback.accept(List.of());
            return;
        }
        BcdExecutors.runCompute(() -> {
            List<String> keys = null;
            try {
                var future = BcdExecutors.compute().submit(() -> provider.suggest(query, limit));
                keys = future.get(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
            }
            List<LexiconEntry> out = resolveKeys(keys, limit);
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> callback.accept(out));
            } else {
                callback.accept(out);
            }
        });
    }

    private static List<LexiconEntry> resolveKeys(List<String> keys, int limit) {
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<LexiconEntry> out = new ArrayList<>();
        for (String key : keys) {
            if (out.size() >= limit || key == null) {
                continue;
            }
            LexiconEntry e = LexiconManager.lookup(key.toLowerCase(Locale.ROOT));
            if (e != null) {
                out.add(e);
            }
        }
        return out;
    }

    public static String repairNbtSyntax(String brokenNbt) {
        if (brokenNbt == null || brokenNbt.isBlank()) {
            return brokenNbt;
        }
        String s = brokenNbt.trim();
        try {
            s = stripEnclosingBrackets(s);
            s = fixTrailingCommas(s);
            s = balanceBrackets(s);
            s = fixQuotes(s);
            s = fixNamespacedIds(s);
            return s;
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.debug("[BCD] NBT 语法修复失败，返回原文：{}", t.toString());
            return brokenNbt;
        }
    }

    private static String stripEnclosingBrackets(String s) {
        if (s.startsWith("{") && s.endsWith("}")) {
            return s.substring(1, s.length() - 1).trim();
        }
        if (s.startsWith("[") && s.endsWith("]")) {
            return s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static String fixTrailingCommas(String s) {
        StringBuilder sb = new StringBuilder(s);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = sb.length() - 1; i >= 0; i--) {
                char c = sb.charAt(i);
                if (c == ',' ) {
                    int j = i + 1;
                    while (j < sb.length() && Character.isWhitespace(sb.charAt(j))) {
                        j++;
                    }
                    if (j >= sb.length() || sb.charAt(j) == '}' || sb.charAt(j) == ']') {
                        sb.deleteCharAt(i);
                        changed = true;
                        break;
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String balanceBrackets(String s) {
        int curly = 0, square = 0, paren = 0;
        boolean inStr = false;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (c == quote && (i == 0 || s.charAt(i - 1) != '\\')) {
                    inStr = false;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                inStr = true;
                quote = c;
                continue;
            }
            switch (c) {
                case '{' -> curly++;
                case '}' -> curly--;
                case '[' -> square++;
                case ']' -> square--;
                case '(' -> paren++;
                case ')' -> paren--;
                default -> {
                }
            }
        }
        StringBuilder sb = new StringBuilder(s);
        while (paren-- > 0) sb.append(')');
        while (square-- > 0) sb.append(']');
        while (curly-- > 0) sb.append('}');
        return sb.toString();
    }

    private static String fixQuotes(String s) {
        long single = s.chars().filter(c -> c == '\'').count();
        long dbl = s.chars().filter(c -> c == '"').count();
        StringBuilder sb = new StringBuilder(s);
        if (single % 2 != 0) {
            sb.append('\'');
        }
        if (dbl % 2 != 0) {
            sb.append('"');
        }
        return sb.toString();
    }

    private static String fixNamespacedIds(String s) {
        return s.replaceAll("(id:\")([a-z][a-z0-9_./-]*)\"", "$1minecraft:$2\"")
                .replaceAll("(id:)([a-z][a-z0-9_./-]*)([,}\\]])", "$1\"minecraft:$2\"$3");
    }
}
