package com.bcd.bettercommanddisplay.suggest;

import com.bcd.bettercommanddisplay.lexicon.BcdCommandGraph;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 本地语义搜索：把检索词按同义词组（中文 ↔ 指令词）展开，再做精确/前缀/包含/跳字/编辑距离打分，
// 叠加用户点击权重排序。全部在本地完成，不联网、不需要任何密钥，服务器与反作弊无法感知
public final class BcdSmartSearch {
    // 一组内的词互相等价：输入"传送"能搜到 /tp，输入 /tp 也能被"传送"这个释义命中
    private static final String[][] GROUPS = {
            {"传送", "tp", "teleport", "tp到", "传到"},
            {"给予", "给", "give", "grant", "发放"},
            {"游戏模式", "gamemode", "mode", "创造", "生存", "冒险", "旁观"},
            {"天气", "weather", "rain", "sun", "thunder", "晴", "雨", "雷"},
            {"时间", "time", "day", "night", "白天", "夜晚", "正午", "午夜"},
            {"杀死", "kill", "杀掉", "消灭"},
            {"清除", "clear", "清空"},
            {"效果", "effect", "buff", "状态效果"},
            {"附魔", "enchant", "enchantment", "enchanting"},
            {"物品", "item", "items", "物品栏"},
            {"实体", "entity", "entities"},
            {"召唤", "summon", "spawn", "生成"},
            {"生成", "setblock", "place", "fill", "summon"},
            {"区块", "chunk", "chunks"},
            {"计分板", "scoreboard", "分数", "计分"},
            {"队伍", "team", "teams"},
            {"标签", "tag", "tags"},
            {"执行", "execute", "exec"},
            {"难度", "difficulty"},
            {"经验", "xp", "experience", "exp"},
            {"消息", "msg", "tell", "whisper", "say", "私聊"},
            {"广播", "say", "broadcast", "公告"},
            {"飞行", "fly", "flying"},
            {"坐标", "position", "pos", "coords", "位置"},
            {"半径", "radius", "r"},
            {"玩家", "player", "players"},
            {"世界", "world", "dimension", "维度"},
            {"声音", "sound", "playsound", "音效"},
            {"粒子", "particle", "particles"},
            {"配方", "recipe", "recipes"},
            {"进度", "advancement", "advancements", "成就"},
            {"死亡", "death", "die"},
            {"重生", "respawn", "spawnpoint"},
            {"传送点", "spawnpoint", "setworldspawn"},
            {"备份", "save", "save-all", "保存"},
            {"删除", "remove", "delete", "del", "移除"},
            {"添加", "add", "append", "增加"},
            {"设置", "set", "设定"},
            {"查询", "get", "lookup", "查看", "获取"},
            {"显示", "show", "display", "展示"},
            {"列表", "list", "lists"},
            {"状态", "status", "state"},
            {"调试", "debug", "dev"},
            {"配置", "config", "configuration", "settings"},
            {"版本", "version"},
            {"权限", "permission", "perm"},
            {"隐藏", "hide"},
            {"停止", "stop", "pause", "暂停"},
            {"开始", "start", "启动", "开启"},
            {"生命", "health", "血量"},
            {"饥饿", "hunger", "food", "饱食度"},
    };

    private static final Map<String, List<String>> ALIASES = new HashMap<>();
    // 拼音首字母快捷检索：输入 cs 就能搜到"传送"，省掉切输入法这一步
    private static final Map<String, String> PINYIN = Map.ofEntries(
            Map.entry("cs", "传送"),
            Map.entry("gy", "给予"),
            Map.entry("ss", "杀死"),
            Map.entry("qc", "清除"),
            Map.entry("zh", "召唤"),
            Map.entry("sj", "时间"),
            Map.entry("tq", "天气"),
            Map.entry("yxms", "游戏模式"),
            Map.entry("xg", "效果"),
            Map.entry("fm", "附魔"),
            Map.entry("wj", "玩家"),
            Map.entry("zb", "坐标"),
            Map.entry("bj", "半径"),
            Map.entry("sy", "声音"),
            Map.entry("lz", "粒子"),
            Map.entry("jd", "进度"),
            Map.entry("wp", "物品"),
            Map.entry("st", "实体"),
            Map.entry("dt", "难度"),
            Map.entry("jy", "经验"));

    static {
        for (String[] group : GROUPS) {
            for (String word : group) {
                List<String> list = ALIASES.computeIfAbsent(word.toLowerCase(Locale.ROOT), k -> new ArrayList<>());
                for (String other : group) {
                    String o = other.toLowerCase(Locale.ROOT);
                    if (!list.contains(o)) {
                        list.add(o);
                    }
                }
            }
        }
    }

    private BcdSmartSearch() {
    }

