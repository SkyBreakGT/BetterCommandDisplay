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

    // 选择器里的 type= 片段：只替换 ID 部分，保留 @e[... 前缀与后面的其它参数
    private static final Pattern SELECTOR_APPLY = Pattern.compile("^(.*\\btype=)([^,\\]]*)(.*)$");
    private static final Pattern SELECTOR_PARTIAL = Pattern.compile("^(.*\\btype=)([a-z0-9_.\\-/:]*)$");

    private BcdSuggestionEngine() {
    }

    public static String currentToken(String input) {
        // 尾空格表示开始输入新参数，返回空 token
        if (input.endsWith(" ")) {
            return "";
        }
        String s = input.trim();
        int sp = s.lastIndexOf(' ');
        return sp >= 0 ? s.substring(sp + 1) : s;
    }

    // 把候选 key 填到当前 token 位：key 与已输入根前缀重合时整体替换（避免 /adv rel 拼成 /adv /adv reload），
    // 子位置下 "/" 开头的片段剥离根斜杠（避免 /advancement 拼成 /advancement /grant）
    public static String applyToken(String value, String key) {
        String token = currentToken(value);
        String base = value.substring(0, value.length() - token.length());
        // 选择器里的 type=：只把 ID 片段换掉，@e[type= 前缀与后续参数原样保留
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
        // / 与 * 都走指令树（* 是"不作为指令执行"的转义前缀，但补全与 / 一致）
        boolean commandRoot = trimmed.startsWith("/") || trimmed.startsWith("*");
        // # 与 // 都是未注册指令（Baritone / WorldEdit），走词库匹配不查指令树
        boolean hashRoot = trimmed.startsWith("#");
        boolean doubleSlashRoot = trimmed.startsWith("//");
        boolean anyRoot = commandRoot || hashRoot || doubleSlashRoot;
        // / 后有子路径时优先走指令树（含尾空格的参数位）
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
            // 树有候选时直接用；无候选且正在输入内容时继续走词库匹配（如 /give @s dia → minecraft:diamond）
            if (!out.isEmpty()) {
                return out;
            }
            if (token.isBlank()) {
                // 纯客户端兜底：服务器树没有该指令（原版服上的模组指令）时，用词库条目顶上
                if (BcdConfig.CLIENT_FALLBACK.get()) {
                    return clientFallback(trimmed, max);
                }
                return out;
            }
            // 部分输入在树中无匹配：先按完整路径前缀查词库（如 /mine d → /mine deep，模组指令场景）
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
            // 词库也没有：回退上一级树节点列出子指令（如 /advancement a → grant/revoke），
            // 不再落到全词库模糊匹配刷屏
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
            // 树与词库全无命中（参数位如 /tp @s x）：继续走后面的全局词库匹配
        } else if (token.isBlank()) {
            return List.of();
        }

        // / 与 * 指令的词库 key 不带斜杠/星号，剥离后匹配；# 与 // 指令的 key 自带前缀，保留
        if (bare.startsWith("/") || bare.startsWith("*")) {
            bare = bare.substring(1);
        }
        List<LexiconEntry> snap = LexiconManager.snapshot();

        // ID 分段补全：物品/方块/ID 参数位，或已输入 namespace: 时，按命名空间与 path 段逐段匹配。
        // 声明了 id_segments 的词条是明确的结构化 ID，同前缀下排序靠前。
        // # 指令不走 ID 补全（Baritone 的参数不是原版 registry ID）
        if (commandRoot) {
            List<Match> selector = selectorCandidates(bare, max);
            if (!selector.isEmpty()) {
                return selector;
            }
            String argType = treePath ? CommandTreeHelper.currentArgumentType(trimmed) : "";
            List<Match> ids = idSuggest(bare, max, isIdType(argType) || bare.contains(":"));
            // 强制显示隐藏实体：实体参数位把词库未收录、但注册表里存在的实体 ID（player/marker 等）并入候选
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
            // 已经输入冒号却没有命中时不再退到模糊匹配，避免列出满屏无关 ID
            if (bare.contains(":")) {
                return out;
            }
        }

        // 前缀匹配：# 指令保留 # 前缀，/ 指令已剥离 /。
        // 收藏项置顶：先收集命中的收藏，再收集非收藏，保证常用指令排在最前。
        // 收藏集合一次性取快照，避免逐词条加锁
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
        // 第三方模组参数提供者：仅在参数位（指令后有空格）调用，补充动态候选（如在线玩家）。
        // commandPath 是去掉首 / 后、当前参数之前的部分，例如 /give @s dia → "give @s"。
        // 注意必须用 stripLeading（保留尾空格），否则 /give @s <尾空格> 的 commandPath 会被错算成 "give"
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
        // 词库未覆盖时回退服务器指令树（仅根指令位，参数位不回退避免误导）。
        // # 指令不回退指令树（Baritone 等未注册指令不在原版树里）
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
        // 模糊兜底：# 指令也允许包含匹配（输入 #sel 能搜到 #select 等）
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

    // 参数类型是否属于 ID 一类：坐标、判定、范围等虽然文案相近但不做 ID 补全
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

    // 选择器里的 type= 补全：只认尚未闭合的 @e[... ，补全时由 applyToken 只替换 ID 片段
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
        // 反向选择器（type=!xxx）不补全，避免补出来反而破坏语法
        if (partial.startsWith("!")) {
            return List.of();
        }
        return idSuggest(partial, max, true);
    }

    // 按 namespace/path 分段匹配 ID 词条：支持只输入 path 片段（dia → minecraft:diamond），
    // 也支持 namespace:path 逐段输入；path 内的层级分隔符（/）按普通前缀处理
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
                // 只输入 path 片段时按前缀匹配，避免一个字母列出满屏无关 ID
                score = 50;
            } else {
                continue;
            }
            if (!ns.isEmpty() && kns.equals(ns)) {
                score += 20;
            }
            // 声明了 id_segments 的词条是明确的结构化 ID，同前缀下排在前面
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

    // 服务器树无候选且 token 空白时的词库兜底：根指令条目排最前（value 空也输出），其余同前缀子条目跟随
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

    // 取输入的首个 token 剥 / 并小写（仅指令输入下调用）
    public static String rootOf(String trimmed) {
        String s = trimmed.substring(1).split(" ", 2)[0];
        return lower(s);
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
