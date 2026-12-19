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
    public static final int INPUT_LIFT = 14;
    private static boolean layerLogged = false;
    private static String lastBarInput = null;
    private static List<LexiconEntry> lastSnap = null;
    private static final Map<String, LexiconEntry> BY_KEY = new HashMap<>();

    public static boolean translateBarHit(double mx, double my) {
        int[] b = STATE.bounds;
        return b != null && mx >= b[0] && mx <= b[2] && my >= b[1] && my <= b[3];
    }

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
        if (BcdConfig.DRAG_SELECT_COPY.get()) {
            BcdChatSelection.pollDrag(mc.gui.getChat(), isLeftDown(), mx, my);
        } else if (BcdChatSelection.hasSelection()) {
            BcdChatSelection.clear();
        }

        EditBox box = ((ChatScreenAccessor) chat).bcd$input();
        int vanillaY = screenHeight - 12;
        int liftedY = vanillaY - INPUT_LIFT;
        boolean chatUiReplaced = BcdCompat.isChatUiReplaced();
        if (box != null && !chatUiReplaced) {
            if (BcdConfig.INPUT_LIFT.get()) {
                if (box.getY() >= vanillaY) {
                    box.setY(liftedY);
                }
            } else if (box.getY() == liftedY) {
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
        if (box != null) {
            drawBarBackdrop(g, box, screenWidth, screenHeight);
        }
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

        if (BcdConfig.ENABLE_NBT_PANEL.get()) {
            BcdNbtPanel.render(g, screenWidth, screenHeight);
        }
        BcdFloatPanels.render(g, screenWidth, screenHeight);
    }

    private static String barModelKey = null;
    private static String barFirstWord = "";
    private static LexiconEntry barEntry = null;
    private static List<BcdBarText.Seg> barSegs = List.of();
    private static List<Integer> barSegWs = List.of();
    private static String barValueText = "";
    private static boolean barUntranslated = true;
    private static String barKeyText = "";
    private static int barKeyW = 0;
    private static int barValueW = 0;

    private static int barBgColor() {
        try {
            if (BcdConfig.BAR_MATCH_INPUT.get()) {
                return Minecraft.getInstance().options.getBackgroundColor(0x80000000);
            }
        } catch (Throwable ignored) {
        }
        return BcdConfig.HUD_ALPHA.get() << 24;
    }

    private static void drawTranslateBar(GuiGraphics g, Font font, EditBox box, String value,
                                         int screenWidth, int screenHeight) {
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
            int bgTop = Math.max(0, top0 - 2);
            int bgBottom = Math.min(screenHeight - 2, top0 + 12);
            g.fill(2, bgTop, barRight, bgBottom, barBgColor());
            int x0 = box.getX() + 4;
            if (value.equals("/")) {
                drawClipped(g, font, BcdTextCache.get("hud.bcd.input_hint"), x0, top0 + 2,
                        copyX - 6 - x0, 0x808080);
            } else {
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
        int anchorX = box.getX() + 4;
        int x = anchorX + 3;
        int avail = copyX - 6 - x;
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
        String barSig = barFirstWord + "|" + entry.key();
        if (!barSig.equals(lastBarInput)) {
            lastBarInput = barSig;
            BetterCommandDisplay.LOGGER.info("[BCD] 翻译条：{} -> {}，画于 y={}（输入框 y={}，屏高 {}）",
                    entry.key(), BcdLog.masked(valueText), top, box.getY(), screenHeight);
        }

        int valueRgb = barUntranslated ? 0x606060 : parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060);
        drawRowLink(g, anchorX, box, top, valueRgb);
        if (showOriginal) {
            drawClipped(g, font, barKeyText, x, top + 2, keyW, 0x8FA79A);
            x += keyW + gap;
        }
        int right = copyX - 4;
        int px = x;
        List<BcdBarText.Seg> segs = barSegs;
        for (int i = 0; i < segs.size() && px < right; i++) {
            BcdBarText.Seg seg = segs.get(i);
            int color = seg.color() == BcdBarText.THEME ? valueRgb : seg.color();
            drawClipped(g, font, seg.text(), px, top + 2, right - px, color);
            px += i < barSegWs.size() ? barSegWs.get(i) : 0;
        }
        if (copyX > box.getX() + 12) {
            g.drawString(font, copyLabel, copyX, top + 2, 0x80C8FF, false);
        }
        STATE.bounds = new int[]{2, bgTop, barRight, bgBottom};
    }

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

    private static void buildBarModel(String value) {
        List<String> words = splitTopLevel(value);
        if (words.isEmpty()) {
            words = List.of(value);
        }
        barFirstWord = words.get(0);
        barEntry = null;
        int hitLen = 0;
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
                segs.add(new BcdBarText.Seg(" ", 0));
                segs.addAll(p);
            }
        }
        barSegs = segs;
        barValueText = BcdBarText.plain(segs);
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

    private static String contentName(String token) {
        if (token.isEmpty()) {
            return null;
        }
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
            segs.addAll(BcdBarText.snbt(token.substring(brace, close + 1)));
        }
        return segs;
    }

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

    private static int barTop(EditBox box, int screenHeight) {
        int inputY = box.getY();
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

    public static boolean isLeftDown() {
        return org.lwjgl.glfw.GLFW.glfwGetMouseButton(
                Minecraft.getInstance().getWindow().getWindow(),
                org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
    }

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
            int ellW = font.width("...");
            if (ellW > maxWidth) {
                return;
            }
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