    // 按相关度排序：分数高者在前，同分时短 key 优先，再按字典序保证顺序稳定不跳动
    public static List<LexiconEntry> rank(List<LexiconEntry> pool, String query, int limit) {
        String q = normalize(query);
        if (q.isEmpty()) {
            int n = Math.min(limit, pool.size());
            return new ArrayList<>(pool.subList(0, n));
        }
        if (limit <= 0) {
            return new ArrayList<>();
        }
        // 索引就绪时走 Trie + 倒排索引取候选，只对这一小撮词条打分；
        // 首次搜索时索引还在后台构建，退回全表打分，玩家无感
        try {
            List<LexiconEntry> fast = BcdSearchIndex.rank(pool, q, limit);
            if (fast != null) {
                // 本地完全没命中时，才询问可选的语义扩展包（没装扩展则原样返回）；
                // 结果仍不足 limit 时再用指令图谱补关联项，帮助玩家找到前置指令
                return BcdCommandGraph.expand(
                        BcdSemanticBridge.augment(pool, q, fast, limit), pool, limit);
            }
        } catch (Throwable ignored) {
            // 索引异常不能让搜索整体失效
        }
        return BcdCommandGraph.expand(
                BcdSemanticBridge.augment(pool, q, rankScan(pool, q, limit), limit), pool, limit);
    }

    // 全表打分兜底：索引未就绪 / 构建失败时使用，行为与重构前完全一致
    private static List<LexiconEntry> rankScan(List<LexiconEntry> pool, String q, int limit) {
        List<Scored> hits = new ArrayList<>();
        for (int i = 0; i < pool.size(); i++) {
            LexiconEntry e = pool.get(i);
            int s = score(e, q);
            if (s > 0) {
                hits.add(new Scored(e, s, i));
            }
        }
        return pick(hits, limit);
    }

    // 统一排序：分数降序 → key 短的优先 → 字典序 → 原顺序，保证同分结果稳定不跳动
    static List<LexiconEntry> pick(List<Scored> hits, int limit) {
        hits.sort(Comparator.comparingInt(Scored::score).reversed()
                .thenComparingInt(s -> s.entry().key().length())
                .thenComparing(s -> com.bcd.bettercommanddisplay.lexicon.LexiconManager.keyLower(s.entry()))
                .thenComparingInt(Scored::order));
        List<LexiconEntry> out = new ArrayList<>();
        for (Scored s : hits) {
            out.add(s.entry());
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    record Scored(LexiconEntry entry, int score, int order) {
    }

    // 打分：整串精确 120 / 前缀 70 / 包含 45；释义整串命中 60；
    // 逐词同义词命中原 key 34、命中原释义 26；中文长串拆二字片段 22；
    // 词段近似（编辑距离 ≤2）14；跳字 10；多词查询全部命中额外 25
    public static int score(LexiconEntry e, String normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            return 0;
        }
        // 复用 LexiconManager 的小写缓存，避免全表扫描时每个词条都做 toLowerCase
        String key = stripSlash(com.bcd.bettercommanddisplay.lexicon.LexiconManager.keyLower(e));
        String value = com.bcd.bettercommanddisplay.lexicon.LexiconManager.valueLower(e);
        return scoreFor(key, value, e.key(), normalizedQuery);
    }

    // 索引里 key/value 的小写形式已经预计算好，这里直接复用，省掉逐候选的 toLowerCase
    static int scoreFor(LexiconEntry e, String q) {
        return score(e, q);
    }

    static int scoreFor(String key, String value, String originalKey, String q) {
        int score = 0;
        if (key.equals(q)) {
            score += 120;
        } else if (key.startsWith(q)) {
            score += 70;
        } else if (key.contains(q)) {
            score += 45;
        }
        if (!value.isEmpty() && value.contains(q)) {
            score += 60;
        }
        // 词元：空白分词 + 中文长串的相邻二字片段（联想式检索）。
        // 每个词元只取最高档命中，避免同一条词条被同一段文字反复加分
        List<String> tokens = queryTokens(q);
        int hits = 0;
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            int best = 0;
            for (String alias : aliases(token)) {
                if (key.contains(alias)) {
                    best = Math.max(best, 34);
                }
                if (!value.isEmpty() && value.contains(alias)) {
                    best = Math.max(best, 26);
                }
            }
            // 中文没有空格，"给我钻石"这种长串整句对不上时，按相邻二字片段再找一次
            if (best == 0 && hasCjk(token) && token.length() > 2) {
                for (int i = 0; i + 2 <= token.length(); i++) {
                    String bi = token.substring(i, i + 2);
                    if (key.contains(bi) || (!value.isEmpty() && value.contains(bi))) {
                        best = 22;
                        break;
                    }
                }
            }
            // 词段近似：key 按空格/下划线/斜杠切段逐段比较，拼错一两个字母也能搜到。
            // 原来拿整个 key 和检索词比编辑距离，长 key 几乎永远 >2，这段近似实际从未生效
            if (best == 0 && token.length() > 2 && nearestSegmentDistance(token, key) <= 2) {
                best = 14;
            }
            // 跳字（/gv → give）：至少 3 个字符，否则单字母会把半张词库都带出来
            if (best == 0 && token.length() >= 3 && subsequenceFits(token, key)) {
                best = 10;
            }
            if (best > 0) {
                hits++;
                score += best;
            }
        }
        // 多个词元命中说明整体更贴近意图；按命中数递增，最多加 25
        if (hits >= 2) {
            score += Math.min(25, hits * 6);
        }
        // 权重模式：0=匹配度 1=使用频率 2=混合。
        // 频率来自搜索栏点击与实际发送的指令，统一记在 search_weights.json
        if (score > 0 && BcdSearchWeights.enabled()) {
            int freq = Math.min(20, BcdSearchWeights.count(originalKey));
            int mode = BcdSearchWeights.mode();
            if (mode == 1) {
                // 频率主导：常用指令排在前面，匹配度只作为同频细分
                return freq * 100 + Math.min(99, score);
            }
            if (mode == 2) {
                score += freq * 4;
            }
        }
        return score;
    }

