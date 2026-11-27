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

    // SNBT 键名中文映射：全部用小写键存储，keyLabel 会把输入也转小写再查，
    // 因此 PascalCase（CustomName）、snake_case（active_effects）都能命中；未收录的保留原文。
    private static final Map<String, String> KEYS = Map.ofEntries(
            // 文本组件 / 展示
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
            // 附魔 / 通用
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
            // 物品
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
            // 实体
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
            // 药水效果
            Map.entry("amplifier", "等级"),
            Map.entry("duration", "持续时间"),
            Map.entry("ambient", "环境"),
            Map.entry("showparticles", "显示粒子"),
            Map.entry("showicon", "显示图标"),
            // 方块实体
            Map.entry("lock", "上锁"),
            Map.entry("loottable", "战利品表"),
            Map.entry("loottableseed", "战利品表种子")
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
    // 也兼容类型化数组 [I;1,2,3] / [B;0b,1b] / [L;..] / [F;..] / [D;..] / [S;..]
    private static int parseList(String s, int i, List<Seg> out, String key) {
        add(out, "[", PUNCT);
        i++;
        int typeEnd = typedArrayPrefix(s, i);
        if (typeEnd > i) {
            // 保留 [X; 前缀（它表达了数组类型，去掉会丢失信息）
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

    // 类型化数组前缀：B/I/L/F/D/S 后紧跟分号（如 [I;100,64,200]）；返回分号之后的下标，否则返回 i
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

    // 从 JSON 文本组件里取出可读文字：
    //   '{"text":"xxx"}'              -> xxx
    //   '[{"text":"a"},{"text":"b"}]' -> ab（逐个组件拼接）
    // 不是文本组件（或没有 text 字段）时返回 null，调用方回退为原文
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

    // 从 { 位置解析单个文本组件对象，取 "text" / 'text' 字段的值；取不到返回 null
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
        // "text" 与 'text' 长度都是 6，k+6 落在 key 结束引号之后
        return stringValueAfter(s, k + 6);
    }

    // 匹配 { 的配对 }（跳过嵌套括号与引号内字符）；返回 } 的下标，找不到返回 -1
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

    // 从 key 结束之后起，跳过冒号与空白，读取一个引号字符串值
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
