package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BcdBarText {
    public static final int THEME = -1;
    public static final int PUNCT = 0x6A7080;
    public static final int KEY = 0xC080FF;
    public static final int VALUE = 0xD8D8D8;
    public static final int ID_CN = 0x80C8FF;
    public static final int QUOTE = 0xE6C07A;

    public record Seg(String text, int color) {
    }

    private static final Map<String, String> KEYS = Map.ofEntries(
            Map.entry("display", "显示"),
            Map.entry("name", "名称"),
            Map.entry("lore", "描述"),
            Map.entry("text", "文本"),
            Map.entry("translate", "翻译键"),
            Map.entry("with", "参数"),
            Map.entry("color", "颜色"),
            Map.entry("italic", "斜体"),
            Map.entry("bold", "粗体"),
            Map.entry("underlined", "下划线"),
            Map.entry("strikethrough", "删除线"),
            Map.entry("obfuscated", "混淆"),
            Map.entry("clickevent", "点击事件"),
            Map.entry("hoverevent", "悬停事件"),
            Map.entry("extra", "附加文本"),
            Map.entry("pages", "页面"),
            Map.entry("title", "标题"),
            Map.entry("author", "作者"),
            Map.entry("enchantments", "附魔"),
            Map.entry("storedenchantments", "存储附魔"),
            Map.entry("ench", "附魔"),
            Map.entry("id", "ID"),
            Map.entry("lvl", "等级"),
            Map.entry("count", "数量"),
            Map.entry("slot", "槽位"),
            Map.entry("tag", "标签"),
            Map.entry("tags", "标签"),
            Map.entry("damage", "损伤值"),
            Map.entry("unbreakable", "无法破坏"),
            Map.entry("hideflags", "隐藏标签"),
            Map.entry("repaircost", "修复成本"),
            Map.entry("custommodeldata", "自定义模型数据"),
            Map.entry("attributemodifiers", "属性修饰符"),
            Map.entry("attributename", "属性名"),
            Map.entry("base", "基础值"),
            Map.entry("modifiers", "修饰符"),
            Map.entry("amount", "数值"),
            Map.entry("operation", "运算"),
            Map.entry("uuid", "UUID"),
            Map.entry("skullowner", "头颅主人"),
            Map.entry("blockentitytag", "方块实体标签"),
            Map.entry("entitytag", "实体标签"),
            Map.entry("blockstatetag", "方块状态标签"),
            Map.entry("items", "物品"),
            Map.entry("attributes", "属性"),
            Map.entry("candestroy", "可破坏"),
            Map.entry("canplaceon", "可放置于"),
            Map.entry("custompotioneffects", "自定义药水效果"),
            Map.entry("potion", "药水"),
            Map.entry("custompotioncolor", "自定义药水颜色"),
            Map.entry("fireworks", "烟花"),
            Map.entry("explosions", "爆炸"),
            Map.entry("flight", "飞行时长"),
            Map.entry("type", "类型"),
            Map.entry("trail", "拖尾"),
            Map.entry("flicker", "闪烁"),
            Map.entry("colors", "颜色"),
            Map.entry("fadecolors", "渐隐颜色"),
            Map.entry("charged", "已装填"),
            Map.entry("chargedprojectiles", "已装填弹药"),
            Map.entry("customname", "自定义名称"),
            Map.entry("customnamevisible", "名称可见"),
            Map.entry("noai", "无AI"),
            Map.entry("silent", "静音"),
            Map.entry("nogravity", "无重力"),
            Map.entry("glowing", "发光"),
            Map.entry("invulnerable", "无敌"),
            Map.entry("persistencerequired", "保持加载"),
            Map.entry("health", "生命值"),
            Map.entry("absorptionamount", "伤害吸收"),
            Map.entry("armoritems", "护甲栏"),
            Map.entry("handitems", "手持物品"),
            Map.entry("passengers", "乘客"),
            Map.entry("fire", "着火时间"),
            Map.entry("ticksfrozen", "冰冻时间"),
            Map.entry("falldistance", "摔落距离"),
            Map.entry("onground", "在地面"),
            Map.entry("motion", "速度"),
            Map.entry("rotation", "朝向"),
            Map.entry("pos", "坐标"),
            Map.entry("air", "氧气"),
            Map.entry("deathtime", "死亡时间"),
            Map.entry("hurttime", "受伤时间"),
            Map.entry("hurtbytimestamp", "受伤时间戳"),
            Map.entry("brain", "大脑"),
            Map.entry("lefthanded", "左撇子"),
            Map.entry("mainhand", "主手"),
            Map.entry("age", "年龄"),
            Map.entry("forcedage", "强制年龄"),
            Map.entry("inlove", "求偶中"),
            Map.entry("variant", "变种"),
            Map.entry("profession", "职业"),
            Map.entry("career", "职级"),
            Map.entry("level", "等级"),
            Map.entry("xp", "经验"),
            Map.entry("offers", "交易"),
            Map.entry("recipes", "配方"),
            Map.entry("canpickuploot", "可拾取战利品"),
            Map.entry("team", "队伍"),
            Map.entry("score", "分数"),
            Map.entry("active_effects", "活跃效果"),
            Map.entry("activeeffects", "活跃效果"),
            Map.entry("angertime", "愤怒时间"),
            Map.entry("angryat", "愤怒目标"),
            Map.entry("saddle", "马鞍"),
            Map.entry("tame", "已驯服"),
            Map.entry("owneruuid", "主人UUID"),
            Map.entry("sitting", "蹲坐"),
            Map.entry("invisible", "隐形"),
            Map.entry("portalcooldown", "传送门冷却"),
            Map.entry("fallflying", "鞘翅滑翔"),
            Map.entry("amplifier", "等级"),
            Map.entry("duration", "持续时间"),
            Map.entry("ambient", "环境"),
            Map.entry("showparticles", "显示粒子"),
            Map.entry("showicon", "显示图标"),
            Map.entry("lock", "上锁"),
            Map.entry("loottable", "战利品表"),
            Map.entry("loottableseed", "战利品表种子")
    );

    private BcdBarText() {
    }

    public static String plain(List<Seg> segs) {
        StringBuilder sb = new StringBuilder();
        for (Seg s : segs) {
            sb.append(s.text());
        }
        return sb.toString();
    }

    public static List<Seg> snbt(String src) {
        List<Seg> out = new ArrayList<>();
        if (src == null || src.isEmpty()) {
            return out;
        }
        int end = parseValue(src, 0, out, "");
        if (end < src.length()) {
            add(out, src.substring(end), PUNCT);
        }
        return out;
    }

    private static int parseValue(String s, int i, List<Seg> out, String key) {
        i = skipWs(s, i);
        if (i >= s.length()) {
            return i;
        }
        char c = s.charAt(i);
        if (c == '{') {
            return parseCompound(s, i, out);
        }
        if (c == '[') {
            return parseList(s, i, out, key);
        }
        if (c == '\'' || c == '"') {
            int end = findQuoteEnd(s, i + 1, c);
            String raw = s.substring(i + 1, Math.min(end, s.length()));
            addQuoted(out, raw);
            return Math.min(end + 1, s.length());
        }
        int end = i;
        while (end < s.length()) {
            char ch = s.charAt(end);
            if (ch == ',' || ch == '}' || ch == ']') {
                break;
            }
            end++;
        }
        addValue(out, s.substring(i, end).trim());
        return end;
    }

    private static int parseCompound(String s, int i, List<Seg> out) {
        add(out, "{", PUNCT);
        i++;
        while (i < s.length()) {
            i = skipWs(s, i);
            if (i >= s.length()) {
                break;
            }
            if (s.charAt(i) == '}') {
                add(out, "}", PUNCT);
                return i + 1;
            }
            int keyStart = i;
            String key;
            char c = s.charAt(i);
            if (c == '\'' || c == '"') {
                int end = findQuoteEnd(s, i + 1, c);
                key = s.substring(i + 1, Math.min(end, s.length()));
                i = Math.min(end + 1, s.length());
            } else {
                int end = i;
                while (end < s.length()) {
                    char ch = s.charAt(end);
                    if (ch == ':' || ch == ',' || ch == '}') {
                        break;
                    }
                    end++;
                }
                key = s.substring(keyStart, end).trim();
                i = end;
            }
            add(out, keyLabel(key), KEY);
            if (i < s.length() && s.charAt(i) == ':') {
                add(out, ":", PUNCT);
                i++;
            }
            int next = parseValue(s, i, out, key);
            if (next <= i) {
                break;
            }
            i = next;
            if (i < s.length() && s.charAt(i) == ',') {
                add(out, ",", PUNCT);
                i++;
            }
        }
        add(out, "}", PUNCT);
        return Math.min(i, s.length());
    }

    private static int parseList(String s, int i, List<Seg> out, String key) {
        add(out, "[", PUNCT);
        i++;
        int typeEnd = typedArrayPrefix(s, i);
        if (typeEnd > i) {
            add(out, s.substring(i, typeEnd), PUNCT);
            i = typeEnd;
        }
        while (i < s.length()) {
            i = skipWs(s, i);
            if (i >= s.length()) {
                break;
            }
            if (s.charAt(i) == ']') {
                add(out, "]", PUNCT);
                return i + 1;
            }
            int next = parseValue(s, i, out, key);
            if (next <= i) {
                break;
            }
            i = next;
            if (i < s.length() && s.charAt(i) == ',') {
                add(out, ",", PUNCT);
                i++;
            }
        }
        add(out, "]", PUNCT);
        return Math.min(i, s.length());
    }

    private static int typedArrayPrefix(String s, int i) {
        if (i >= s.length()) {
            return i;
        }
        char c = s.charAt(i);
        boolean isType = c == 'B' || c == 'I' || c == 'L' || c == 'F' || c == 'D' || c == 'S'
                || c == 'b' || c == 'i' || c == 'l' || c == 'f' || c == 'd' || c == 's';
        if (isType && i + 1 < s.length() && s.charAt(i + 1) == ';') {
            return i + 2;
        }
        return i;
    }

    private static void addQuoted(List<Seg> out, String raw) {
        String text = jsonText(raw);
        if (text == null) {
            text = raw;
        }
        String cn = idCn(text);
        add(out, "「" + (cn == null ? text : cn) + "」", cn == null ? QUOTE : ID_CN);
    }

    private static void addValue(List<Seg> out, String raw) {
        if (raw.isEmpty()) {
            return;
        }
        String cn = idCn(raw);
        add(out, cn == null ? raw : cn, cn == null ? VALUE : ID_CN);
    }

    private static String keyLabel(String key) {
        if (key.isEmpty()) {
            return "?";
        }
        String cn = KEYS.get(key);
        if (cn != null) {
            return cn;
        }
        return KEYS.getOrDefault(key.toLowerCase(Locale.ROOT), key);
    }

    private static List<LexiconEntry> lastSnap = null;
    private static final Map<String, LexiconEntry> BY_ID = new java.util.HashMap<>();

    private static Map<String, LexiconEntry> byId() {
        List<LexiconEntry> snap = LexiconManager.snapshot();
        if (snap != lastSnap) {
            lastSnap = snap;
            BY_ID.clear();
            for (LexiconEntry e : snap) {
                if (!e.value().isBlank()) {
                    BY_ID.putIfAbsent(LexiconManager.keyLower(e), e);
                }
            }
        }
        return BY_ID;
    }

    private static String idCn(String raw) {
        if (!idLike(raw)) {
            return null;
        }
        Map<String, LexiconEntry> idx = byId();
        String lower = raw.toLowerCase(Locale.ROOT);
        LexiconEntry e = idx.get(lower);
        if (e == null && !lower.contains(":")) {
            e = idx.get("minecraft:" + lower);
        }
        if (e == null && lower.startsWith("minecraft:")) {
            e = idx.get(lower.substring("minecraft:".length()));
        }
        return e == null ? null : e.value();
    }

    private static String jsonText(String raw) {
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        char first = s.charAt(0);
        if (first == '{') {
            String t = jsonObjectText(s, 0);
            return (t == null || t.isEmpty()) ? null : t;
        }
        if (first == '[') {
            StringBuilder sb = new StringBuilder();
            int i = 0;
            while (i < s.length()) {
                if (s.charAt(i) == '{') {
                    String t = jsonObjectText(s, i);
                    if (t != null && !t.isEmpty()) {
                        sb.append(t);
                    }
                    int close = matchBrace(s, i);
                    if (close < 0) {
                        break;
                    }
                    i = close + 1;
                } else {
                    i++;
                }
            }
            return sb.length() == 0 ? null : sb.toString();
        }
        return null;
    }

    private static String jsonObjectText(String s, int brace) {
        int end = matchBrace(s, brace);
        if (end < 0) {
            end = s.length();
        }
        int k = s.indexOf("\"text\"", brace);
        int k2 = s.indexOf("'text'", brace);
        if (k2 >= 0 && (k < 0 || k2 < k)) {
            k = k2;
        }
        if (k < 0 || k >= end) {
            return null;
        }
        return stringValueAfter(s, k + 6);
    }

    private static int matchBrace(String s, int open) {
        int depth = 0;
        char quote = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                    continue;
                }
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String stringValueAfter(String s, int from) {
        int i = from;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n' && c != ':') {
                break;
            }
            i++;
        }
        if (i >= s.length()) {
            return null;
        }
        char q = s.charAt(i);
        if (q != '"' && q != '\'') {
            return null;
        }
        int end = findQuoteEnd(s, i + 1, q);
        if (end > s.length()) {
            return null;
        }
        return s.substring(i + 1, end).replace("\\\"", "\"").replace("\\\\", "\\").replace("\\'", "'");
    }

    private static int findQuoteEnd(String s, int from, char quote) {
        int i = from;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == quote) {
                return i;
            }
            i++;
        }
        return s.length();
    }

    private static int skipWs(String s, int i) {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                break;
            }
            i++;
        }
        return i;
    }

    private static void add(List<Seg> out, String text, int color) {
        if (text.isEmpty()) {
            return;
        }
        out.add(new Seg(text, color));
    }

    private static boolean idLike(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == ':' || c == '.' || c == '/' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }
}
