package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.Minecraft;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BcdSuggestionGloss {
    private static final int MAX_EXTRA = 150;
    private static final Map<String, String> CACHE = new HashMap<>();
    private static int cacheRev = -1;

    private BcdSuggestionGloss() {
    }

    private static String base(String originalContents) {
        if (originalContents == null || originalContents.isEmpty()) {
            return null;
        }
        boolean command = originalContents.startsWith("/");
        if (!command && !originalContents.startsWith("#")) {
            return null;
        }
        int sp = originalContents.lastIndexOf(' ');
        if (sp < 0) {
            return command ? "/" : "";
        }
        return originalContents.substring(0, sp + 1);
    }

    public static String glossFor(String originalContents, String suggestionText) {
        String base = base(originalContents);
        if (base == null) {
            return null;
        }
        int rev = LexiconManager.version();
        if (rev != cacheRev) {
            CACHE.clear();
            cacheRev = rev;
        }
        String cacheKey = base + '\u0001' + suggestionText;
        String cached = CACHE.get(cacheKey);
        if (cached != null) {
            return cached.isEmpty() ? null : cached;
        }
        String key = (base + suggestionText).toLowerCase(Locale.ROOT);
        LexiconEntry e = LexiconManager.lookup(key);
        if (e == null && key.contains(":")) {
            e = LexiconManager.lookup(base + suggestionText.substring(suggestionText.indexOf(':') + 1)
                    .toLowerCase(Locale.ROOT));
        }
        String gloss = e == null || e.value().isBlank()
                ? null
                : e.value().replace('\r', ' ').replace('\n', ' ').trim();
        if (CACHE.size() > 64) {
            CACHE.clear();
        }
        CACHE.put(cacheKey, gloss == null ? "" : gloss);
        return gloss;
    }

    public static int extraWidth(String originalContents, List<Suggestion> list) {
        int max = 0;
        for (Suggestion s : list) {
            String g = glossFor(originalContents, s.getText());
            if (g != null) {
                max = Math.max(max, BcdFont.get().width(g));
            }
        }
        return max == 0 ? 0 : Math.min(MAX_EXTRA, max + 8);
    }
}