    // 查询词元：空白/标点分词；中文长词再展开相邻二字片段，最多 16 个词元
    static List<String> queryTokens(String q) {
        List<String> out = new ArrayList<>();
        for (String t : q.split("[\\s,;/]+")) {
            if (!t.isEmpty() && !out.contains(t)) {
                out.add(t);
            }
        }
        int base = out.size();
        for (int i = 0; i < base && out.size() < 16; i++) {
            String t = out.get(i);
            if (hasCjk(t) && t.length() > 2) {
                for (int j = 0; j + 2 <= t.length() && out.size() < 16; j++) {
                    String bi = t.substring(j, j + 2);
                    if (!out.contains(bi)) {
                        out.add(bi);
                    }
                }
            }
        }
        return out;
    }

    // 编辑距离兜底：索引候选为空且检索词不短时，用来捞拼错的指令（结果记 14 分，与词段近似同档）
    static int approxScore(String key, String q) {
        if (q.length() < 3 || key.length() > q.length() * 4) {
            return 0;
        }
        return nearestSegmentDistance(q, key) <= 2 ? 14 : 0;
    }

    static List<String> expandAlias(String token) {
        return aliases(token);
    }

    static boolean cjk(String s) {
        return hasCjk(s);
    }

    // 同义词展开；动态词尾变体不写回缓存，避免玩家随便打字把静态表撑大
    private static List<String> aliases(String token) {
        List<String> out = ALIASES.get(token);
        if (out != null) {
            return out;
        }
        // 拼音首字母：先展开成中文词，再套用该词的同义词组
        String cn = PINYIN.get(token);
        if (cn != null) {
            List<String> expanded = new ArrayList<>();
            expanded.add(token);
            expanded.add(cn);
            List<String> group = ALIASES.get(cn);
            if (group != null) {
                for (String g : group) {
                    if (!expanded.contains(g)) {
                        expanded.add(g);
                    }
                }
            }
            return expanded;
        }
        if (token.length() > 3) {
            if (token.endsWith("s")) {
                return List.of(token, token.substring(0, token.length() - 1));
            }
            return List.of(token, token + "s");
        }
        return List.of(token);
    }

    private static boolean hasCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    // 指令 key 的每一段（按空格/下划线/连字符/斜杠/冒号切）与检索词的最小编辑距离。
    // 长度差过大直接跳过，避免为每个词条都跑一遍完整的距离矩阵
    private static int nearestSegmentDistance(String token, String key) {
        int best = 99;
        int start = 0;
        for (int i = 0; i <= key.length(); i++) {
            boolean sep = i == key.length() || key.charAt(i) == ' ' || key.charAt(i) == '_'
                    || key.charAt(i) == '-' || key.charAt(i) == '/' || key.charAt(i) == ':';
            if (!sep) {
                continue;
            }
            int len = i - start;
            if (len > 1 && Math.abs(len - token.length()) <= 3) {
                best = Math.min(best, editDistance(token, key.substring(start, i)));
            }
            start = i + 1;
        }
        return best;
    }

    // 检索词归一化：去首尾空格、去前导 /、合并连续空白、小写
    public static String normalize(String s) {
        if (s == null) {
            return "";
        }
        String q = s.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        while (q.startsWith("/")) {
            q = q.substring(1);
        }
        return q;
    }

    private static String stripSlash(String key) {
        return key.startsWith("/") ? key.substring(1) : key;
    }

    // 跳字匹配：token 的字符按顺序出现在 key 中（/gv → give）。
    // 额外要求 key 不能比 token 长太多，否则短词能顺着长 key 一路捡字母，全是噪声
    private static boolean subsequenceFits(String token, String key) {
        if (key.length() > token.length() * 4) {
            return false;
        }
        int i = 0;
        for (int j = 0; j < key.length() && i < token.length(); j++) {
            if (key.charAt(j) == token.charAt(i)) {
                i++;
            }
        }
        return i == token.length();
    }

    // 编辑距离（仅比较前 24 字符，检索词都很短，避免长 key 拖慢）
    private static int editDistance(String a, String b) {
        int n = Math.min(a.length(), 24);
        int m = Math.min(b.length(), 24);
        if (Math.abs(n - m) > 3) {
            return 99;
        }
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[m];
    }
}
