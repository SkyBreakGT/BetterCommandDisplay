package com.bcd.bettercommanddisplay.suggest;

import com.bcd.bettercommanddisplay.client.BcdMetrics;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BcdSuggestionEngine {
    public record Match(String key, String value) {
    }

    private static final Pattern SELECTOR_APPLY = Pattern.compile("^(.*\\btype=)([^,\\]]*)(.*)$");
    private static final Pattern SELECTOR_PARTIAL = Pattern.compile("^(.*\\btype=)([a-z0-9_.\\-/:]*)$");

    private BcdSuggestionEngine() {
    }

    public static String currentToken(String input) {
        if (input.endsWith(" ")) {
            return "";
        }
        String s = input.trim();
        int sp = s.lastIndexOf(' ');
        return sp >= 0 ? s.substring(sp + 1) : s;
    }

    public static String applyToken(String value, String key) {
        String token = currentToken(value);
        String base = value.substring(0, value.length() - token.length());
        if (token.startsWith("@") && !key.startsWith("@")) {
            Matcher sel = SELECTOR_APPLY.matcher(token);
            if (sel.matches()) {
                return base + sel.group(1) + key + sel.group(3);
            }
        }
        String bl = base.trim().toLowerCase(Locale.ROOT);
        String kl = key.toLowerCase(Locale.ROOT);
        if (bl.startsWith("/") && kl.startsWith(bl)) {
            return key;
        }
        String k = key;
        if (k.startsWith("/") && bl.startsWith("/") && !kl.startsWith(bl)) {
            k = k.substring(1);
        }
        return base + k;
    }

    public static List<Match> suggest(String input) {
        long t0 = System.nanoTime();
        try {
            return suggestInternal(input);
        } finally {
            BcdMetrics.recordSearch(System.nanoTime() - t0);
        }
    }

    private static List<Match> suggestInternal(String input) {
        String trimmed = input.trim();
        String token = currentToken(input);
        List<Match> out = new ArrayList<>();
        int max = BcdConfig.MAX_SUGGESTIONS.get();
        String bare = lower(token);
        boolean commandRoot = trimmed.startsWith("/") || trimmed.startsWith("*");
        boolean hashRoot = trimmed.startsWith("#");
        boolean doubleSlashRoot = trimmed.startsWith("//");
        boolean anyRoot = commandRoot || hashRoot || doubleSlashRoot;
        boolean treePath = commandRoot && trimmed.contains(" ");
        if (treePath) {
            for (CommandTreeHelper.Cand c : CommandTreeHelper.nextCandidates(trimmed)) {
                if (!c.isArgument()) {
                    out.add(new Match(c.fill(), c.typeName()));
                    if (out.size() >= max) {
                        return out;
                    }
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
            if (token.isBlank()) {
                if (BcdConfig.CLIENT_FALLBACK.get()) {
                    return clientFallback(trimmed, max);
                }
                return out;
            }
            List<Match> pathHits = new ArrayList<>();
            String fullPrefix = lower(trimmed.substring(1));
            for (LexiconEntry e : LexiconManager.snapshot()) {
                String k = LexiconManager.bareKey(e);
                if (k.startsWith(fullPrefix) && !k.equals(fullPrefix)) {
                    pathHits.add(new Match(e.key(), e.value()));
                    if (pathHits.size() >= max) {
                        return pathHits;
                    }
                }
            }
            if (!pathHits.isEmpty()) {
                return pathHits;
            }
            for (CommandTreeHelper.Cand c : CommandTreeHelper.parentCandidates(trimmed)) {
                if (!c.isArgument()) {
                    out.add(new Match(c.fill(), c.typeName()));
                    if (out.size() >= max) {
                        return out;
                    }
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        } else if (token.isBlank()) {
            return List.of();
        }

        if (bare.startsWith("/") || bare.startsWith("*")) {
            bare = bare.substring(1);
        }
        List<LexiconEntry> snap = LexiconManager.snapshot();

        if (commandRoot) {
            List<Match> selector = selectorCandidates(bare, max);
            if (!selector.isEmpty()) {
                return selector;
            }
            String argType = treePath ? CommandTreeHelper.currentArgumentType(trimmed) : "";
            List<Match> ids = idSuggest(bare, max, isIdType(argType) || bare.contains(":"));
            if (argType.contains("实体ID") && BcdConfig.SHOW_HIDDEN_ENTITIES.get()) {
                java.util.Set<String> seen = new java.util.HashSet<>();
                List<Match> merged = new ArrayList<>(ids);
                for (Match m : ids) {
                    seen.add(m.key().toLowerCase(Locale.ROOT));
                }
                for (String e : com.bcd.bettercommanddisplay.client.BcdHiddenEntities.matchingEntities(bare)) {
                    if (seen.add(e.toLowerCase(Locale.ROOT))) {
                        merged.add(new Match(e, "隐藏实体"));
                        if (merged.size() >= max) {
                            break;
                        }
                    }
                }
                if (!merged.isEmpty()) {
                    return merged;
                }
            }
            if (!ids.isEmpty()) {
                return ids;
            }
            if (bare.contains(":")) {
                return out;
            }
        }

        java.util.Set<String> favSet = com.bcd.bettercommanddisplay.client.BcdFavorites.snapshot();
        List<Match> favMatches = new ArrayList<>();
        List<Match> normalMatches = new ArrayList<>();
        for (LexiconEntry e : snap) {
            String k = LexiconManager.bareKey(e);
            if (!k.isEmpty() && k.startsWith(bare) && !k.equals(bare)) {
                Match m = new Match(e.key(), e.value());
                if (favSet.contains(LexiconManager.keyLower(e))) {
                    favMatches.add(m);
                } else {
                    normalMatches.add(m);
                }
            }
        }
        for (Match m : favMatches) {
            out.add(m);
            if (out.size() >= max) {
                return out;
            }
        }
        for (Match m : normalMatches) {
            out.add(m);
            if (out.size() >= max) {
                return out;
            }
        }
        if (treePath && out.size() < max) {
            String raw = input.stripLeading();
            String full = raw.startsWith("/") ? raw.substring(1) : raw;
            int lastSpace = full.lastIndexOf(' ');
            String commandPath = lastSpace >= 0 ? full.substring(0, lastSpace).trim() : "";
            for (String v : com.bcd.bettercommanddisplay.api.BcdApi.queryParameterProviders(commandPath, token)) {
                if (v != null && !v.isEmpty()) {
                    out.add(new Match(v, ""));
                    if (out.size() >= max) {
                        break;
                    }
                }
            }
        }
        if (commandRoot && !treePath && out.size() < max) {
            for (CommandTreeHelper.Cand c : CommandTreeHelper.nextCandidates("/" + token)) {
                if (!c.isArgument() && out.stream().noneMatch(m -> m.key().equalsIgnoreCase("/" + c.fill()))) {
                    out.add(new Match("/" + c.fill(), c.typeName()));
                    if (out.size() >= max) {
                        return out;
                    }
                }
            }
        }
        for (LexiconEntry e : snap) {
            String k = LexiconManager.bareKey(e);
            if (!k.startsWith(bare) && (k.contains(bare) || e.value().contains(token))) {
                out.add(new Match(e.key(), e.value()));
                if (out.size() >= max) {
                    return out;
                }
            }
        }
        return out;
    }

    private static boolean isIdType(String type) {
        if (type == null || type.isEmpty()) {
            return false;
        }
        if (type.contains("坐标") || type.contains("判定") || type.contains("范围")) {
            return false;
        }
        return type.contains("ID") || type.contains("物品") || type.contains("方块")
                || type.contains("附魔") || type.contains("状态效果") || type.contains("粒子")
                || type.contains("音效") || type.contains("维度") || type.contains("配方")
                || type.contains("药水");
    }

    private record Scored(LexiconEntry entry, int score) {
    }

    private static List<Match> selectorCandidates(String bare, int max) {
        if (bare.length() < 2 || bare.charAt(0) != '@' || "aeprs".indexOf(bare.charAt(1)) < 0) {
            return List.of();
        }
        if (bare.indexOf('[') < 0 || bare.indexOf(']') >= 0) {
            return List.of();
        }
        Matcher m = SELECTOR_PARTIAL.matcher(bare);
        if (!m.matches()) {
            return List.of();
        }
        String partial = m.group(2);
        if (partial.startsWith("!")) {
            return List.of();
        }
        return idSuggest(partial, max, true);
    }

    private static List<Match> idSuggest(String bare, int max, boolean idContext) {
        if (!idContext) {
            return List.of();
        }
        String ns = "";
        String path = bare;
        int colon = bare.indexOf(':');
        if (colon >= 0) {
            ns = bare.substring(0, colon);
            path = bare.substring(colon + 1);
        }
        List<Scored> scored = new ArrayList<>();
        for (LexiconEntry e : LexiconManager.snapshot()) {
            String k = LexiconManager.bareKey(e);
            int c = k.indexOf(':');
            if (c <= 0) {
                continue;
            }
            String kns = k.substring(0, c);
            String kpath = k.substring(c + 1);
            if (!ns.isEmpty() && !kns.startsWith(ns)) {
                continue;
            }
            if (k.equals(bare)) {
                continue;
            }
            int score;
            if (path.isEmpty()) {
                score = 40;
            } else if (kpath.equals(path)) {
                score = 130;
            } else if (kpath.startsWith(path)) {
                score = 90;
            } else if (colon >= 0 && kpath.contains(path)) {
                score = 50;
            } else {
                continue;
            }
            if (!ns.isEmpty() && kns.equals(ns)) {
                score += 20;
            }
            if (!e.idSegments().isEmpty()) {
                score += 15;
            }
            scored.add(new Scored(e, score));
        }
        scored.sort((a, b) -> {
            int byScore = Integer.compare(b.score, a.score);
            if (byScore != 0) {
                return byScore;
            }
            int byLen = Integer.compare(a.entry.key().length(), b.entry.key().length());
            return byLen != 0 ? byLen : a.entry.key().compareToIgnoreCase(b.entry.key());
        });
        List<Match> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Scored s : scored) {
            if (!seen.add(LexiconManager.keyLower(s.entry))) {
                continue;
            }
            out.add(new Match(s.entry.key(), s.entry.value()));
            if (out.size() >= max) {
                break;
            }
        }
        return out;
    }

    public static List<Match> clientFallback(String trimmed, int max) {
        String root = rootOf(trimmed);
        if (root.isEmpty()) {
            return List.of();
        }
        List<Match> out = new ArrayList<>();
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (LexiconManager.bareKey(e).equals(root)) {
                out.add(new Match(e.key(), e.value()));
                break;
            }
        }
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (out.size() >= max) {
                break;
            }
            String k = LexiconManager.bareKey(e);
            if (k.startsWith(root) && !k.equals(root)) {
                out.add(new Match(e.key(), e.value()));
            }
        }
        return out;
    }

    public static String rootOf(String trimmed) {
        String s = trimmed.substring(1).split(" ", 2)[0];
        return lower(s);
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
