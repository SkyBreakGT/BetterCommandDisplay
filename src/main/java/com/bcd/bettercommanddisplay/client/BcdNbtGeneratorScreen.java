package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.suggest.BcdSmartSearch;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

// 图形化 NBT 生成器：Ctrl+N 打开，填物品/名称/多条附魔/额外 NBT 后自动拼成 /give 指令并填回聊天输入框。
// 名称与附魔有独立的图形化输入框，其余标签直接在「额外 NBT」里手写
// 物品/附魔输入框接词库自动补全：直接输中文名（钻石剑、锋利）也能选中并解析成注册 ID
public class BcdNbtGeneratorScreen extends Screen {
    private static final int W = 300;
    // 标题栏加高到 24：里面同时放标题和"提示 / 报错"一行，
    // 不再把提示行塞在输入框下面，避免被候选下拉或后渲染的输入框盖住
    private static final int HEAD = 24;
    // 五个输入框（间距 28）到 y=156 结束；y=160 起是候选下拉的固定区域（5 行 × 10 = 52），
    // 下拉只在这里展开，永远不会压住输入框、提示行和「生成」按钮。
    // 整窗 238 高：240 的 GUI 高度（720p + 自动缩放）刚好放得下
    private static final int LIST_TOP = 160;
    private static final int H = 238;
    private static final int SUG_VISIBLE = 5;
    private static final int SUG_ROW = 10;
    // 候选最多保留这么多条：多出来的用滚轮往下翻，不再只给前 5 条
    private static final int SUG_MAX = 80;

    private final Screen parent;
    private EditBox itemBox, countBox, nameBox, enchBox, extraBox;
    private Button genBtn;
    private Component status;
    private int px, py;

    // 补全列表缓存：输入框/检索词/词库版本变化时才重算，避免每帧扫一遍全词库
    private EditBox sugField;
    private String sugType = "";
    private String sugSig = "";
    private List<LexiconEntry> sugList = List.of();
    private int hoverSug = -1;
    // 下拉当前滚到的顶部序号：候选超过可见行数时用滚轮翻页
    private int sugScroll = 0;

