package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 翻译条的分段文本模型：每一段带自己的颜色，方便「每个译文取它对应原文词的颜色」。
// 同时负责把物品/实体参数后面的 SNBT 内容（{display:{Name:'...'},Enchantments:[...]}）
// 翻成可读的中文片段，否则整段 NBT 会原样堆在翻译条上而且一个字都看不懂。
public final class BcdBarText {
    // 颜色占位：渲染时才换成当前主题色（释义色），改主题色不用重建模型
    public static final int THEME = -1;
    public static final int PUNCT = 0x6A7080;
    public static final int KEY = 0xC080FF;
    public static final int VALUE = 0xD8D8D8;
    public static final int ID_CN = 0x80C8FF;
    public static final int QUOTE = 0xE6C07A;

    public record Seg(String text, int color) {
    }

    // SNBT 键名中文映射：只收常见标签，未收录的保留原文（原样更利于对照 wiki）
    private static final Map<String, String> KEYS = Map.ofEntries(
            Map.entry("display", "显示"),
            Map.entry("Name", "名称"),
            Map.entry("Lore", "描述"),
            Map.entry("text", "文本"),
            Map.entry("color", "颜色"),
            Map.entry("italic", "斜体"),
            Map.entry("bold", "粗体"),
            Map.entry("Enchantments", "附魔"),
            Map.entry("StoredEnchantments", "存储附魔"),
            Map.entry("ench", "附魔"),
            Map.entry("id", "ID"),
            Map.entry("lvl", "等级"),
            Map.entry("Count", "数量"),
            Map.entry("Slot", "槽位"),
            Map.entry("tag", "标签"),
            Map.entry("Damage", "损伤值"),
            Map.entry("Unbreakable", "无法破坏"),
            Map.entry("HideFlags", "隐藏标签"),
            Map.entry("RepairCost", "修复成本"),
            Map.entry("CustomModelData", "自定义模型数据"),
            Map.entry("SkullOwner", "头颅主人"),
            Map.entry("BlockEntityTag", "方块实体标签"),
            Map.entry("EntityTag", "实体标签"),
            Map.entry("Items", "物品"),
            Map.entry("Attributes", "属性"),
            Map.entry("AttributeName", "属性名"),
            Map.entry("Base", "基础值"),
            Map.entry("Modifiers", "修饰符"),
            Map.entry("Amount", "数值"),
            Map.entry("Operation", "运算"),
            Map.entry("UUID", "UUID"),
            Map.entry("title", "标题"),
            Map.entry("author", "作者"),
            Map.entry("pages", "页面")
    );

    private BcdBarText() {
    }

    // 纯文本拼接：只用于日志与「原文/译文宽度」这类不需要颜色的地方
    public static String plain(List<Seg> segs) {
        StringBuilder sb = new StringBuilder();
        for (Seg s : segs) {
            sb.append(s.text());
        }
        return sb.toString();
    }

    // SNBT → 分段中文。输入以 { 开始、} 结束（调用方已截好），递归展开嵌套复合标签与列表
    public static List<Seg> snbt(String src) {
        List<Seg> out = new ArrayList<>();
        if (src == null || src.isEmpty()) {
            return out;
        }
        int end = parseValue(src, 0, out, "");
        if (end < src.length()) {
            // 解析提前结束（多余尾部字符）时原样补上，宁可多显示也不静默丢内容
            add(out, src.substring(end), PUNCT);
        }
        return out;
    }

    // 读一个值：复合标签 / 列表 / 引号串 / 裸字面量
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

    // 复合标签 {key:value,...}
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
                // 值解析不出进展（残缺输入）：跳出，避免死循环把渲染帧卡死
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

    // 列表 [v,v,...]；元素是复合标签时逐个展开（Enchantments:[{id:..},{id:..}]）
    private static int parseList(String s, int i, List<Seg> out, String key) {
        add(out, "[", PUNCT);
        i++;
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

    // 引号串：先判断是不是 JSON 文本组件（Name 常见写法 '{"text":"二向箔"}'），是就只取文字内容
    private static void addQuoted(List<Seg> out, String raw) {
        String text = jsonText(raw);
        if (text == null) {
            text = raw;
        }
        String cn = idCn(text);
        add(out, "「" + (cn == null ? text : cn) + "」", cn == null ? QUOTE : ID_CN);
    }

    // 裸值：注册 ID 走词库反查，其余（数字、布尔、坐标）原样显示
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
        // 大小写不统一的写法（NAME / display 的别名）再按小写查一次
        return KEYS.getOrDefault(key.toLowerCase(Locale.ROOT), key);
    }

    // 词库完整 ID 反查表（key 小写），快照引用变化时才重建：逐键解析 NBT 时不能每帧扫全表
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

    // 只对形似注册 ID 的字符串反查词库：普通中文、数字、坐标不会被误当成 ID
    private static String idCn(String raw) {
        if (!idLike(raw)) {
            return null;
        }
        Map<String, LexiconEntry> idx = byId();
        String lower = raw.toLowerCase(Locale.ROOT);
        LexiconEntry e = idx.get(lower);
        if (e == null && !lower.contains(":")) {
            // 无命名空间的 ID 补默认命名空间再查一次
            e = idx.get("minecraft:" + lower);
        }
        if (e == null && lower.startsWith("minecraft:")) {
            // 词库可能只存了不带命名空间的 key（原版内容常见），反向再试一次
            e = idx.get(lower.substring("minecraft:".length()));
        }
        return e == null ? null : e.value();
    }

    // 从 '{"text":"xxx"}' 里取出 xxx；不是文本组件时返回 null
    private static String jsonText(String raw) {
        String s = raw.trim();
        if (!s.startsWith("{") || !s.endsWith("}")) {
            return null;
        }
        int k = s.indexOf("\"text\"");
        if (k < 0) {
            return null;
        }
        int colon = s.indexOf(':', k + 6);
        if (colon < 0) {
            return null;
        }
        int q = colon + 1;
        while (q < s.length() && (s.charAt(q) == ' ' || s.charAt(q) == '\t')) {
            q++;
        }
        if (q >= s.length() || (s.charAt(q) != '"' && s.charAt(q) != '\'')) {
            return null;
        }
        char quote = s.charAt(q);
        int end = findQuoteEnd(s, q + 1, quote);
        if (end > s.length()) {
            return null;
        }
        return s.substring(q + 1, end).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    // 找引号结束位置（跳过反斜杠转义），找不到返回 s.length()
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
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '\n')) {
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

    // 与 BcdHudOverlay.idLike 同一套判定：逐字符判断，避免逐键编译正则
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
