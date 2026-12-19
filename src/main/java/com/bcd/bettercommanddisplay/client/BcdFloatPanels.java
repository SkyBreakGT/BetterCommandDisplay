package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.suggest.BcdSearchWeights;
import com.bcd.bettercommanddisplay.suggest.BcdSmartSearch;
import com.bcd.bettercommanddisplay.suggest.BcdSuggestionEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class BcdFloatPanels {
    private static final int W = 240;
    private static final int HEAD = 14;
    private static final int FILTER_H = 12;
    private static final int CAT_H = 12;
    private static final int ROW = 10;
    private static final int VISIBLE = 10;
    private static final int SEARCH_H = HEAD + FILTER_H + CAT_H + VISIBLE * ROW + 3;

    private static boolean searchOpen = true;
    private static float searchProg = 0f;
    private static long lastFrameMs = 0;
    private static float frameDt = 0f;
    private static final float OPEN_MS = 140f;
    private static final float CLOSE_MS = 110f;
    private static int searchX = -1, searchY = -1;
    private static int searchOffX, searchOffY;
    private static boolean searchDrag = false;
    private static int searchScroll = 0;
    private static String lastQuery = null;
    private static String filter = "";
    private static boolean filterFocused = false;
    private static int catTypeIdx = 0;
    private static int catModIdx = 0;
    private static int catDrop = 0;
    private static List<LexiconEntry> lastSnap = null;
    private static final Map<LexiconEntry, String> OWNERS = new java.util.IdentityHashMap<>();
    private static long lastEntryClick = 0;
    private static String lastEntryKey = null;
    private static String lastSearchSig = null;
    private static List<LexiconEntry> lastSearchResult = List.of();
    private static String pendingHoverTip = null;

    private static boolean errorOpen = true;
    private static float errorProg = 0f;
    private static int errorX = -1, errorY = -1;
    private static int errorOffX, errorOffY;
    private static boolean errorDrag = false;
    private static int errorScroll = 0;
    private static List<int[]> errorRowHits = List.of();

    private BcdFloatPanels() {
    }

    public static void onChatOpen() {
        searchOpen = BcdConfig.ENABLE_SEARCH_PANEL.get();
        errorOpen = BcdConfig.ENABLE_ERROR_PANEL.get();
        filterFocused = false;
        lastFrameMs = 0;
    }

    public static void onNewError() {
        if (!BcdConfig.ENABLE_ERROR_PANEL.get()) {
            return;
        }
        if (!errorOpen) {
            errorOpen = true;
            BetterCommandDisplay.LOGGER.info("[BCD] 新报错自动弹出报错浮动框");
        }
    }

    public static void onChatClosed() {
        filterFocused = false;
    }

    public static void syncPanelSwitches() {
        if (!BcdConfig.ENABLE_SEARCH_PANEL.get()) {
            searchOpen = false;
            filterFocused = false;
            catDrop = 0;
        } else {
            searchOpen = true;
        }
        errorOpen = BcdConfig.ENABLE_ERROR_PANEL.get();
        searchX = -1;
        errorX = -1;
    }

    public static void toggleSearch() {
        if (!BcdConfig.ENABLE_SEARCH_PANEL.get()) {
            persist(BcdConfig.ENABLE_SEARCH_PANEL, true);
            searchOpen = true;
            focusFilterInChat();
            BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框已从配置隐藏状态恢复显示");
            BcdApi.fireSearchPanel(true);
            return;
        }
        searchOpen = !searchOpen;
        if (!searchOpen) {
            filterFocused = false;
            catDrop = 0;
            persist(BcdConfig.ENABLE_SEARCH_PANEL, false);
        } else {
            persist(BcdConfig.ENABLE_SEARCH_PANEL, true);
            focusFilterInChat();
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 切换搜索浮动框：{}", searchOpen ? "显示" : "隐藏");
        BcdApi.fireSearchPanel(searchOpen);
    }

    private static void focusFilterInChat() {
        if (Minecraft.getInstance().screen instanceof ChatScreen) {
            filterFocused = true;
        }
    }

    public static void closeSearch() {
        if (searchOpen) {
            searchOpen = false;
            filterFocused = false;
            catDrop = 0;
            BcdApi.fireSearchPanel(false);
        }
    }

    private static void persist(net.minecraftforge.common.ForgeConfigSpec.BooleanValue value, boolean v) {
        try {
            value.set(v);
            BcdConfig.SPEC.save();
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 浮动框配置持久化失败：{}", t.toString());
        }
    }

    public static void toggleError() {
        if (!BcdConfig.ENABLE_ERROR_PANEL.get()) {
            persist(BcdConfig.ENABLE_ERROR_PANEL, true);
            errorOpen = true;
            BetterCommandDisplay.LOGGER.info("[BCD] 报错浮动框已从配置隐藏状态恢复显示");
            return;
        }
        errorOpen = !errorOpen;
        if (!errorOpen) {
            persist(BcdConfig.ENABLE_ERROR_PANEL, false);
        } else {
            persist(BcdConfig.ENABLE_ERROR_PANEL, true);
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 切换报错浮动框：{}", errorOpen ? "显示" : "隐藏");
    }

    private static void closeByButton(boolean search) {
        if (search) {
            persist(BcdConfig.ENABLE_SEARCH_PANEL, false);
            searchOpen = false;
            filterFocused = false;
            catDrop = 0;
            BcdApi.fireSearchPanel(false);
            BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框已关闭并在配置中隐藏（Alt+B 恢复）");
        } else {
            persist(BcdConfig.ENABLE_ERROR_PANEL, false);
            errorOpen = false;
            BcdErrorPanel.markRead();
            BetterCommandDisplay.LOGGER.info("[BCD] 报错浮动框已关闭并在配置中隐藏（Alt+G 恢复）");
        }
    }

    private static float advance(float prog, boolean open) {
        if (!BcdConfig.PANEL_ANIMATION.get() || BcdPerf.lowEnd() || BcdCompat.useRenderSafeMode()) {
            return open ? 1f : 0f;
        }
        float step = frameDt / (open ? OPEN_MS : CLOSE_MS);
        return open ? Math.min(1f, prog + step) : Math.max(0f, prog - step);
    }

    private static float ease(float t) {
        return t * t * (3f - 2f * t);
    }

    private static int fade(int argb, float t) {
        int a = (argb >>> 24) & 0xFF;
        if (a == 0) {
            a = 255;
        }
        return (((int) (a * t)) << 24) | (argb & 0xFFFFFF);
    }

    private static int theme() {
        return BcdHudOverlay.parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060);
    }

    private static int bgTint() {
        return BcdHudOverlay.parseHex(BcdConfig.CONFIG_BG_COLOR.get(), 0x101014);
    }

    private static int themeShade(float brightness, int alpha) {
        int rgb = theme();
        int r = (int) (((rgb >> 16) & 0xFF) * brightness);
        int g = (int) (((rgb >> 8) & 0xFF) * brightness);
        int b = (int) ((rgb & 0xFF) * brightness);
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    public static void render(GuiGraphics g, int screenWidth, int screenHeight) {
        pendingHoverTip = null;
        long now = net.minecraft.Util.getMillis();
        frameDt = lastFrameMs == 0 ? 0f : Math.min(50f, (float) (now - lastFrameMs));
        lastFrameMs = now;
        searchProg = advance(searchProg, searchOpen && BcdConfig.ENABLE_SEARCH_PANEL.get());
        errorProg = advance(errorProg, errorOpen && BcdConfig.ENABLE_ERROR_PANEL.get());
        if (searchProg <= 0.01f && errorProg <= 0.01f) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Font font = BcdFont.get();
        double mx = mc.mouseHandler.xpos() * screenWidth / Math.max(1, mc.getWindow().getScreenWidth());
        double my = mc.mouseHandler.ypos() * screenHeight / Math.max(1, mc.getWindow().getScreenHeight());
        boolean left = BcdHudOverlay.isLeftDown();

        if (searchX < 0) {
            searchX = Math.max(2, screenWidth - W - 8);
            searchY = 16;
        }
        if (errorX < 0) {
            errorX = Math.max(2, screenWidth - W - 8);
            errorY = searchOpen ? 16 + SEARCH_H + 6 : 16;
        }
        searchX = clamp(searchX, 2, Math.max(2, screenWidth - W - 2));
        searchY = clamp(searchY, 2, Math.max(2, screenHeight - searchPanelHeight() - 2));
        errorX = clamp(errorX, 2, Math.max(2, screenWidth - W - 2));
        errorY = clamp(errorY, 2, Math.max(2, screenHeight - errorPanelHeight() - 2));
        if (searchDrag) {
            if (left) {
                searchX = clamp((int) mx - searchOffX, 2, Math.max(2, screenWidth - W - 2));
                searchY = clamp((int) my - searchOffY, 2,
                        Math.max(2, screenHeight - searchPanelHeight() - 2));
            } else {
                searchDrag = false;
            }
        }
        if (errorDrag) {
            if (left) {
                errorX = clamp((int) mx - errorOffX, 2, Math.max(2, screenWidth - W - 2));
                errorY = clamp((int) my - errorOffY, 2,
                        Math.max(2, screenHeight - errorPanelHeight() - 2));
            } else {
                errorDrag = false;
            }
        }

        if (searchProg > 0.01f) {
            searchY = clamp(searchY, 2, Math.max(2, screenHeight - searchPanelHeight() - 2));
            renderSearch(g, font, mc, mx, my, ease(searchProg));
        }
        if (errorProg > 0.01f) {
            errorY = clamp(errorY, 2, Math.max(2, screenHeight - errorPanelHeight() - 2));
            renderError(g, font, mc, mx, my, ease(errorProg));
        }
        if (pendingHoverTip != null) {
            g.renderTooltip(font, Component.literal(pendingHoverTip), (int) mx, (int) my);
        }
    }

    public static boolean isFilterFocused() {
        return filterFocused;
    }

    private static boolean searchActive() {
        return searchOpen && BcdConfig.ENABLE_SEARCH_PANEL.get() && searchProg >= 1f;
    }

    private static boolean errorActive() {
        return errorOpen && BcdConfig.ENABLE_ERROR_PANEL.get() && errorProg >= 1f;
    }

    private static int errorVisibleRows() {
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int available = screenH - Math.max(2, errorY) - HEAD - 6;
        return Math.max(1, Math.min(VISIBLE, available / ROW));
    }

    private static int errorPanelHeight() {
        return BcdErrorPanel.entries().isEmpty() ? HEAD + 13 : HEAD + errorVisibleRows() * ROW + 3;
    }

    private static int searchPanelHeight() {
        return searchList(effectiveQuery()).isEmpty() ? HEAD + FILTER_H + CAT_H + 13 : SEARCH_H;
    }

    public static boolean handleClick(double mx, double my, int button, EditBox input) {
        if (button != 0) {
            filterFocused = false;
            return false;
        }
        if (errorActive()) {
            if (my >= errorY && my <= errorY + HEAD && mx >= errorX && mx <= errorX + W) {
                if (mx >= errorX + W - 12) {
                    closeByButton(false);
                } else {
                    errorDrag = true;
                    errorOffX = (int) (mx - errorX);
                    errorOffY = (int) (my - errorY);
                    BetterCommandDisplay.LOGGER.debug("[BCD] 开始拖拽报错浮动框");
                }
                return true;
            }
            for (int[] rh : errorRowHits) {
                if (my >= rh[0] && my < rh[1] && mx >= errorX && mx <= errorX + W) {
                    List<BcdErrorPanel.ErrorEntry> entries = BcdErrorPanel.entries();
                    if (rh[2] >= 0 && rh[2] < entries.size()) {
                        BcdErrorPanel.ErrorEntry e = entries.get(rh[2]);
                        BcdChatSelection.clipboard(e.translated() + "\n----\n" + e.detail());
                        BetterCommandDisplay.LOGGER.info("[BCD] 复制报错条目：{} {}", e.time(), e.title());
                    }
                    return true;
                }
            }
            if (mx >= errorX && mx <= errorX + W && my >= errorY && my < errorY + errorPanelHeight()) {
                return true;
            }
        }
        if (searchActive()) {
            boolean inFilterRow = my >= searchY + HEAD && my < searchY + HEAD + FILTER_H
                    && mx >= searchX && mx <= searchX + W;
            if (!inFilterRow) {
                filterFocused = false;
            }
            if (my >= searchY && my <= searchY + HEAD && mx >= searchX && mx <= searchX + W) {
                if (mx >= searchX + W - 12) {
                    closeByButton(true);
                } else {
                    searchDrag = true;
                    searchOffX = (int) (mx - searchX);
                    searchOffY = (int) (my - searchY);
                    BetterCommandDisplay.LOGGER.debug("[BCD] 开始拖拽搜索浮动框");
                }
                return true;
            }

            if (my >= searchY + HEAD && my < searchY + HEAD + FILTER_H
                    && mx >= searchX && mx <= searchX + W) {
                filterFocused = true;
                input.setFocused(true);
                BetterCommandDisplay.LOGGER.debug("[BCD] 聚焦搜索浮动框过滤行");
                return true;
            }
            if (catDrop != 0) {
                int ddX = catDrop == 1 ? searchX : searchX + W / 2;
                int ddY = searchY + HEAD + FILTER_H + CAT_H;
                int optCount = catDrop == 1 ? BcdBrowserScreen.TYPES.length : catModList().size();
                boolean inDrop = mx >= ddX && mx <= ddX + W / 2
                        && my >= ddY && my < ddY + optCount * 10 + 2;
                if (inDrop) {
                    int idx = (int) (my - ddY - 1) / 10;
                    if (idx >= 0 && idx < optCount) {
                        if (catDrop == 1) {
                            catTypeIdx = idx;
                            BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框选定类型分类：{}",
                                    BcdBrowserScreen.typeName(BcdBrowserScreen.TYPES[idx]));
                        } else {
                            catModIdx = idx;
                            BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框选定词库分类：{}",
                                    BcdBrowserScreen.modName(catModList().get(idx)));
                        }
                        searchScroll = 0;
                    }
                }
                catDrop = 0;
                if (inDrop || (mx >= searchX && mx <= searchX + W
                        && my >= searchY && my <= searchY + searchPanelHeight())) {
                    return true;
                }
            }
            if (my >= searchY + HEAD + FILTER_H && my < searchY + HEAD + FILTER_H + CAT_H
                    && mx >= searchX && mx <= searchX + W) {
                catDrop = mx <= searchX + W / 2 ? (catDrop == 1 ? 0 : 1) : (catDrop == 2 ? 0 : 2);
                return true;
            }
            List<LexiconEntry> list = searchList(effectiveQuery());
            int rows = Math.min(VISIBLE, list.size());
            if (my >= searchY + HEAD + FILTER_H + CAT_H && my < searchY + HEAD + FILTER_H + CAT_H + rows * ROW
                    && mx >= searchX && mx <= searchX + W) {
                int row = (int) (my - searchY - HEAD - FILTER_H - CAT_H) / ROW + searchScroll;
                if (row >= 0 && row < list.size()) {
                    LexiconEntry e = list.get(row);
                    if (mx >= searchX + W - 16) {
                        boolean now = BcdFavorites.toggle(e.key());
                        BetterCommandDisplay.LOGGER.info("[BCD] 收藏切换：{} -> {}", e.key(), now ? "已收藏" : "取消收藏");
                        lastSearchSig = null;
                        return true;
                    }
                    BcdSearchWeights.record(e.key());
                    long now = net.minecraft.Util.getMillis();
                    boolean dbl = now - lastEntryClick < 350 && e.key().equals(lastEntryKey);
                    lastEntryClick = now;
                    lastEntryKey = e.key();
                    if (dbl && BcdConfig.DOUBLE_CLICK_EXECUTE.get()) {
                        if (BcdMacroExecutor.isMacroKey(e.key())) {
                            BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框双击执行宏：{}", e.key());
                            BcdMacroExecutor.executeByKey(e.key());
                            closeSearch();
                        } else if (e.key().startsWith("/") && !e.key().contains("<")
                                && Minecraft.getInstance().player != null) {
                            BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框双击执行：{}", e.key());
                            Minecraft.getInstance().player.connection.sendCommand(e.key().substring(1));
                            closeSearch();
                            Minecraft.getInstance().setScreen(null);
                        } else {
                            fillToken(input, e.key());
                            BcdChatSelection.clipboard(e.key());
                        }
                    } else {
                        fillToken(input, e.key());
                        BcdChatSelection.clipboard(e.key());
                        BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框填入并复制：{}", e.key());
                    }
                }
                return true;
            }
        }
        filterFocused = false;
        return false;
    }

    public static boolean blocksVanillaHoverNow() {
        Minecraft mc = Minecraft.getInstance();
        var win = mc.getWindow();
        double mx = mc.mouseHandler.xpos() * win.getGuiScaledWidth() / Math.max(1, win.getScreenWidth());
        double my = mc.mouseHandler.ypos() * win.getGuiScaledHeight() / Math.max(1, win.getScreenHeight());
        return blocksVanillaHover(mx, my);
    }

    public static boolean blocksVanillaHover(double mx, double my) {
        if (searchProg > 0.5f && mx >= searchX && mx <= searchX + W
                && my >= searchY && my <= searchY + searchPanelHeight()) {
            return true;
        }
        return errorProg > 0.5f && mx >= errorX && mx <= errorX + W
                && my >= errorY && my <= errorY + errorPanelHeight();
    }

    public static boolean handleScroll(double mx, double my, double delta) {
        if (errorActive() && mx >= errorX && mx <= errorX + W
                && my >= errorY && my <= errorY + errorPanelHeight()) {
            int max = Math.max(0, BcdErrorPanel.entries().size() - 1);
            errorScroll = clamp(errorScroll - (int) delta, 0, max);
            return true;
        }
        if (searchActive() && mx >= searchX && mx <= searchX + W
                && my >= searchY && my <= searchY + searchPanelHeight()) {
            int max = Math.max(0, searchList(effectiveQuery()).size() - VISIBLE);
            searchScroll = clamp(searchScroll - (int) delta, 0, max);
            return true;
        }
        return false;
    }

    public static LexiconEntry searchEntryAt(double mx, double my) {
        if (!searchActive() || catDrop != 0 || mx < searchX || mx > searchX + W) {
            return null;
        }
        List<LexiconEntry> list = searchList(effectiveQuery());
        int rows = Math.min(VISIBLE, list.size());
        if (my < searchY + HEAD + FILTER_H + CAT_H || my >= searchY + HEAD + FILTER_H + CAT_H + rows * ROW) {
            return null;
        }
        int row = (int) (my - searchY - HEAD - FILTER_H - CAT_H) / ROW + searchScroll;
        if (row < 0 || row >= list.size()) {
            return null;
        }
        return list.get(row);
    }

    private static final Map<String, String> OWNER_LABELS = new HashMap<>();
    private static int ownerCacheRev = -1;
    private static String ownerCacheLang = "";
    private static String ownerLabel(LexiconEntry e) {
        int rev = LexiconManager.version();
        String lang = BcdTextCache.lang();
        if (rev != ownerCacheRev || !lang.equals(ownerCacheLang)) {
            OWNER_LABELS.clear();
            ownerCacheRev = rev;
            ownerCacheLang = lang;
        }
        String modId = LexiconManager.modIdOf(e.key().toLowerCase(Locale.ROOT));
        if (modId == null || modId.isEmpty()) {
            return "";
        }
        String cached = OWNER_LABELS.get(modId);
        if (cached != null) {
            return cached;
        }
        String label = (modId.equalsIgnoreCase("vanilla") || modId.equalsIgnoreCase("minecraft"))
                ? BcdTextCache.get("screen.bcd.avail.vanilla")
                : LexiconManager.modDisplayName(modId);
        OWNER_LABELS.put(modId, label);
        return label;
    }

    private static String effectiveQuery() {
        return filter;
    }

    public static void resetLayout() {
        searchX = -1;
        searchY = -1;
        errorX = -1;
        errorY = -1;
    }

    public static boolean filterChar(char c) {
        if (!filterFocused) {
            return false;
        }
        if (c < 0x20 || c == 0x7F) {
            return true;
        }
        if (c >= 0x80) {
            BetterCommandDisplay.LOGGER.debug("[BCD] 搜索行收到输入法提交字符：{}", c);
        }
        filter += c;
        searchScroll = 0;
        return true;
    }

    public static boolean filterKey(int key) {
        if (!filterFocused) {
            return false;
        }
        boolean ctrl = net.minecraft.client.gui.screens.Screen.hasControlDown();
        boolean shift = net.minecraft.client.gui.screens.Screen.hasShiftDown();
        boolean alt = net.minecraft.client.gui.screens.Screen.hasAltDown();
        boolean editing = key == org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_DELETE
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_A
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_C
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_V
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_X
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_Z
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_Y
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_UP
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_HOME
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_END;
        if (ctrl || shift || alt) {
            if (!editing) {
                return false;
            }
            if (shift || alt) {
                return true;
            }
            switch (key) {
                case org.lwjgl.glfw.GLFW.GLFW_KEY_A -> {
                    return true;
                }
                case org.lwjgl.glfw.GLFW.GLFW_KEY_C -> {
                    if (!filter.isEmpty()) {
                        BcdChatSelection.clipboard(filter);
                    }
                    return true;
                }
                case org.lwjgl.glfw.GLFW.GLFW_KEY_X -> {
                    if (!filter.isEmpty()) {
                        BcdChatSelection.clipboard(filter);
                        filter = "";
                        searchScroll = 0;
                    }
                    return true;
                }
                case org.lwjgl.glfw.GLFW.GLFW_KEY_V -> {
                    String clip = net.minecraft.client.Minecraft.getInstance().keyboardHandler.getClipboard();
                    if (clip != null) {
                        filter += clip;
                        searchScroll = 0;
                    }
                    return true;
                }
                case org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE -> {
                    int i = filter.length();
                    while (i > 0 && !isWordChar(filter.charAt(i - 1))) {
                        i--;
                    }
                    while (i > 0 && isWordChar(filter.charAt(i - 1))) {
                        i--;
                    }
                    filter = filter.substring(0, i);
                    searchScroll = 0;
                    return true;
                }
                default -> {
                    return true;
                }
            }
        }
        switch (key) {
            case org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE -> {
                if (!filter.isEmpty()) {
                    filter = filter.substring(0, filter.length() - 1);
                    searchScroll = 0;
                }
                return true;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE -> {
                filterFocused = false;
                return false;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER -> {
                filterFocused = false;
                return true;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_TAB -> {
                filterFocused = false;
                return false;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_UP,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN -> {
                if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_UP) {
                    searchScroll = Math.max(0, searchScroll - 1);
                } else if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN) {
                    searchScroll++;
                }
                return true;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_HOME,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_END,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_DELETE,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN -> {
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == ':';
    }

    public static void fillToken(EditBox input, String key) {
        String next = BcdSuggestionEngine.applyToken(input.getValue(), key);
        if (input.getValue().trim().startsWith("/") && !next.startsWith("/")) {
            next = "/" + next;
        }
        input.setValue(next);
        BcdCopy.copy(next, true);
        filterFocused = false;
        input.setFocused(true);
    }

    private static void renderSearch(GuiGraphics g, Font font, Minecraft mc, double mx, double my, float t) {
        int py = searchY - (int) ((1f - t) * 8);
        String query = effectiveQuery();
        if (lastQuery == null || !lastQuery.equals(query)) {
            searchScroll = 0;
            lastQuery = query;
        }
        List<LexiconEntry> list = searchList(query);
        searchScroll = Math.max(0, Math.min(searchScroll, Math.max(0, list.size() - VISIBLE)));

        int h = list.isEmpty() ? HEAD + FILTER_H + CAT_H + 13 : SEARCH_H;
        boolean onBar = my >= py && my <= py + HEAD && mx >= searchX && mx <= searchX + W;
        net.minecraft.resources.ResourceLocation bg = BcdBackground.texture();
        if (bg != null) {
            g.setColor(1f, 1f, 1f, t);
            g.blit(bg, searchX, py, W, h, 0, 0, BcdBackground.width(), BcdBackground.height(),
                    BcdBackground.width(), BcdBackground.height());
            g.setColor(1f, 1f, 1f, 1f);
            g.fill(searchX, py, searchX + W, py + h, fade(0x90000000 | bgTint(), t));
        } else {
            g.fill(searchX, py, searchX + W, py + h, fade(0xE0000000 | bgTint(), t));
        }
        g.fill(searchX, py, searchX + W, py + HEAD, fade(onBar ? themeShade(0.55f, 0x90) : themeShade(0.45f, 0x70), t));
        g.drawString(font, BcdTextCache.get("screen.bcd.search.title"), searchX + 5, py + 3, fade(0xFFFFFF, t), false);
        g.drawString(font, "X", searchX + W - 9, py + 3, fade(0xFF9090, t), false);

        boolean onFilter = my >= py + HEAD && my < py + HEAD + FILTER_H
                && mx >= searchX && mx <= searchX + W;
        g.fill(searchX, py + HEAD, searchX + W, py + HEAD + FILTER_H,
                fade(filterFocused ? 0x50000000 : (onFilter ? 0x40FFFFFF : 0x30000000), t));
        String shown = filterFocused || !filter.isEmpty() ? filter + (filterFocused && blink() ? "_" : "")
                : BcdTextCache.get("screen.bcd.search.filter_hint");
        int filterColor = filterFocused || !filter.isEmpty() ? 0xFFFFFF : 0x707070;
        g.drawString(font, clip(font, shown, W - 10), searchX + 5, py + HEAD + 2, fade(filterColor, t), false);

        int catY = py + HEAD + FILTER_H;
        boolean onType = mx >= searchX && mx < searchX + W / 2 && my >= catY && my < catY + CAT_H;
        boolean onMod = mx >= searchX + W / 2 && mx <= searchX + W && my >= catY && my < catY + CAT_H;
        g.fill(searchX, catY, searchX + W / 2, catY + CAT_H, fade(onType ? 0x40FFFFFF : 0x30000000, t));
        g.fill(searchX + W / 2, catY, searchX + W, catY + CAT_H, fade(onMod ? 0x40FFFFFF : 0x30000000, t));
        List<String> mods = catModList();
        int mi = catModIdx >= 0 && catModIdx < mods.size() ? catModIdx : 0;
        String typeName = BcdBrowserScreen.typeName(BcdBrowserScreen.TYPES[catTypeIdx]);
        String modName = BcdBrowserScreen.modName(mods.get(mi));
        String typeLabel = BcdTextCache.get("screen.bcd.float.cat_type", typeName)
                + (catDrop == 1 ? " ▴" : " ▾");
        String modLabel = BcdTextCache.get("screen.bcd.float.cat_mod", modName)
                + (catDrop == 2 ? " ▴" : " ▾");
        g.drawString(font, clip(font, typeLabel, W / 2 - 10),
                searchX + 5, catY + 2, fade(theme() | 0xFF000000, t), false);
        g.drawString(font, clip(font, modLabel, W / 2 - 10),
                searchX + W / 2 + 5, catY + 2, fade(theme() | 0xFF000000, t), false);

        if (list.isEmpty()) {
            g.drawString(font, BcdTextCache.get("screen.bcd.browser.empty"),
                    searchX + 6, py + HEAD + FILTER_H + CAT_H + 3, fade(0x808080, t), false);
        }
        int rows = Math.min(VISIBLE, list.size());
        for (int i = 0; i < rows; i++) {
            LexiconEntry e = list.get(i + searchScroll);
            int y = py + HEAD + FILTER_H + CAT_H + i * ROW;
            boolean hovered = mx >= searchX && mx <= searchX + W && my >= y && my < y + ROW;
            if (hovered) {
                g.fill(searchX + 1, y, searchX + W - 1, y + ROW, fade(themeShade(1.0f, 0x30), t));
            }
            g.drawString(font, clipMid(font, e.key(), 108), searchX + 4, y + 1, fade(0xFFFFFF, t), false);
            String val = e.value();
            int color = val.isEmpty() ? 0x606060 : theme();
            String text = val.isEmpty()
                    ? BcdTextCache.get("hud.bcd.untranslated") : val;
            Boolean avail = BcdCommandAvailability.available(e.key());
            int valX = searchX + 114;
            int valClip = W - 120;
            String owner = "";
            boolean tagClipped = false;
            if (avail != null) {
                owner = ownerLabel(e);
                String availText = avail ? BcdTextCache.get("screen.bcd.avail.yes")
                        : BcdTextCache.get("screen.bcd.avail.no");
                String fullTag = availText + (owner.isEmpty() ? "" : "[" + owner + "]");
                int minValueW = 64;
                int tagMax = Math.max(font.width(availText), valClip - 6 - minValueW);
                tagClipped = font.width(fullTag) > tagMax;
                String tag = clip(font, fullTag, tagMax);
                int tagW = font.width(tag);
                int tagLeft = searchX + W - 6 - tagW;
                g.drawString(font, tag, tagLeft, y + 1, fade(avail
                        ? BcdHudOverlay.parseHex(BcdConfig.AVAIL_YES_COLOR.get(), 0x40E060)
                        : BcdHudOverlay.parseHex(BcdConfig.AVAIL_NO_COLOR.get(), 0xE04040), t), false);
                valClip = Math.max(32, tagLeft - 6 - valX);
            }
            g.drawString(font, clip(font, text, valClip), valX, y + 1, fade(color, t), false);
            boolean fav = BcdFavorites.isFavorite(e.key());
            int starX = searchX + W - 14;
            g.drawString(font, fav ? "★" : "☆", starX, y + 1,
                    fade(fav ? 0xFFD700 : 0x606060, t), false);
            if (hovered && catDrop == 0) {
                String tip = font.width(text) > Math.max(1, valClip) ? e.key() + "\n" + text : e.key();
                if (tagClipped && !owner.isEmpty()) {
                    tip = tip + "\n" + owner;
                }
                pendingHoverTip = tip;
            }
        }

        if (catDrop != 0) {
            List<String> opts = new ArrayList<>();
            if (catDrop == 1) {
                for (String ty : BcdBrowserScreen.TYPES) {
                    opts.add(BcdBrowserScreen.typeName(ty));
                }
            } else {
                for (String m : mods) {
                    opts.add(BcdBrowserScreen.modName(m));
                }
            }
            int ddX = catDrop == 1 ? searchX : searchX + W / 2;
            int ddY = catY + CAT_H;
            int ddH = opts.size() * 10 + 2;
            int sel = catDrop == 1 ? catTypeIdx : mi;
            g.fill(ddX, ddY, ddX + W / 2, ddY + ddH, fade(0xF0101018, t));
            g.renderOutline(ddX, ddY, W / 2, ddH, fade(themeShade(0.7f, 0xFF), t));
            for (int i = 0; i < opts.size(); i++) {
                int oy = ddY + 1 + i * 10;
                boolean hov = mx >= ddX && mx <= ddX + W / 2 && my >= oy && my < oy + 10;
                if (hov) {
                    g.fill(ddX + 1, oy, ddX + W / 2 - 1, oy + 10, fade(themeShade(1.0f, 0x30), t));
                }
                g.drawString(font, clip(font, opts.get(i), W / 2 - 10), ddX + 5, oy + 1,
                        fade(i == sel ? (theme() | 0xFF000000) : 0xE0E0E0, t), false);
            }
        }
    }

    private static boolean blink() {
        return net.minecraft.Util.getMillis() / 500 % 2 == 0;
    }

    private static void renderError(GuiGraphics g, Font font, Minecraft mc, double mx, double my, float t) {
        int py = errorY - (int) ((1f - t) * 8);
        List<BcdErrorPanel.ErrorEntry> entries = BcdErrorPanel.entries();
        errorScroll = Math.max(0, Math.min(errorScroll, Math.max(0, entries.size() - 1)));

        int h = errorPanelHeight();
        boolean onBar = my >= py && my <= py + HEAD && mx >= errorX && mx <= errorX + W;
        net.minecraft.resources.ResourceLocation bg = BcdBackground.texture();
        if (bg != null) {
            g.setColor(1f, 1f, 1f, t);
            g.blit(bg, errorX, py, W, h, 0, 0, BcdBackground.width(), BcdBackground.height(),
                    BcdBackground.width(), BcdBackground.height());
            g.setColor(1f, 1f, 1f, 1f);
            g.fill(errorX, py, errorX + W, py + h, fade(0x90000000 | bgTint(), t));
        } else {
            g.fill(errorX, py, errorX + W, py + h, fade(0xE0000000 | bgTint(), t));
        }
        g.fill(errorX, py, errorX + W, py + HEAD, fade(onBar ? themeShade(0.55f, 0x90) : themeShade(0.45f, 0x70), t));
        String title = BcdTextCache.get("screen.bcd.error.title");
        int unread = BcdErrorPanel.unreadCount();
        if (unread > 0) {
            title = title + " [" + unread + "]";
        }
        g.drawString(font, clip(font, title, W - 24), errorX + 5, py + 3, fade(0xFF9060, t), false);
        g.drawString(font, "X", errorX + W - 9, py + 3, fade(0xFF9090, t), false);

        if (entries.isEmpty()) {
            g.drawString(font, BcdTextCache.get("screen.bcd.error.empty")
                            + " · v" + BetterCommandDisplay.VERSION,
                    errorX + 6, py + HEAD + 3, fade(0x808080, t), false);
        }
        List<int[]> hits = new ArrayList<>();
        int y = py + HEAD;
        int bottom = py + HEAD + errorVisibleRows() * ROW;
        for (int i = errorScroll; i < entries.size() && y + ROW <= bottom; i++) {
            BcdErrorPanel.ErrorEntry e = entries.get(i);
            String line = e.time() + " " + e.translated();
            List<String> lines = wrapLines(font, line, W - 10, Math.min(2, (bottom - y) / ROW));
            boolean hover = mx >= errorX && mx <= errorX + W && my >= y && my < y + lines.size() * ROW;
            if (hover) {
                g.fill(errorX + 1, y, errorX + W - 1, y + lines.size() * ROW, fade(themeShade(1.0f, 0x30), t));
            }
            for (int li = 0; li < lines.size(); li++) {
                g.drawString(font, lines.get(li), errorX + 4, y + li * ROW + 1, fade(0xE0E0E0, t), false);
            }
            hits.add(new int[]{y, y + lines.size() * ROW, i});
            y += lines.size() * ROW;
        }
        errorRowHits = hits;
    }

    private static List<String> wrapLines(Font font, String s, int width, int maxLines) {
        List<String> out = new ArrayList<>();
        String rest = s;
        while (!rest.isEmpty() && out.size() < maxLines) {
            int cut = cutToWidth(font, rest, width);
            if (cut >= rest.length()) {
                out.add(rest);
                rest = "";
                break;
            }
            out.add(rest.substring(0, cut));
            rest = rest.substring(cut);
        }
        if (!rest.isEmpty() && !out.isEmpty()) {
            int last = out.size() - 1;
            out.set(last, clip(font, out.get(last) + "..", width));
        }
        return out;
    }

    private static int cutToWidth(Font font, String s, int width) {
        if (font.width(s) <= width) {
            return s.length();
        }
        int lo = 1;
        int hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (font.width(s.substring(0, mid)) <= width) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return Math.max(1, lo);
    }

    private static List<LexiconEntry> searchList(String query) {
        String q = BcdSmartSearch.normalize(query);
        String raw = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        boolean askExtras = raw.startsWith("#") || raw.startsWith("//");
        String type = BcdBrowserScreen.TYPES[catTypeIdx];
        List<String> mods = catModList();
        String mod = mods.get(catModIdx >= 0 && catModIdx < mods.size() ? catModIdx : 0);
        List<LexiconEntry> snap = LexiconManager.snapshot();
        boolean smart = BcdConfig.SMART_SEARCH.get();
        String sig = q + '|' + askExtras + '|' + type + '|' + mod + '|' + LexiconManager.version() + '|'
                + BcdSearchWeights.version() + '|' + smart + '|' + BcdPerf.lowEnd();
        if (sig.equals(lastSearchSig)) {
            return lastSearchResult;
        }
        List<LexiconEntry> pool = new ArrayList<>();
        java.util.Set<String> favSet = "fav".equals(type) ? BcdFavorites.snapshot() : null;
        for (LexiconEntry e : snap) {
            if ("fav".equals(type)) {
                if (!favSet.contains(LexiconManager.keyLower(e))) {
                    continue;
                }
            } else {
                if (!"all".equals(type) && !type.equals(e.type())) {
                    continue;
                }
                if (!"all".equals(mod) && !mod.equals(owners().get(e))) {
                    continue;
                }
            }
            if (!askExtras && !"fav".equals(type) && !"extras".equals(owners().get(e))) {
                String key = e.key();
                if (key.startsWith("#") || key.startsWith("//")) {
                    continue;
                }
            }
            if (smart) {
                pool.add(e);
            } else if (q.isEmpty()
                    || LexiconManager.keyLower(e).contains(q)
                    || LexiconManager.valueLower(e).contains(q)) {
                pool.add(e);
            }
        }
        if (q.isEmpty() && !askExtras && "all".equals(type) && "all".equals(mod)) {
            List<LexiconEntry> ordered = new ArrayList<>(pool.size());
            List<LexiconEntry> others = new ArrayList<>();
            Map<LexiconEntry, String> own = owners();
            for (LexiconEntry e : pool) {
                if ("vanilla".equals(own.get(e))) {
                    ordered.add(e);
                } else {
                    others.add(e);
                }
            }
            ordered.addAll(others);
            pool = ordered;
        }
        List<LexiconEntry> out = pool;
        if (smart && !q.isEmpty()) {
            try {
                out = BcdSmartSearch.rank(pool, q, BcdPerf.searchLimit());
            } catch (LinkageError e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 语义排序不可用，退回普通过滤：{}", e.toString());
                out = pool.stream()
                        .filter(en -> LexiconManager.keyLower(en).contains(q)
                                || LexiconManager.valueLower(en).contains(q))
                        .toList();
            }
        }
        lastSearchSig = sig;
        lastSearchResult = out;
        return out;
    }

    private static List<String> modListCache = List.of();
    private static int modListRev = -1;

    private static List<String> catModList() {
        if (modListRev == LexiconManager.version()) {
            return modListCache;
        }
        List<String> out = new ArrayList<>();
        out.add("all");
        out.addAll(LexiconManager.files().keySet().stream().sorted().toList());
        modListRev = LexiconManager.version();
        modListCache = List.copyOf(out);
        return modListCache;
    }

    private static Map<LexiconEntry, String> owners() {
        List<LexiconEntry> snap = LexiconManager.snapshot();
        if (snap != lastSnap) {
            OWNERS.clear();
            for (var kv : LexiconManager.files().entrySet()) {
                for (LexiconEntry le : kv.getValue().entries()) {
                    OWNERS.putIfAbsent(le, kv.getKey());
                }
            }
            lastSnap = snap;
        }
        return OWNERS;
    }

    private static String clip(Font font, String s, int width) {
        if (font.width(s) <= width) {
            return s;
        }
        String ell = "..";
        int limit = width - font.width(ell);
        if (limit <= 0) {
            return font.width(ell) <= width ? ell : "";
        }
        int lo = 0;
        int hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >> 1;
            if (font.width(s.substring(0, mid)) <= limit) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo <= 0 ? ell : s.substring(0, lo) + ell;
    }

    private static String clipMid(Font font, String s, int width) {
        if (font.width(s) <= width) {
            return s;
        }
        String ell = "..";
        int avail = width - font.width(ell);
        if (avail <= 0) {
            return ell;
        }
        int half = avail / 2;
        int head = 0;
        while (head < s.length() && font.width(s.substring(0, head + 1)) <= half) {
            head++;
        }
        int tailBudget = avail - font.width(s.substring(0, head));
        int tail = 0;
        while (tail < s.length() - head
                && font.width(s.substring(s.length() - tail - 1)) <= tailBudget) {
            tail++;
        }
        return s.substring(0, head) + ell + s.substring(s.length() - tail);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
