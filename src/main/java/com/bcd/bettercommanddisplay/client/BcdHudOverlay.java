package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class BcdHudOverlay {
    public record RowHit(int x1, int y1, int x2, int y2, String key, String value) {
    }

    public static final class HudState {
        public volatile List<RowHit> hits = List.of();
        public volatile int[] bounds = null;
    }

    public static final HudState STATE = new HudState();
    // 聊天输入框整体上移量：腾出正下方一行给翻译条（输入框默认贴屏底，正下方物理不存在）
    public static final int INPUT_LIFT = 14;
    // 诊断日志：每次打开聊天只打一条渲染层挂载记录，避免刷屏
    private static boolean layerLogged = false;
    private static String lastBarInput = null;
    // 词库完整路径反查表（key 小写），快照引用变化时才重建
    private static List<LexiconEntry> lastSnap = null;
    private static final Map<String, LexiconEntry> BY_KEY = new HashMap<>();

    // 右键是否落在翻译条上（STATE.bounds 为翻译条当前矩形）
    public static boolean translateBarHit(double mx, double my) {
        int[] b = STATE.bounds;
        return b != null && mx >= b[0] && mx <= b[2] && my >= b[1] && my <= b[3];
    }

    // 由 ChatScreenMixin 在原版聊天界面渲染完成后调用：
    // HUD 层渲染会被聊天界面的背景与输入框盖住，必须画在聊天界面这一层之上
    public static void renderChatLayer(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof ChatScreen chat)) {
            STATE.bounds = null;
            return;
        }
        int screenWidth = g.guiWidth();
        int screenHeight = g.guiHeight();

        double mx = mc.mouseHandler.xpos() * screenWidth / Math.max(1, mc.getWindow().getScreenWidth());
        double my = mc.mouseHandler.ypos() * screenHeight / Math.max(1, mc.getWindow().getScreenHeight());
        // 选区拖拽要轮询物理按键；开关关掉时清掉残留选区
        if (BcdConfig.DRAG_SELECT_COPY.get()) {
            BcdChatSelection.pollDrag(mc.gui.getChat(), isLeftDown(), mx, my);
        } else if (BcdChatSelection.hasSelection()) {
            BcdChatSelection.clear();
        }

        EditBox box = ((ChatScreenAccessor) chat).bcd$input();
        // 每帧校正输入框位置：其它聊天模组或界面重建会把它放回屏底，init 里改一次会被覆盖。
        // 只处理贴着原版位置的情况，已被别的模组移上去的不动；开关关掉时放回 height-12
        int vanillaY = screenHeight - 12;
        int liftedY = vanillaY - INPUT_LIFT;
        // ChatPlus/Harmonize 等聊天改版模组可能自己管输入框位置，检测到就不挪，避免打架
        boolean chatUiReplaced = BcdCompat.isChatUiReplaced();
        if (box != null && !chatUiReplaced) {
            if (BcdConfig.INPUT_LIFT.get()) {
                // 只把仍停在原版位置的输入框提上来，已被别的模组移上去的不动
                if (box.getY() >= vanillaY) {
                    box.setY(liftedY);
                }
            } else if (box.getY() == liftedY) {
                // 只放回本模组自己提上去的那个位置，别把第三方模组挪过的输入框吸回屏底
                box.setY(vanillaY);
            }
        }
        if (box == null) {
            STATE.bounds = null;
        }
        if (box != null && !layerLogged) {
            layerLogged = true;
            BetterCommandDisplay.LOGGER.info("[BCD] 聊天渲染层已挂载：输入框 Y={}（屏高 {}），翻译条开关 {}",
                    box.getY(), screenHeight, BcdConfig.ENABLE_HINTS.get());
        }
        String value = box == null ? "" : box.getValue().trim();
        // 翻译条那条位置的底色先铺满（不管有没有译文）：输入框被上移后，正下方这条空带
        // 在没有内容时会露出世界画面，把输入栏和屏幕下沿切断
        if (box != null) {
            drawBarBackdrop(g, box, screenWidth, screenHeight);
        }
        // 单行翻译条：输入指令时把当前指令实时翻译成"释义 + 参数原文"，画在输入框正下方
        if (box != null && BcdConfig.ENABLE_HINTS.get() && value.startsWith("/")) {
            drawTranslateBar(g, BcdFont.get(), box, value, screenWidth, screenHeight);
        } else {
            STATE.bounds = null;
        }

        int unread = BcdErrorPanel.unreadCount();
        if (unread > 0) {
            Font f = BcdFont.get();
            String tip = BcdTextCache.get("hud.bcd.unread_errors", unread);
            g.fill(screenWidth - f.width(tip) - 8, screenHeight - 60, screenWidth - 4, screenHeight - 48, 0xA0502020);
            g.drawString(f, tip, screenWidth - f.width(tip) - 6, screenHeight - 58, 0xFF9060, false);
        }

        // NBT 结构面板先绘制（层级在浮动框之下，点击优先级与渲染一致）
        if (BcdConfig.ENABLE_NBT_PANEL.get()) {
            BcdNbtPanel.render(g, screenWidth, screenHeight);
        }
        // 搜索 / 报错浮动框浮在所有层之上
        BcdFloatPanels.render(g, screenWidth, screenHeight);
    }

    // 单行实时翻译条："/tp @s 100" → "传送到 @s 100"。匹配按空格从整句往短找，
    // 命中最长的词库完整路径后，剩余词作为参数原文原样显示。
    // 位置优先画输入框正下方（输入框已被上移）；下方放不下时回落上方并避让原版建议/报错条
    // 解析结果做缓存：切词、词库长路径匹配、参数反查都是纯 CPU，输入与词库版本没变就复用
    private static String barModelKey = null;
    private static String barFirstWord = "";
    private static LexiconEntry barEntry = null;
    // 译文按「分段」保存：每段自带颜色，内容 ID / 选择器 / NBT 各有各的色，
    // 主题色只用于模板里的中文字面段（THEME 占位，渲染时替换）
    private static List<BcdBarText.Seg> barSegs = List.of();
    private static List<Integer> barSegWs = List.of();
    private static String barValueText = "";
    private static boolean barUntranslated = true;
    // 原文指令与连接线：展示"原文 ─ 译文"对照
    private static String barKeyText = "";
    private static int barKeyW = 0;
    // 文字宽度随输入/词库变化：只在重建模型时测一次，渲染帧直接用缓存值，
    // 避免安卓/低配机器上每帧对整条翻译 + 每个参数各跑一次 font.width
    private static int barValueW = 0;

    // 翻译条背景：默认直接取原版聊天输入栏的背景色（含玩家设置的背景不透明度），
    // 两条栏才能看起来是一整条；关闭 barMatchInput 时才用旧的自定义 hudAlpha
    private static int barBgColor() {
        try {
            if (BcdConfig.BAR_MATCH_INPUT.get()) {
                return Minecraft.getInstance().options.getBackgroundColor(0x80000000);
            }
        } catch (Throwable ignored) {
            // 配置未就绪时退回旧透明度
        }
        return BcdConfig.HUD_ALPHA.get() << 24;
    }

    private static void drawTranslateBar(GuiGraphics g, Font font, EditBox box, String value,
                                         int screenWidth, int screenHeight) {
        // 语言切换会改变"未翻译"占位文案，也计入缓存键
        String key = value + '|' + LexiconManager.version() + '|' + BcdTextCache.lang();
        if (!key.equals(barModelKey)) {
            barModelKey = key;
            buildBarModel(value);
        }
        LexiconEntry entry = barEntry;
        String copyLabel = BcdTextCache.get("hud.bcd.copy");
        int copyW = font.width(copyLabel) + 8;
        int barRight = screenWidth - 2;
        int copyX = barRight - copyW + 2;
        if (entry == null) {
            int top0 = barTop(box, screenHeight);
            // 整行铺满 + 向上补 2px：与原版输入栏拼成一条连续背景，不再留下黑色空块
            int bgTop = Math.max(0, top0 - 2);
            int bgBottom = Math.min(screenHeight - 2, top0 + 12);
            g.fill(2, bgTop, barRight, bgBottom, barBgColor());
            int x0 = box.getX() + 4;
            if (value.equals("/")) {
                // 只敲了一个斜杠时还不知道要输入哪条指令：只给提示，不画"未翻译"标记
                drawClipped(g, font, BcdTextCache.get("hud.bcd.input_hint"), x0, top0 + 2,
                        copyX - 6 - x0, 0x808080);
            } else {
                // 词库没有这条指令也照常显示原文；未翻译标记贴在「复制」左边
                String mark = untranslatedText();
                int markW = font.width(mark);
                int markX = copyX - 6 - markW;
                drawClipped(g, font, value, x0, top0 + 2, markX - 4 - x0, 0xA0A0A0);
                if (markX > x0) {
                    g.drawString(font, mark, markX, top0 + 2, 0x606060, false);
                }
                String missSig = "∅|" + barFirstWord;
                if (!missSig.equals(lastBarInput)) {
                    lastBarInput = missSig;
                    BetterCommandDisplay.LOGGER.info("[BCD] 翻译条（未命中词库）：{} 画于 y={}（输入框 y={}，屏高 {}）",
                            barFirstWord, top0, box.getY(), screenHeight);
                }
            }
            if (copyX > x0 + 8) {
                g.drawString(font, copyLabel, copyX, top0 + 2, 0x80C8FF, false);
            }
            STATE.bounds = new int[]{2, bgTop, barRight, bgBottom};
            return;
        }
        String valueText = barValueText;
        int top = barTop(box, screenHeight);
        int bgTop = Math.max(0, top - 2);
        int bgBottom = Math.min(screenHeight - 2, top + 12);
        g.fill(2, bgTop, barRight, bgBottom, barBgColor());
        // 文字起点与输入框内文字对齐（原版 EditBox 内边距为 4）；
        // 竖向连接线贴在这条起点上占 2px，文字整体右移 3px，不压线也不贴脸
        int anchorX = box.getX() + 4;
        int x = anchorX + 3;
        int avail = copyX - 6 - x;
        // 原文 / 译文：窄屏或原文太长时自动退回只显示译文，避免把译文挤没
        boolean showOriginal = BcdConfig.BAR_SHOW_ORIGINAL.get() && !barKeyText.isEmpty();
        int keyW = barKeyW;
        int gap = 12;
        if (showOriginal) {
            int maxKey = Math.max(0, avail / 3);
            if (keyW > maxKey) {
                keyW = maxKey;
            }
            if (keyW <= 0 || avail < keyW + gap + barValueW + 10) {
                showOriginal = false;
            }
        }
        // 诊断日志只在匹配到的指令变化时记一条：逐键输入都记会刷爆 latest.log
        String barSig = barFirstWord + "|" + entry.key();
        if (!barSig.equals(lastBarInput)) {
            lastBarInput = barSig;
            BetterCommandDisplay.LOGGER.info("[BCD] 翻译条：{} -> {}，画于 y={}（输入框 y={}，屏高 {}）",
                    entry.key(), BcdLog.masked(valueText), top, box.getY(), screenHeight);
        }

        // 译文颜色与连线右端共用同一个值，保证线色和文字颜色完全对应
        int valueRgb = barUntranslated ? 0x606060 : parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060);
        // 原文 → 译文的竖向连接线：从上一行原文的字符下方竖直拉进译文行，
        // 用竖线表达「上原文、下译文」的对应关系（水平细线在低分辨率下像一撇，已去掉）
        drawRowLink(g, anchorX, box, top, valueRgb);
        if (showOriginal) {
            // 原文灰色；与译文之间只留空隙，不再画水平线
            drawClipped(g, font, barKeyText, x, top + 2, keyW, 0x8FA79A);
            x += keyW + gap;
        }
        // 长释义按可用宽度截断：不裁会压住右侧「复制」并画出屏幕。
        // 逐段绘制：主题色段（模板里的中文）取释义色，其余段（原文词、NBT）保留各自颜色
        int right = copyX - 4;
        int px = x;
        List<BcdBarText.Seg> segs = barSegs;
        for (int i = 0; i < segs.size() && px < right; i++) {
            BcdBarText.Seg seg = segs.get(i);
            int color = seg.color() == BcdBarText.THEME ? valueRgb : seg.color();
            drawClipped(g, font, seg.text(), px, top + 2, right - px, color);
            px += i < barSegWs.size() ? barSegWs.get(i) : 0;
        }
        // 右侧「复制」：整条翻译条左键可点，安卓触屏同样可用
        if (copyX > box.getX() + 12) {
            g.drawString(font, copyLabel, copyX, top + 2, 0x80C8FF, false);
        }
        STATE.bounds = new int[]{2, bgTop, barRight, bgBottom};
    }

    // 翻译条位置的纯底色：输入框被上移后，原版底栏下沿正好落在「输入框 y + 10」
    // （ChatScreenMixin 的抬升算法：上沿 y-2、下沿 y+10），从这里铺到屏幕底边既不重叠也不留缝；
    // 输入框还停在原版位置时算出的区域是空的，什么也不画。
    // 只在开启「输入框上移」时铺：关掉时输入栏是原版贴屏底的布局，不该被本模组额外改色
    private static void drawBarBackdrop(GuiGraphics g, EditBox box, int screenWidth, int screenHeight) {
        if (!BcdConfig.INPUT_LIFT.get()) {
            return;
        }
        int top = box.getY() + 10;
        int bottom = screenHeight - 2;
        if (top >= bottom) {
            return;
        }
        g.fill(2, top, screenWidth - 2, bottom, barBgColor());
    }

    // 按空格切词，但括号/引号里的空格不切：NBT 名称里常带空格（'{"text":"二 向 箔"}'），
    // 直接 split 会把一段 NBT 拆成好几个 token，翻译与语义模板的占位都会错位
    private static List<String> splitTopLevel(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == '\\' && i + 1 < s.length()) {
                    cur.append(s.charAt(++i));
                } else if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                cur.append(c);
                continue;
            }
            if (c == '{' || c == '[') {
                depth++;
            } else if ((c == '}' || c == ']') && depth > 0) {
                depth--;
            }
            if (c == ' ' && depth == 0) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                continue;
            }
            cur.append(c);
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    // 按当前输入重建翻译条缓存：从整句往短找最长词库路径，剩余词逐个反查中文名
    private static void buildBarModel(String value) {
        List<String> words = splitTopLevel(value);
        if (words.isEmpty()) {
            words = List.of(value);
        }
        barFirstWord = words.get(0);
        barEntry = null;
        int hitLen = 0;
        // 逐词递增拼前缀：旧版对每个长度都 String.join 一遍，长指令是 O(n²) 字符串分配，
        // 安卓输入法逐键触发时最明显
        String[] prefixes = new String[words.size() + 1];
        prefixes[0] = "";
        for (int i = 1; i <= words.size(); i++) {
            prefixes[i] = i == 1 ? words.get(0) : prefixes[i - 1] + ' ' + words.get(i - 1);
        }
        for (int n = words.size(); n >= 1; n--) {
            LexiconEntry e = index().get(prefixes[n].toLowerCase(Locale.ROOT));
            if (e != null) {
                barEntry = e;
                hitLen = n;
                break;
            }
        }
        if (barEntry == null) {
            barSegs = List.of();
            barSegWs = List.of();
            barValueText = "";
            barKeyText = "";
            barKeyW = 0;
            barUntranslated = true;
            barValueW = 0;
            return;
        }
        barKeyText = barEntry.key();
        // 每个参数是一组分段：内容 ID 译成中文、在线玩家名用金色，
        // 物品/实体后面跟着的 NBT 内容继续拆成「键名 + 译名 + 值」的彩色小段
        List<List<BcdBarText.Seg>> params = new ArrayList<>();
        for (int i = hitLen; i < words.size(); i++) {
            String token = words.get(i);
            List<BcdBarText.Seg> segs = contentSegs(token);
            if (segs != null) {
                params.add(segs);
            } else if (isOnlinePlayer(token)) {
                params.add(List.of(new BcdBarText.Seg(token, 0xFFD080)));
            } else {
                params.add(List.of(new BcdBarText.Seg(token, 0xA0A0A0)));
            }
        }
        // 语义模板：/tp A B → "传送 A 到 B"。命中模板时把参数分段按占位符顺序拼进模板；
        // 未命中模板（或参数个数对不上）则走"释义 + 参数原文"
        List<BcdBarText.Seg> segs = BcdSemantic.render(barEntry.key(), params);
        if (segs != null) {
            barUntranslated = false;
        } else {
            barUntranslated = barEntry.value().isBlank();
            String head = barUntranslated
                    ? Component.translatable("hud.bcd.untranslated").getString() : barEntry.value();
            segs = new ArrayList<>(params.size() * 2 + 1);
            segs.add(new BcdBarText.Seg(head, BcdBarText.THEME));
            for (List<BcdBarText.Seg> p : params) {
                // 参数之间留一个空格，和旧版 3px 间隔等效（空格由 drawString 绘制，不占额外颜色）
                segs.add(new BcdBarText.Seg(" ", 0));
                segs.addAll(p);
            }
        }
        barSegs = segs;
        barValueText = BcdBarText.plain(segs);
        // 宽度只在重建时测一次：渲染帧是热路径，型号弱的安卓机对 font.width 很敏感
        Font font = BcdFont.get();
        barKeyW = font == null ? 0 : font.width(barKeyText);
        List<Integer> widths = new ArrayList<>(segs.size());
        int total = 0;
        for (BcdBarText.Seg seg : segs) {
            int w = font == null ? 0 : font.width(seg.text());
            widths.add(w);
            total += w;
        }
        barSegWs = widths;
        barValueW = total;
    }

    // 原文 → 译文的竖向连接线：贴在译文行左沿，从上方输入框那一行（原文）的字符下方
    // 竖直拉下来，颜色由原文灰渐变到译文色；竖线比水平短横更能表达"上下对应"
    private static void drawRowLink(GuiGraphics g, int x, EditBox box, int barTopY, int valueRgb) {
        int y1 = box.getY() + box.getHeight() - 1;
        int y2 = barTopY + 7;
        int len = y2 - y1;
        if (len <= 0) {
            return;
        }
        for (int i = 0; i < len; i++) {
            float t = len == 1 ? 1f : (float) i / (len - 1);
            int r = Math.round(((0x8FA79A >> 16) & 0xFF) * (1 - t) + ((valueRgb >> 16) & 0xFF) * t);
            int gr = Math.round(((0x8FA79A >> 8) & 0xFF) * (1 - t) + ((valueRgb >> 8) & 0xFF) * t);
            int b = Math.round((0x8FA79A & 0xFF) * (1 - t) + (valueRgb & 0xFF) * t);
            g.fill(x, y1 + i, x + 2, y1 + i + 1, (0xB0 << 24) | (r << 16) | (gr << 8) | b);
        }
    }

    // 词条 key 是否像内容 ID：逐字符判断，避免每次输入都编译正则（安卓输入法逐键调用）
    private static boolean idLike(String s) {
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

    // 内容 ID → 词库中文名：命中且已有释义才返回，否则 null（调用方保留原文）
    private static String idCn(String id) {
        if (id.isEmpty() || !idLike(id)) {
            return null;
        }
        Map<String, LexiconEntry> idx = index();
        String lower = id.toLowerCase(Locale.ROOT);
        LexiconEntry e = idx.get(lower);
        if (e == null && !lower.contains(":")) {
            e = idx.get("minecraft:" + lower);
        }
        return e == null || e.value().isBlank() ? null : e.value();
    }

    // 参数内容词反查词库中文名：命中且已有释义才替换，否则返回 null（调用方保留原文）
    private static String contentName(String token) {
        if (token.isEmpty()) {
            return null;
        }
        // 选择器本身就是内容词：@a / @p / @r / @s / @e 及方括号里的 type= 实体 ID
        if (token.charAt(0) == '@') {
            return selectorName(token);
        }
        if (token.charAt(0) == '~' || token.charAt(0) == '^') {
            return null;
        }
        String t = token;
        int brace = t.indexOf('{');
        if (brace > 0) {
            t = t.substring(0, brace);
        }
        return idCn(t);
    }

    // 参数 token → 彩色分段：内容词译成中文、后面跟的 NBT 拆成「显示:{名称「…」}」这类可读片段。
    // 返回 null 表示这个 token 没有任何可译内容（纯数字、坐标等），调用方按原文灰显示
    private static List<BcdBarText.Seg> contentSegs(String token) {
        if (token.isEmpty()) {
            return null;
        }
        if (token.charAt(0) == '@') {
            String cn = selectorName(token);
            return cn == null ? null : List.of(new BcdBarText.Seg(cn, 0x80C8FF));
        }
        if (token.charAt(0) == '~' || token.charAt(0) == '^') {
            return null;
        }
        int brace = token.indexOf('{');
        String head = brace >= 0 ? token.substring(0, brace) : token;
        if (head.isEmpty() || !idLike(head)) {
            return null;
        }
        int close = token.lastIndexOf('}');
        boolean hasNbt = brace >= 0 && close >= brace;
        String cn = idCn(head);
        if (cn == null && !hasNbt) {
            return null;
        }
        List<BcdBarText.Seg> segs = new ArrayList<>(4);
        segs.add(new BcdBarText.Seg(cn == null ? head : cn, cn == null ? 0xA0A0A0 : 0x80C8FF));
        if (hasNbt) {
            // NBT 紧跟在物品/实体 ID 后面，整段交给 BcdBarText 拆成彩色小片段
            segs.addAll(BcdBarText.snbt(token.substring(brace, close + 1)));
        }
        return segs;
    }

    // 选择器参数名中文映射：方括号内的 type= / name= 等前缀翻译成中文，值按内容词反查
    private static final Map<String, String> SELECTOR_ARGS = Map.of(
            "type", "类型",
            "name", "名称",
            "tag", "标签",
            "gamemode", "游戏模式",
            "sort", "排序",
            "limit", "数量",
            "distance", "距离",
            "level", "等级",
            "x_rotation", "俯仰角",
            "y_rotation", "偏航角"
    );

    // 选择器中文名：五个基础选择器固定译名，方括号参数原样保留，仅 type= 的实体 ID 走词库反查
    private static String selectorName(String token) {
        int bracket = token.indexOf('[');
        String head = (bracket > 0 ? token.substring(0, bracket) : token).toLowerCase(Locale.ROOT);
        String label = switch (head) {
            case "@a" -> "所有玩家";
            case "@p" -> "最近的玩家";
            case "@r" -> "随机玩家";
            case "@s" -> "自己";
            case "@e" -> "所有实体";
            default -> null;
        };
        if (label == null) {
            return null;
        }
        if (bracket < 0 || !token.endsWith("]")) {
            return label;
        }
        StringBuilder sb = new StringBuilder(label).append('[');
        String inside = token.substring(bracket + 1, token.length() - 1);
        String[] parts = inside.split(",");
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            String part = parts[i].trim();
            int eq = part.indexOf('=');
            if (eq > 0) {
                String arg = part.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                String val = part.substring(eq + 1).trim();
                String cn = SELECTOR_ARGS.get(arg);
                if (cn != null) {
                    // type 的值走内容词反查（实体/物品名），其它参数值保留原文
                    String valCn = "type".equals(arg) ? contentName(val) : null;
                    sb.append(cn).append('=').append(valCn == null ? val : valCn);
                } else {
                    sb.append(part);
                }
            } else {
                sb.append(part);
            }
        }
        return sb.append(']').toString();
    }


    // 翻译条纵向位置：输入框下方放得下就画正下方（上方全留给原版建议与报错条）；
    // 放不下才回落上方并避让建议列表/实时报错条
    private static int barTop(EditBox box, int screenHeight) {
        int inputY = box.getY();
        // 紧贴输入框下沿，不留 1px 空隙；背景会再向上补 2px 盖住底栏与输入框之间的缝
        if (inputY + box.getHeight() + 12 <= screenHeight) {
            return inputY + box.getHeight();
        }
        Rect2i sug = BcdVanillaSuggestions.current();
        int bottom = sug != null ? sug.getY() - 1 : inputY - 3;
        if (BcdErrorPanel.hasLive()) {
            bottom -= 12;
        }
        int top = bottom - 12;
        return top < 2 ? 2 : top;
    }

    private static String untranslatedText() {
        return BcdTextCache.get("hud.bcd.untranslated");
    }

    // 在线玩家名判定（翻译条参数高亮）：名字表 2 秒缓存一次，玩家进退自动反映
    private static long playersCacheAt = 0;
    private static java.util.Set<String> onlinePlayers = java.util.Set.of();

    private static boolean isOnlinePlayer(String token) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.connection == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - playersCacheAt > 2000) {
            playersCacheAt = now;
            java.util.Set<String> names = new java.util.HashSet<>();
            for (net.minecraft.client.multiplayer.PlayerInfo p : mc.player.connection.getOnlinePlayers()) {
                names.add(p.getProfile().getName().toLowerCase(Locale.ROOT));
            }
            onlinePlayers = names;
        }
        return onlinePlayers.contains(token.toLowerCase(Locale.ROOT));
    }

    // 关闭聊天时重置诊断日志标记：下次打开聊天重新记录一次挂载信息
    public static void resetLayerLog() {
        layerLogged = false;
        lastBarInput = null;
    }

    private static Map<String, LexiconEntry> index() {
        List<LexiconEntry> snap = LexiconManager.snapshot();
        if (snap != lastSnap) {
            lastSnap = snap;
            BY_KEY.clear();
            for (LexiconEntry e : snap) {
                BY_KEY.putIfAbsent(LexiconManager.keyLower(e), e);
            }
        }
        return BY_KEY;
    }

    // 聊天界面打开时原版 MouseHandler.isLeftPressed 恒为 false（只在无界面时更新），
    // 拖拽判定必须读 GLFW 物理按键状态
    public static boolean isLeftDown() {
        return org.lwjgl.glfw.GLFW.glfwGetMouseButton(
                Minecraft.getInstance().getWindow().getWindow(),
                org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
    }

    // 颜色解析缓存：渲染帧里每帧都会取主题色/释义色，避免重复走字符串校验
    private static final Map<String, Integer> HEX_CACHE = new HashMap<>();

    public static int parseHex(String hex, int fallback) {
        if (hex == null) {
            return fallback;
        }
        Integer cached = HEX_CACHE.get(hex);
        if (cached != null) {
            return cached;
        }
        int result = fallback;
        try {
            String s = hex.trim();
            if (s.startsWith("#")) {
                s = s.substring(1);
            }
            // 6 位十六进制优先（与旧版正则等价），其次兼容旧版误存的十进制颜色串
            if (s.length() == 6 && allHex(s)) {
                result = Integer.parseInt(s, 16);
            } else if (!s.isEmpty() && s.length() <= 8 && allDigits(s)) {
                int v = Integer.parseInt(s);
                if (v >= 0 && v <= 0xFFFFFF) {
                    result = v;
                }
            }
        } catch (Exception ignored) {
        }
        if (HEX_CACHE.size() > 16) {
            HEX_CACHE.clear();
        }
        HEX_CACHE.put(hex, result);
        return result;
    }

    private static boolean allHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            boolean lower = c >= 'a' && c <= 'f';
            boolean upper = c >= 'A' && c <= 'F';
            if (!digit && !lower && !upper) {
                return false;
            }
        }
        return true;
    }

    private static boolean allDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    public static RowHit hitTest(double x, double y) {
        for (RowHit h : STATE.hits) {
            if (x >= h.x1() && x <= h.x2() && y >= h.y1() && y <= h.y2()) {
                return h;
            }
        }
        return null;
    }

    private static void drawClipped(GuiGraphics g, Font font, String text, int x, int y, int maxWidth, int color) {
        if (maxWidth <= 0) {
            return;
        }
        if (font.width(text) > maxWidth) {
            // 宽度小到连省略号都放不下时直接不画，否则 "..." 会溢出到相邻行
            int ellW = font.width("...");
            if (ellW > maxWidth) {
                return;
            }
            // 二分找最长可放下的前缀：逐字符拼接是 O(n²) 分配，长 NBT 参数会明显拖帧
            int limit = maxWidth - ellW;
            int lo = 0;
            int hi = text.length();
            while (lo < hi) {
                int mid = (lo + hi + 1) >> 1;
                if (font.width(text.substring(0, mid)) <= limit) {
                    lo = mid;
                } else {
                    hi = mid - 1;
                }
            }
            text = text.substring(0, lo) + "...";
        }
        g.drawString(font, text, x, y, color, false);
    }
}