    public BcdNbtGeneratorScreen(Screen parent) {
        super(Component.translatable("screen.bcd.nbtgen.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        px = Math.max(2, (this.width - W) / 2);
        py = Math.max(2, (this.height - H) / 2 - 10);
        itemBox = field(px + 8, py + 26, "screen.bcd.nbtgen.item", "");
        countBox = field(px + 8, py + 54, "screen.bcd.nbtgen.count", "1");
        nameBox = field(px + 8, py + 82, "screen.bcd.nbtgen.name", "");
        enchBox = field(px + 8, py + 110, "screen.bcd.nbtgen.ench", "");
        // 额外 NBT：名称/附魔覆盖不到的标签（Unbreakable、CustomModelData、Items 等）直接手写
        extraBox = field(px + 8, py + 138, "screen.bcd.nbtgen.extra", "");
        sugSig = "";
        sugField = null;
        sugList = List.of();
        setInitialFocus(itemBox);
        genBtn = Button.builder(Component.translatable("screen.bcd.nbtgen.generate"), b -> generate())
                .bounds(px + 8, py + H - 24, W - 16, 18).build();
        addRenderableWidget(genBtn);
    }

    private EditBox field(int x, int y, String hintKey, String value) {
        EditBox box = new EditBox(BcdFont.get(), x, y, W - 16, 18, Component.empty());
        box.setMaxLength(256);
        box.setHint(Component.translatable(hintKey));
        box.setValue(value);
        addRenderableWidget(box);
        return box;
    }

    private void generate() {
        // 物品/附魔都允许直接写中文名，生成时按词库解析成注册 ID；支持多个候选时保留原文交给服务端报错
        String item = resolve(itemBox.getValue().trim(), "item");
        if (item.isEmpty()) {
            status = Component.translatable("screen.bcd.nbtgen.need_item");
            setFocused(itemBox);
            return;
        }
        // 解析不出注册 ID（中文名有多个同名候选）：直接生成会拼出非法指令，这里给出明确提示
        if (!isRegistryId(item)) {
            status = Component.translatable("screen.bcd.nbtgen.bad_item", itemBox.getValue().trim());
            setFocused(itemBox);
            return;
        }
        // 数量只接受正整数，非法时按 1
        int count = 1;
        try {
            count = Math.max(1, Math.min(6400, Integer.parseInt(countBox.getValue().trim())));
        } catch (NumberFormatException ignored) {
        }
        StringBuilder nbt = new StringBuilder();
        String name = nameBox.getValue().trim();
        if (!name.isEmpty()) {
            // 两层转义：先按 JSON 字符串转义反斜杠/双引号，再按 SNBT 单引号串转义反斜杠/单引号。
            // 只转 JSON 会把名字里的 ' 当成 SNBT 字符串结束符，整条指令直接解析失败
            String json = name.replace("\\", "\\\\").replace("\"", "\\\"");
            String snbt = json.replace("\\", "\\\\").replace("'", "\\'");
            nbt.append("display:{Name:'{\"text\":\"").append(snbt).append("\"}'}");
        }
        // 附魔支持多条：锋利5, 耐久3, 荆棘2（半角/全角逗号、顿号、分号都能分词），
        // 合成一个 Enchantments 数组，而不是只保留第一条
        String ench = enchBox.getValue().trim();
        if (!ench.isEmpty()) {
            StringBuilder list = new StringBuilder();
            for (String part : ench.split("[,，、;；]")) {
                EnchantInput ei = splitEnchant(part);
                if (ei.name().isEmpty()) {
                    continue;
                }
                String id = resolve(ei.name(), "enchantment");
                // 裸英文 ID 补上默认命名空间；resolve 保留的中文原文（多候选）不能加前缀，
                // 否则 "锋利" 会变成非法的 "minecraft:锋利"，错误信息反而更难懂
                if (!id.isEmpty() && !id.contains(":") && id.matches("[a-z0-9_.\\-/]+")) {
                    id = "minecraft:" + id;
                }
                if (!isRegistryId(id)) {
                    status = Component.translatable("screen.bcd.nbtgen.bad_ench", ei.name());
                    setFocused(enchBox);
                    return;
                }
                if (list.length() > 0) {
                    list.append(',');
                }
                list.append("{id:\"").append(id).append("\",lvl:").append(ei.level()).append('}');
            }
            if (list.length() > 0) {
                if (nbt.length() > 0) {
                    nbt.append(',');
                }
                nbt.append("Enchantments:[").append(list).append(']');
            }
        }
        // 额外 NBT：原样并进复合标签，允许直接粘贴外层 {..}；用来补名称/附魔覆盖不到的标签，
        // 一次填多个标签就用逗号分隔（Unbreakable:1b,CustomModelData:123）
        String extra = extraBox.getValue().trim();
        if (!extra.isEmpty()) {
            if (extra.startsWith("{")) {
                extra = extra.substring(1);
            }
            if (extra.endsWith("}")) {
                extra = extra.substring(0, extra.length() - 1);
            }
            extra = extra.trim();
            if (!extra.isEmpty()) {
                if (nbt.length() > 0) {
                    nbt.append(',');
                }
                nbt.append(extra);
            }
        }
        // 1.20.1 的物品 NBT 必须紧跟在物品 ID 后面，写在数量之后会被当成多余数据：
        // /give @s <物品>{<NBT>} <数量>。物品本身已带 {..} 时把新字段并进原复合标签
        String itemArg = item;
        if (nbt.length() > 0) {
            int open = item.indexOf('{');
            if (open >= 0 && item.endsWith("}")) {
                String inside = item.substring(open + 1, item.length() - 1).trim();
                itemArg = item.substring(0, item.length() - 1)
                        + (inside.isEmpty() ? "" : ",") + nbt + "}";
            } else {
                itemArg = item + "{" + nbt + "}";
            }
        }
        String cmd = "/give @s " + itemArg + " " + count;
        BcdLog.command("NBT 生成器", cmd);
        // 回到聊天界面并把生成的指令填进输入框，保留来源返回链
        Screen back = parent instanceof BcdChatScreen bcd ? bcd.returnScreen() : null;
        this.minecraft.setScreen(new BcdChatScreen(cmd, back));
    }

    // 生成前的合法性检查：注册 ID 只允许小写字母/数字/下划线/点/横线/冒号，物品还允许尾随一段 SNBT。
    // 中文名（多候选未选中）会被判为非法，避免把 "/give @s 木板 1" 这种废指令塞回聊天框
    private static boolean isRegistryId(String s) {
        if (s.isEmpty()) {
            return false;
        }
        int brace = s.indexOf('{');
        String head = brace >= 0 ? s.substring(0, brace) : s;
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_'
                    || c == ':' || c == '.' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    // 中文名 → 注册 ID：先按完整 ID 精确命中，再按语言名精确命中；同名多条（如"木板"）不擅自猜，
    // 保留原文让服务端给出明确报错，比生成一条错误物品更安全。
    // 唯一例外：附魔常被原版和多个模组重复收录，同名里只有一条原版（key 不带命名空间）时取它，
    // 否则 id 会留在中文原文上，/give 直接报非法 ID
    private static String resolve(String raw, String type) {
        if (raw.isEmpty() || raw.contains(":")) {
            return raw;
        }
        String q = raw.toLowerCase(Locale.ROOT);
        List<LexiconEntry> byValue = new ArrayList<>();
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (!type.equals(e.type())) {
                continue;
            }
            String key = LexiconManager.keyLower(e);
            if (key.equals(q) || key.equals("minecraft:" + q)) {
                return e.key();
            }
            if (e.value() != null && e.value().equalsIgnoreCase(raw)) {
                byValue.add(e);
            }
        }
        if (byValue.size() == 1) {
            return byValue.get(0).key();
        }
        LexiconEntry vanilla = null;
        for (LexiconEntry e : byValue) {
            if (!e.key().contains(":")) {
                if (vanilla != null) {
                    return raw;
                }
                vanilla = e;
            }
        }
        return vanilla == null ? raw : vanilla.key();
    }

    // 唯一命中：已完整、无歧义的输入不再弹下拉，否则列表会把下面的输入框整块盖住
    private static LexiconEntry uniqueMatch(String raw, String type) {
        String q = raw.toLowerCase(Locale.ROOT);
        LexiconEntry valueHit = null;
        int hits = 0;
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (!type.equals(e.type())) {
                continue;
            }
            String key = LexiconManager.keyLower(e);
            if (key.equals(q) || key.equals("minecraft:" + q)) {
                return e;
            }
            if (e.value() != null && e.value().equalsIgnoreCase(raw)) {
                valueHit = e;
                hits++;
            }
        }
        return hits == 1 ? valueHit : null;
    }

    private record EnchantInput(String name, int level) {
    }

    // 附魔输入拆分：全角空格也当分隔符，并允许等级数字紧跟名字（锋利5 / 荆棘255）
    private static EnchantInput splitEnchant(String raw) {
        String s = raw.replace('\u3000', ' ').replace('\u00A0', ' ').trim();
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) >= '0' && s.charAt(end - 1) <= '9') {
            end--;
        }
        String name = s.substring(0, end).trim();
        int level = 1;
        if (end < s.length()) {
            try {
                level = Math.max(1, Math.min(255, Integer.parseInt(s.substring(end))));
            } catch (NumberFormatException ignored) {
            }
        }
        return new EnchantInput(name, level);
    }

    // 补全缓存签名：类型 + 归一前的检索词 + 词库版本。附魔框的"锋利 5"只取 ID 部分参与检索
    private String currentSig() {
        if (sugField == null) {
            return "";
        }
        return sugType + '|' + sugQuery(sugField) + '|' + LexiconManager.version();
    }

    // 补全检索词：附魔框支持多条（锋利5, 耐久3），只对最后一条生效；
    // 物品框里手写的 NBT 不参与检索，否则 "{display:...}" 会把候选全过滤掉
    private String sugQuery(EditBox box) {
        String q = box.getValue().trim();
        if (box == enchBox) {
            q = splitEnchant(lastEnchPart(q)).name();
        } else if (box == itemBox) {
            int brace = q.indexOf('{');
            if (brace >= 0) {
                q = q.substring(0, brace).trim();
            }
        }
        return q;
    }

    // 当前焦点框的补全类型：物品框查 item，附魔框查 enchantment，其它框不给补全
    private void updateSuggestions() {
        EditBox box = itemBox.isFocused() ? itemBox : (enchBox.isFocused() ? enchBox : null);
        if (box == null) {
            sugField = null;
            sugList = List.of();
            return;
        }
        sugField = box;
        sugType = box == itemBox ? "item" : "enchantment";
        String sig = currentSig();
        if (sig.equals(sugSig)) {
            return;
        }
        sugSig = sig;
        // 检索词变了，下拉回到顶部
        sugScroll = 0;
        String query = sugQuery(box);
        // 已完整命中唯一词条（minecraft:thorns、荆棘 255）就不弹下拉：没有可选内容，
        // 还会把下面的输入框整块盖住
        if (uniqueMatch(query, sugType) != null) {
            sugList = List.of();
            return;
        }
        String q = BcdSmartSearch.normalize(query);
        if (q.isEmpty()) {
            // 附魔框空着、或刚勾完一条只剩分隔符：列出全部附魔，供直接连续勾选多条；
            // 物品框空着时不弹（那只是还没开始输入）
            if (box == enchBox) {
                List<LexiconEntry> all = new ArrayList<>();
                for (LexiconEntry e : LexiconManager.snapshot()) {
                    if ("enchantment".equals(e.type())) {
                        all.add(e);
                    }
                }
                all.sort(Comparator.comparing(LexiconEntry::key));
                sugList = all.size() > SUG_MAX ? new ArrayList<>(all.subList(0, SUG_MAX)) : all;
            } else {
                sugList = List.of();
            }
            return;
        }
        List<LexiconEntry> pool = new ArrayList<>();
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (sugType.equals(e.type())) {
                pool.add(e);
            }
        }
        try {
            sugList = BcdSmartSearch.rank(pool, query, SUG_MAX);
        } catch (Throwable e) {
            // 运行中换 jar 可能触发 LinkageError：退回包含匹配，绝不让渲染帧崩溃
            List<LexiconEntry> out = new ArrayList<>();
            for (LexiconEntry en : pool) {
                if (LexiconManager.keyLower(en).contains(q)
                        || LexiconManager.valueLower(en).contains(q)) {
                    out.add(en);
                    if (out.size() >= SUG_MAX) {
                        break;
                    }
                }
            }
            sugList = out;
        }
    }

    // 附魔多条的条目分隔符：半角/全角逗号、顿号、分号（全角空格不算，它是名字与等级的分隔）
    private static boolean isEnchSep(char c) {
        return c == ',' || c == '，' || c == '、' || c == ';' || c == '；';
    }

    // 最后一个分隔符的位置：没有分隔符返回 -1
    private static int lastEnchCut(String raw) {
        int cut = -1;
        for (int i = 0; i < raw.length(); i++) {
            if (isEnchSep(raw.charAt(i))) {
                cut = i;
            }
        }
        return cut;
    }

    private static String lastEnchPart(String raw) {
        int cut = lastEnchCut(raw);
        return cut < 0 ? raw : raw.substring(cut + 1);
    }

    // 按分隔符把附魔框内容切成一条条（跳过空段），用于勾选状态的比对与取消勾选后的重建
    private static List<String> enchParts(String raw) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= raw.length(); i++) {
            if (i == raw.length() || isEnchSep(raw.charAt(i))) {
                String p = raw.substring(start, i).trim();
                if (!p.isEmpty()) {
                    out.add(p);
                }
                start = i + 1;
            }
        }
        return out;
    }

    // 这一段附魔是否就是该词条：中文名或注册 ID 任一命中即算
    private static boolean partMatches(String part, LexiconEntry e) {
        EnchantInput ei = splitEnchant(part);
        return ei.name().equalsIgnoreCase(e.key()) || ei.name().equalsIgnoreCase(e.value());
    }

    // 两条 ID 是否指同一个注册项（忽略 minecraft: 前缀），用于判断"这段已经是这一条"
    private static boolean sameId(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT);
        String y = b.toLowerCase(Locale.ROOT);
        return x.equals(y) || x.equals("minecraft:" + y) || y.equals("minecraft:" + x);
    }

    // 已提交（在分隔符之前）的条目里是否含该词条，用于下拉行首打勾
    private static boolean enchPicked(String raw, LexiconEntry e) {
        int cut = lastEnchCut(raw);
        if (cut < 0) {
            return false;
        }
        for (String p : enchParts(raw.substring(0, cut + 1))) {
            if (partMatches(p, e)) {
                return true;
            }
        }
        return false;
    }

    // 取消勾选：把前缀里命中的条目去掉，其余原样保留；没命中返回 null
    private static String unselectEnch(String raw, LexiconEntry e) {
        int cut = lastEnchCut(raw);
        if (cut < 0) {
            return null;
        }
        List<String> parts = enchParts(raw.substring(0, cut + 1));
        StringBuilder sb = new StringBuilder();
        boolean hit = false;
        for (String p : parts) {
            if (partMatches(p, e)) {
                hit = true;
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(p);
        }
        if (!hit) {
            return null;
        }
        // 末尾保留一个分隔符：下拉继续开着，可以接着点下一条
        return sb.length() == 0 ? "" : sb + ", ";
    }

    // 下拉里点选附魔：已选的再点一次取消，未选的追加到列表末尾，列表保持打开可连续勾选
    private void pickEnch(LexiconEntry entry) {
        String raw = enchBox.getValue();
        String unselected = unselectEnch(raw, entry);
        if (unselected != null) {
            enchBox.setValue(unselected);
            setFocused(enchBox);
            return;
        }
        int cut = lastEnchCut(raw);
        String prefix = cut < 0 ? "" : raw.substring(0, cut + 1);
        String lastText = cut < 0 ? raw : raw.substring(cut + 1);
        EnchantInput last = splitEnchant(lastText);
        int level = last.level();
        String tail = level > 1 ? " " + level : "";
        String base;
        if (last.name().isEmpty()) {
            // 空段（刚选完一条，末尾只剩分隔符）：直接追加
            base = prefix;
        } else if (!isRegistryId(last.name()) || sameId(last.name(), entry.key())) {
            // 半截中文输入、或已经就是这一条：替换当前段（把中文补全成注册 ID）
            base = prefix;
        } else {
            // 当前段已经是另一条完整的附魔 ID：保留它再追加，绝不覆盖前面选好的
            base = prefix + lastText.trim() + ", ";
        }
        enchBox.setValue(base + entry.key() + tail + ", ");
        setFocused(enchBox);
    }

    // 补全下拉的矩形：{x, y, w, rows}；没有候选时返回 null。
    // 固定在输入框下方的专用区域，不再贴着焦点框上下翻——贴着画会压住别的输入框和提示文字，
    // 半透明背景下还会和底下的字糊成一团
    private int[] sugRect() {
        if (sugField == null || sugList.isEmpty()) {
            return null;
        }
        return new int[]{px + 8, py + LIST_TOP, W - 16, Math.min(sugList.size(), SUG_VISIBLE)};
    }

    private void applySuggestion(LexiconEntry entry) {
        if (sugField == enchBox) {
            // 附魔走多选：追加或取消勾选，下拉保持打开，可以连续点好几条
            pickEnch(entry);
            return;
        }
        // 物品框单选：手写的 NBT 跟着保留，选完候选不会把已填的标签清空
        String raw = itemBox.getValue();
        int brace = raw.indexOf('{');
        String tail = brace >= 0 ? raw.substring(brace) : "";
        itemBox.setValue(entry.key() + tail);
        setFocused(itemBox);
        // 选中后把签名锚定到新值：否则下一帧重算时新内容仍匹配自己，下拉会立刻重新弹出
        sugSig = currentSig();
        sugList = List.of();
        sugScroll = 0;
    }

    // Tab/回车能否直接选中候选：附魔框空着时下拉会列出全部附魔（供连续勾选），
    // 这时按回车应该是"生成"而不是随手加上第一条
    private boolean canQuickPick() {
        return sugField != null && !sugList.isEmpty() && !sugQuery(sugField).isEmpty();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Tab 选中当前可见的第一条候选：与聊天框补全的操作习惯一致
        if (keyCode == GLFW.GLFW_KEY_TAB && canQuickPick()) {
            applySuggestion(sugList.get(Math.min(sugScroll, sugList.size() - 1)));
            return true;
        }
        // 回车：有正在检索的候选时先选中最上面那条，否则直接生成（不必再点按钮）
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (canQuickPick()) {
                applySuggestion(sugList.get(Math.min(sugScroll, sugList.size() - 1)));
            } else {
                generate();
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int[] r = sugRect();
        if (r != null && button == 0
                && mouseX >= r[0] && mouseX <= r[0] + r[2]
                && mouseY >= r[1] && mouseY <= r[1] + 2 + r[3] * SUG_ROW) {
            int idx = (int) ((mouseY - r[1] - 1) / SUG_ROW) + sugScroll;
            if (idx >= 0 && idx < sugList.size()) {
                applySuggestion(sugList.get(idx));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    // 滚轮翻下拉：候选超过可见行数时可上下滚动，不再只能看到前 5 条
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int[] r = sugRect();
        if (r != null && sugList.size() > SUG_VISIBLE
                && mouseX >= r[0] && mouseX <= r[0] + r[2]
                && mouseY >= r[1] && mouseY <= r[1] + 2 + r[3] * SUG_ROW) {
            int max = sugList.size() - SUG_VISIBLE;
            int step = delta > 0 ? -1 : 1;
            sugScroll = Math.max(0, Math.min(max, sugScroll + step));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 浮动面板，不做全屏暗化
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(px, py, px + W, py + H, 0xD0101018);
        g.renderOutline(px, py, W, H, 0xFF3C3C50);
        g.fill(px, py, px + W, py + HEAD, 0x40405070);
        g.drawString(BcdFont.get(), this.title, px + 6, py + 4, 0xFFFFFF, false);
        // 提示与报错都放在标题栏第二行：下面整块留给候选列表，两者不再抢同一位置互相压字
        String line = status != null ? status.getString() : BcdTextCache.get("screen.bcd.nbtgen.hint");
        g.drawString(BcdFont.get(), clip(line, W - 12), px + 6, py + 15,
                status != null ? 0xFF6060 : 0x9090A0, false);
        super.render(g, mouseX, mouseY, partialTick);

        // 补全下拉画在最后：只有命中下拉矩形内的点击才会被列表接管，
        // 固定区域在输入框之下、按钮之上，不再覆盖任何控件
        updateSuggestions();
        int[] r = sugRect();
        if (r == null) {
            hoverSug = -1;
            return;
        }
        hoverSug = -1;
        int rows = r[3];
        if (mouseX >= r[0] && mouseX <= r[0] + r[2]
                && mouseY >= r[1] + 1 && mouseY < r[1] + 1 + rows * SUG_ROW) {
            int idx = (int) ((mouseY - r[1] - 1) / SUG_ROW) + sugScroll;
            if (idx >= 0 && idx < sugList.size()) {
                hoverSug = idx;
            }
        }
        int bottom = r[1] + 2 + rows * SUG_ROW;
        // 先把之前累积的字体批次提交掉：否则列表的不透明底色可能被后提交的旧文字压住，
        // 看起来就是「底下的字透上来」和列表文字叠在一起
        g.flush();
        // 不透明底色：列表区域下面就是面板，半透明会把两层的字混在一起
        g.fill(r[0], r[1], r[0] + r[2], bottom, 0xFF0F0F16);
        g.renderOutline(r[0], r[1], r[2], bottom - r[1], 0xFF3C3C50);
        boolean scrollable = sugList.size() > rows;
        int rightPad = scrollable ? 6 : 3;
        for (int i = 0; i < rows; i++) {
            int idx = sugScroll + i;
            if (idx >= sugList.size()) {
                break;
            }
            LexiconEntry e = sugList.get(idx);
            int ry = r[1] + 1 + i * SUG_ROW;
            if (idx == hoverSug) {
                g.fill(r[0] + 1, ry, r[0] + r[2] - 1, ry + SUG_ROW, 0x40FFFFFF);
            }
            // 左侧注册 ID，右侧中文名；两侧各占一半，长名字截断，不挤掉对方。
            // 附魔多选：已勾选的行首打绿点、文字染绿，再点一次即取消
            int half = (r[2] - 8 - (scrollable ? 4 : 0)) / 2;
            boolean picked = sugField == enchBox && enchPicked(enchBox.getValue(), e);
            int keyX = r[0] + 3;
            if (picked) {
                g.fill(keyX, ry + 3, keyX + 3, ry + 6, 0x60E060);
                keyX += 6;
            }
            g.drawString(BcdFont.get(), clip(e.key(), half - (picked ? 6 : 0)), keyX, ry + 1,
                    picked ? 0x60E060 : 0xE0E0E0, false);
            if (!e.value().isEmpty()) {
                String v = clip(e.value(), half);
                g.drawString(BcdFont.get(), v, r[0] + r[2] - rightPad - BcdFont.get().width(v), ry + 1,
                        BcdHudOverlay.parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060), false);
            }
        }
        // 滚动条：候选多于可见行时在右侧画一条，提示下面还有没显示完的条目
        if (scrollable) {
            int tx = r[0] + r[2] - 4;
            int tTop = r[1] + 2;
            int tH = rows * SUG_ROW - 2;
            g.fill(tx, tTop, tx + 2, tTop + tH, 0xFF262630);
            int maxScroll = sugList.size() - rows;
            int thumbH = Math.max(4, tH * rows / sugList.size());
            int thumbY = tTop + (maxScroll == 0 ? 0 : (tH - thumbH) * sugScroll / maxScroll);
            g.fill(tx, thumbY, tx + 2, thumbY + thumbH, 0xFF8080A0);
        }
    }

    private String clip(String s, int width) {
        if (BcdFont.get().width(s) <= width) {
            return s;
        }
        String ell = "..";
        int w = width - BcdFont.get().width(ell);
        // 宽度连省略号都塞不下时什么都不画，否则保留字符数会算成负数，截取抛异常
        if (w < 4) {
            return "";
        }
        int i = s.length();
        while (i > 1 && BcdFont.get().width(s.substring(0, i)) > w) {
            i--;
        }
        return s.substring(0, Math.max(1, i)) + ell;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(BcdChatScreen.restore(parent));
    }
}
