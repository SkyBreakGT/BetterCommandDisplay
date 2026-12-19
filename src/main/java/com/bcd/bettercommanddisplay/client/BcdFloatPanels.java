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

// 聊天界面内常驻的搜索 / 报错浮动框：与主提示面板同层叠加，可同时在场、各自独立拖动
public final class BcdFloatPanels {
    private static final int W = 240;
    private static final int HEAD = 14;
    private static final int FILTER_H = 12;
    private static final int CAT_H = 12;
    private static final int ROW = 10;
    private static final int VISIBLE = 10;
    private static final int SEARCH_H = HEAD + FILTER_H + CAT_H + VISIBLE * ROW + 3;

    private static boolean searchOpen = true;
    // 过渡动画进度 0..1（目标由 searchOpen/errorOpen 决定），panelAnimation 关闭时瞬时到位
    private static float searchProg = 0f;
    private static long lastFrameMs = 0;
    // 每帧统一计算的时间增量（毫秒），搜索框与报错框各按自己的展开/收起时长换算步长
    private static float frameDt = 0f;
    // 展开 140ms、收起 110ms：出现时不拖沓，关掉时立刻让出画面
    private static final float OPEN_MS = 140f;
    private static final float CLOSE_MS = 110f;
    private static int searchX = -1, searchY = -1;
    private static int searchOffX, searchOffY;
    private static boolean searchDrag = false;
    private static int searchScroll = 0;
    private static String lastQuery = null;
    // 浮动框自带的过滤输入行：留空跟随聊天输入框内容
    private static String filter = "";
    private static boolean filterFocused = false;
    // 浮动框分类切换：类型（全部/指令/宏/物品/实体）与词库（全部词库/各词库文件），会话内记忆
    private static int catTypeIdx = 0;
    private static int catModIdx = 0;
    // 分类下拉列表：0=收起 1=类型 2=词库；点击分类条展开，点选项选定，点其它位置收起
    private static int catDrop = 0;
    // 词条归属反查表（词库按 mod_id 过滤用），快照引用变化时才重建
    private static List<LexiconEntry> lastSnap = null;
    private static final Map<LexiconEntry, String> OWNERS = new java.util.IdentityHashMap<>();
    // 双击判定锚定词条 key：列表会随输入和排序刷新，只记行号会把不同条目当成同一行，
    // 快速点两条不同指令时可能直接执行上一条
    private static long lastEntryClick = 0;
    private static String lastEntryKey = null;
    // 语义搜索结果缓存：每帧都会取一次列表，只有检索词/分类/词库快照/权重变化时才重算
    private static String lastSearchSig = null;
    private static List<LexiconEntry> lastSearchResult = List.of();
    // 悬停提示攒到两个浮动框都画完再渲染：提示原先在搜索框内部画，位置低时会被随后绘制的报错框盖住，
    // 表现就是"有时悬停有提示、有时没有"
    private static String pendingHoverTip = null;

    private static boolean errorOpen = true;
    private static float errorProg = 0f;
    private static int errorX = -1, errorY = -1;
    private static int errorOffX, errorOffY;
    private static boolean errorDrag = false;
    private static int errorScroll = 0;
    // 报错条目换行布局（渲染帧生成）：{行顶 y, 行底 y, 条目索引}，点击复制按此命中
    private static List<int[]> errorRowHits = List.of();

    private BcdFloatPanels() {
    }

    // 打开聊天时两框默认显示：搜索框与报错框常驻右上角（可拖动、可经底部按钮/Alt+B/Alt+G 关闭）
    // 报错框另有新报错自动弹出兜底（onNewError），手动关闭后也不会错过
    public static void onChatOpen() {
        searchOpen = BcdConfig.ENABLE_SEARCH_PANEL.get();
        errorOpen = BcdConfig.ENABLE_ERROR_PANEL.get();
        filterFocused = false;
        // 重置帧计时：聊天关闭期间 render 不调用，lastFrameMs 会变陈旧，
        // 若不重置，重开聊天第一帧 dt 极大（被钳到 100ms）会导致动画一帧到位、看似不播放
        lastFrameMs = 0;
    }

    // 新报错入列时自动弹出报错浮动框：手动关闭后新报错仍会再次弹出，避免错过
    public static void onNewError() {
        if (!BcdConfig.ENABLE_ERROR_PANEL.get()) {
            return;
        }
        if (!errorOpen) {
            errorOpen = true;
            BetterCommandDisplay.LOGGER.info("[BCD] 新报错自动弹出报错浮动框");
        }
    }

    // 关闭聊天（含从聊天切进设置/编辑器界面）时取消过滤行焦点，
    // 否则残留的焦点会在其它界面的输入框里吞字符
    public static void onChatClosed() {
        filterFocused = false;
    }

    // 设置里改面板总开关后立即生效，不用退出重进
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
            // 用 × 关掉后是持久化隐藏：快捷键负责把它重新打开，并写回配置
            persist(BcdConfig.ENABLE_SEARCH_PANEL, true);
            searchOpen = true;
            BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框已从配置隐藏状态恢复显示");
            BcdApi.fireSearchPanel(true);
            return;
        }
        searchOpen = !searchOpen;
        if (!searchOpen) {
            filterFocused = false;
            catDrop = 0;
            // 点 × 关闭 = 在配置里隐藏（持久化），下次启动也不会自己冒出来
            persist(BcdConfig.ENABLE_SEARCH_PANEL, false);
        } else {
            persist(BcdConfig.ENABLE_SEARCH_PANEL, true);
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 切换搜索浮动框：{}", searchOpen ? "显示" : "隐藏");
        BcdApi.fireSearchPanel(searchOpen);
    }

    // 执行完收起面板：只是临时收起，不写配置（宏执行后玩家通常马上还想看别的）
    public static void closeSearch() {
        if (searchOpen) {
            searchOpen = false;
            filterFocused = false;
            catDrop = 0;
            BcdApi.fireSearchPanel(false);
        }
    }

    // 配置写入：Forge 的 set 只在内存生效，必须 save 才能在下次启动保持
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

    // 标题栏 × 点击：与快捷键同一个持久化语义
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

    // 动画进度推进：展开 140ms、收起 110ms + 轻微下滑；关闭开关或低配模式时瞬时到位
    private static float advance(float prog, boolean open) {
        // 渲染管线被替换时禁用过渡动画：部分 Sodium/VulkanMod 组合对逐帧透明度插值
        // 会产生闪烁，直接瞬时到位更稳
        if (!BcdConfig.PANEL_ANIMATION.get() || BcdPerf.lowEnd() || BcdCompat.useRenderSafeMode()) {
            return open ? 1f : 0f;
        }
        float step = frameDt / (open ? OPEN_MS : CLOSE_MS);
        return open ? Math.min(1f, prog + step) : Math.max(0f, prog - step);
    }

    // 平滑缓动 + 透明度缩放：RGB 色（无 alpha 字节）按不透明处理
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

    // 主题色取配置里的释义颜色，整个模组共用
    private static int theme() {
        return BcdHudOverlay.parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060);
    }

    private static int bgTint() {
        return BcdHudOverlay.parseHex(BcdConfig.CONFIG_BG_COLOR.get(), 0x101014);
    }

    // 压暗到指定亮度并叠加 alpha，用于标题栏、边框这类大面积色块
    private static int themeShade(float brightness, int alpha) {
        int rgb = theme();
        int r = (int) (((rgb >> 16) & 0xFF) * brightness);
        int g = (int) (((rgb >> 8) & 0xFF) * brightness);
        int b = (int) ((rgb & 0xFF) * brightness);
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    public static void render(GuiGraphics g, int screenWidth, int screenHeight) {
        pendingHoverTip = null;
        // 帧步长只算一次：搜索框与报错框共用，避免各调时钟出现亚毫秒级偏差
        // 用 Util.getMillis()（单调时钟）而不是墙钟，系统时间被校正时动画不会跳帧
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
        if (searchDrag) {
            if (left) {
                searchX = clamp((int) mx - searchOffX, 2, Math.max(2, screenWidth - W - 2));
                // 按整块面板高度夹取，而不是只留标题栏：拖到底部时列表仍完整可见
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
            // 结果从空态变成满列表时面板会长高：和报错框一样先压回屏幕内
            searchY = Math.min(searchY, Math.max(2, screenHeight - searchPanelHeight() - 2));
            renderSearch(g, font, mc, mx, my, ease(searchProg));
        }
        if (errorProg > 0.01f) {
            // 报错条目变多时面板会长高：先把它压回屏幕内，避免下半截跑到屏幕外
            errorY = Math.min(errorY, Math.max(2, screenHeight - errorPanelHeight() - 2));
            renderError(g, font, mc, mx, my, ease(errorProg));
        }
        // 悬停提示最后画：两个框都画完才轮到它，谁也不会把它盖掉
        if (pendingHoverTip != null) {
            g.renderTooltip(font, Component.literal(pendingHoverTip), (int) mx, (int) my);
        }
    }

    // 过滤行是否持有焦点（供字符注入判断）
    public static boolean isFilterFocused() {
        return filterFocused;
    }

    // 点击分发：返回 true 表示事件被浮动框消费（标题栏拖拽 / 关闭 / 过滤行 / 条目点击）
    // 报错框渲染在搜索框之后（视觉在上），点击判定也先查报错框，保证重叠时点到的是可见的那层
    // 交互只在完全展开后响应（动画进行中点击穿透，避免错位误触）
    private static boolean searchActive() {
        return searchOpen && BcdConfig.ENABLE_SEARCH_PANEL.get() && searchProg >= 1f;
    }

    private static boolean errorActive() {
        return errorOpen && BcdConfig.ENABLE_ERROR_PANEL.get() && errorProg >= 1f;
    }

    // 报错框没有过滤行与分类行，高度只按标题 + 条目区算
    // 搜索框常驻在它上方，屏幕高度不够时按剩余空间收缩行数，否则面板会长出屏幕底部
    private static int errorVisibleRows() {
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int available = screenH - Math.max(2, errorY) - HEAD - 6;
        return Math.max(1, Math.min(VISIBLE, available / ROW));
    }

    // 实际绘制高度：无报错时收缩成标题栏 + 一行空态，命中/悬停/滚轮都要按这个算
    private static int errorPanelHeight() {
        return BcdErrorPanel.entries().isEmpty() ? HEAD + 13 : HEAD + errorVisibleRows() * ROW + 3;
    }

    // 实际绘制高度：无结果时只画到空态行，比满行高度矮
    private static int searchPanelHeight() {
        return searchList(effectiveQuery()).isEmpty() ? HEAD + FILTER_H + CAT_H + 13 : SEARCH_H;
    }

    public static boolean handleClick(double mx, double my, int button, EditBox input) {
        if (button != 0) {
            // 右键/中键：先解除过滤行焦点，保证右键菜单、聊天选区等操作不会和搜索行抢输入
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
            // 报错条目：按渲染帧生成的换行布局命中，点击复制整条（译文 + 原文）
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
            // 落在报错框内但没命中条目（空白区/滚动区）：同样消费点击，
            // 否则会穿透到下面的聊天输入框或原版按钮
            if (mx >= errorX && mx <= errorX + W && my >= errorY && my < errorY + errorPanelHeight()) {
                return true;
            }
        }
        if (searchActive()) {
            // 点面板内除过滤行以外的任何位置（标题/分类/结果/空白）都视为离开过滤行，
            // 避免焦点残留导致后续输入继续进过滤行、聊天输入框打不了字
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
            // 过滤输入行：点击即聚焦

            if (my >= searchY + HEAD && my < searchY + HEAD + FILTER_H
                    && mx >= searchX && mx <= searchX + W) {
                filterFocused = true;
                // 保持真实 EditBox 的焦点：输入法屏蔽类模组（IMBlocker 等）靠 EditBox.setFocused
                // 判断"当前需要输入法"，焦点一丢就会关掉中文输入
                input.setFocused(true);
                BetterCommandDisplay.LOGGER.debug("[BCD] 聚焦搜索浮动框过滤行");
                return true;
            }
            // 分类下拉列表展开时优先判定：点选项选定，点面板内其它位置只收起不触发条目
            if (catDrop != 0) {
                int ddX = catDrop == 1 ? searchX : searchX + W / 2;
                int ddY = searchY + HEAD + FILTER_H + CAT_H;
                int optCount = catDrop == 1 ? BcdBrowserScreen.TYPES.length : catModList().size();
                // 词库分类条目可多达几十个，下拉会高出面板底边：命中范围必须按下拉自身算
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
                // 点在下拉里同样要吞掉：否则选择生效后这次点击还会穿透到聊天输入框/选区
                if (inDrop || (mx >= searchX && mx <= searchX + W
                        && my >= searchY && my <= searchY + searchPanelHeight())) {
                    return true;
                }
            }
            // 分类切换条：左半展开类型列表，右半展开词库列表（再点一次收起）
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
                    // 点击星标区（行最右 16px）：切换收藏，不填入输入框
                    if (mx >= searchX + W - 16) {
                        boolean now = BcdFavorites.toggle(e.key());
                        BetterCommandDisplay.LOGGER.info("[BCD] 收藏切换：{} -> {}", e.key(), now ? "已收藏" : "取消收藏");
                        // 收藏状态变了，搜索结果（尤其是「收藏」分类）需要刷新
                        lastSearchSig = null;
                        return true;
                    }
                    // 点击权重：同一条被点得越多，后续语义搜索里排得越前
                    BcdSearchWeights.record(e.key());
                    // 双击执行并收起，单击只填入不收起，方便连着挑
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
                            // 带占位符的模板指令无法直接执行，退化为填入并保持打开
                            fillToken(input, e.key());
                            BcdChatSelection.clipboard(e.key());
                        }
                    } else {
                        // 单击只填入当前 token 并复制，面板不收起
                        fillToken(input, e.key());
                        BcdChatSelection.clipboard(e.key());
                        BetterCommandDisplay.LOGGER.info("[BCD] 搜索浮动框填入并复制：{}", e.key());
                    }
                }
                return true;
            }
        }
        // 点击浮动框以外的一切区域（含聊天输入框）都取消过滤行焦点，恢复输入框打字
        filterFocused = false;
        return false;
    }

    // 按当前真实鼠标位置判断是否悬停在浮动框上（@ModifyArg 只能拿到单个参数，坐标需自行取）
    public static boolean blocksVanillaHoverNow() {
        Minecraft mc = Minecraft.getInstance();
        var win = mc.getWindow();
        double mx = mc.mouseHandler.xpos() * win.getGuiScaledWidth() / Math.max(1, win.getScreenWidth());
        double my = mc.mouseHandler.ypos() * win.getGuiScaledHeight() / Math.max(1, win.getScreenHeight());
        return blocksVanillaHover(mx, my);
    }

    // 鼠标落在浮动框上时屏蔽原版指令补全面板的鼠标响应，避免被遮挡条目的悬浮提示穿透显示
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
            // 滚动位置当场夹住：滚过头再等渲染帧修正，会让下一次点击/滚轮从越界值开始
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

    // 定位搜索浮动框中某坐标处的词条（右键快捷编辑用），未命中返回 null
    public static LexiconEntry searchEntryAt(double mx, double my) {
        // 分类下拉展开时盖住了结果区，此时坐标对应的可见项是下拉选项，不能当成词条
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

    // 词条归属标签：可用/不可用后要标 [原版] 或 [某模组]
    // 按 mod_id 缓存，词库重载或切换语言时整体失效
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

    // 过滤词：搜索栏完全独立，只用自己的过滤行，不再跟随聊天输入框
    private static String effectiveQuery() {
        return filter;
    }

    // 重置浮动框布局：#bcd reset 与主题分享恢复默认时调用，下次渲染重新吸附右上角
    public static void resetLayout() {
        searchX = -1;
        searchY = -1;
        errorX = -1;
        errorY = -1;
    }

    // 过滤行输入字符（聊天 charTyped 转发），返回 true 表示已消费
    // 中文经输入法提交后也走这里，不能再按 ASCII/非 ASCII 区分：
    // 之前非 ASCII 直接放弃焦点把字丢给聊天框，表现为"英文能搜、中文一打就跳走"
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

    // 焦点在搜索行时，所有编辑键都在这里吃掉；漏一个就变成"光标在搜索行、改的是聊天"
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
                // 非编辑类 Ctrl/Shift/Alt 组合（Alt+R 重载等）放行给模组自己的快捷键
                return false;
            }
            if (shift || alt) {
                return true;  // 搜索行没有选区语义，直接吞
            }
            switch (key) {
                case org.lwjgl.glfw.GLFW.GLFW_KEY_A -> {
                    return true;  // 没有选区模型，吞掉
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
                    // 删一个词：从结尾跳过尾部空白再删到上一个分隔符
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
                    return true;  // Ctrl+Delete/Ctrl+方向键等无意义组合也吞掉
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
                // ESC 不吞：取消焦点后放行给聊天界面正常关闭，Enter 才是纯取焦
                filterFocused = false;
                return false;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER -> {
                filterFocused = false;
                return true;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_TAB -> {
                // Tab 交还聊天输入框，继续走原版补全
                filterFocused = false;
                return false;
            }
            case org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_UP,
                    org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN -> {
                // 上下滚动搜索列表，左右无光标模型直接吞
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

    // 与主面板单击填入同一语义：替换当前 token，指令输入下指令词条补 /，普通聊天词不拼成指令
    public static void fillToken(EditBox input, String key) {
        String next = BcdSuggestionEngine.applyToken(input.getValue(), key);
        if (input.getValue().trim().startsWith("/") && !next.startsWith("/")) {
            next = "/" + next;
        }
        input.setValue(next);
        // 与旧行为一致：点击条目同时复制纯净文本，并给出音效与 Toast
        BcdCopy.copy(next, true);
        // 填入即把焦点交还聊天输入框，否则下一次敲字仍会进搜索过滤行
        filterFocused = false;
        input.setFocused(true);
    }

    private static void renderSearch(GuiGraphics g, Font font, Minecraft mc, double mx, double my, float t) {
        // 动画：从上方 8px 滑入并淡入；完全展开后交互坐标与视觉一致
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
        // 背景图也按进度淡入：原先只在 t>=1 时贴图，动画最后一帧会从纯黑突然跳成背景图
        net.minecraft.resources.ResourceLocation bg = BcdBackground.texture();
        if (bg != null) {
            g.setColor(1f, 1f, 1f, t);
            g.blit(bg, searchX, py, W, h, 0, 0, BcdBackground.width(), BcdBackground.height(),
                    BcdBackground.width(), BcdBackground.height());
            g.setColor(1f, 1f, 1f, 1f);
            // 半透明黑层保证文字可读
            g.fill(searchX, py, searchX + W, py + h, fade(0x90000000 | bgTint(), t));
        } else {
            g.fill(searchX, py, searchX + W, py + h, fade(0xE0000000 | bgTint(), t));
        }
        g.fill(searchX, py, searchX + W, py + HEAD, fade(onBar ? themeShade(0.55f, 0x90) : themeShade(0.45f, 0x70), t));
        g.drawString(font, BcdTextCache.get("screen.bcd.search.title"), searchX + 5, py + 3, fade(0xFFFFFF, t), false);
        g.drawString(font, "X", searchX + W - 9, py + 3, fade(0xFF9090, t), false);

        // 过滤输入行
        boolean onFilter = my >= py + HEAD && my < py + HEAD + FILTER_H
                && mx >= searchX && mx <= searchX + W;
        g.fill(searchX, py + HEAD, searchX + W, py + HEAD + FILTER_H,
                fade(filterFocused ? 0x50000000 : (onFilter ? 0x40FFFFFF : 0x30000000), t));
        String shown = filterFocused || !filter.isEmpty() ? filter + (filterFocused && blink() ? "_" : "")
                : BcdTextCache.get("screen.bcd.search.filter_hint");
        int filterColor = filterFocused || !filter.isEmpty() ? 0xFFFFFF : 0x707070;
        g.drawString(font, clip(font, shown, W - 10), searchX + 5, py + HEAD + 2, fade(filterColor, t), false);

        // 分类切换条：左半类型（全部/指令/宏/物品/实体），右半词库（全部词库/各词库文件），点击循环
        int catY = py + HEAD + FILTER_H;
        boolean onType = mx >= searchX && mx < searchX + W / 2 && my >= catY && my < catY + CAT_H;
        boolean onMod = mx >= searchX + W / 2 && mx <= searchX + W && my >= catY && my < catY + CAT_H;
        g.fill(searchX, catY, searchX + W / 2, catY + CAT_H, fade(onType ? 0x40FFFFFF : 0x30000000, t));
        g.fill(searchX + W / 2, catY, searchX + W, catY + CAT_H, fade(onMod ? 0x40FFFFFF : 0x30000000, t));
        List<String> mods = catModList();
        int mi = catModIdx >= 0 && catModIdx < mods.size() ? catModIdx : 0;
        String typeName = BcdBrowserScreen.typeName(BcdBrowserScreen.TYPES[catTypeIdx]);
        String modName = BcdBrowserScreen.modName(mods.get(mi));
        // 分类条每帧都画：走缓存，避免逐帧查语言表并新建 Component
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
        // 悬停提示在这里攒好，等报错框也画完再统一渲染（见 render 末尾）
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
            // 指令词条右侧标注服务器可用性：可用=绿"可用[词库]"，不可用=红"不可用[词库]"；不在世界不标注
            // 标注必须给释义留出最小宽度：长模组名会把释义整列挤没，只剩"类.."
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
            // 收藏星标：行最右侧，★=已收藏（金黄），☆=未收藏（灰）
            boolean fav = BcdFavorites.isFavorite(e.key());
            int starX = searchX + W - 14;
            g.drawString(font, fav ? "★" : "☆", starX, y + 1,
                    fade(fav ? 0xFFD700 : 0x606060, t), false);
            // 悬停就给完整指令，不再只在被截断时才弹；释义也没放下的话补第二行
            // 来源标签被截断时在提示里补完整词库名
            if (hovered && catDrop == 0) {
                String tip = font.width(text) > Math.max(1, valClip) ? e.key() + "\n" + text : e.key();
                if (tagClipped && !owner.isEmpty()) {
                    tip = tip + "\n" + owner;
                }
                pendingHoverTip = tip;
            }
        }

        // 分类下拉列表：盖在结果区之上，当前选中项高亮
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

    // 过滤行光标闪烁
    private static boolean blink() {
        return net.minecraft.Util.getMillis() / 500 % 2 == 0;
    }

    private static void renderError(GuiGraphics g, Font font, Minecraft mc, double mx, double my, float t) {
        int py = errorY - (int) ((1f - t) * 8);
        List<BcdErrorPanel.ErrorEntry> entries = BcdErrorPanel.entries();
        errorScroll = Math.max(0, Math.min(errorScroll, Math.max(0, entries.size() - 1)));

        // 无报错时收缩成只剩标题栏；有报错时按当前可用行数收缩，避免长出屏幕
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
            // 空态附带模组版本号：一眼确认游戏内实际加载的构建，避免旧 jar 误判为功能失效
            g.drawString(font, BcdTextCache.get("screen.bcd.error.empty")
                            + " · v" + BetterCommandDisplay.VERSION,
                    errorX + 6, py + HEAD + 3, fade(0x808080, t), false);
        }
        // 条目按面板宽度自动换行（每条最多 2 行，超出末行加 .. 截断），装满可视高度为止
        // 布局同步写入 errorRowHits 供点击复制命中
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

    // 按像素宽度把文本切成最多 maxLines 行：超出时末行加 .. 截断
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

    // 按像素宽度切出可放下的最长前缀：二分查找，避免逐字符 font.width(String.valueOf(c)) 产生大量临时字符串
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
        // 归一化只做一次：去前导 /、合并空格、小写。语义开关关闭时也要用同一个检索词，
        // 否则输入 "/tp" 在普通过滤里匹配不到去掉斜杠的关键词
        String q = BcdSmartSearch.normalize(query);
        String type = BcdBrowserScreen.TYPES[catTypeIdx];
        List<String> mods = catModList();
        String mod = mods.get(catModIdx >= 0 && catModIdx < mods.size() ? catModIdx : 0);
        List<LexiconEntry> snap = LexiconManager.snapshot();
        boolean smart = BcdConfig.SMART_SEARCH.get();
        // 缓存签名：检索词 / 类型分类 / 词库分类 / 词库版本 / 点击权重版本 / 语义搜索开关 / 性能模式
        String sig = q + '|' + type + '|' + mod + '|' + LexiconManager.version() + '|'
                + BcdSearchWeights.version() + '|' + smart + '|' + BcdPerf.lowEnd();
        if (sig.equals(lastSearchSig)) {
            return lastSearchResult;
        }
        List<LexiconEntry> pool = new ArrayList<>();
        // 收藏分类一次性取快照，避免逐词条加锁
        java.util.Set<String> favSet = "fav".equals(type) ? BcdFavorites.snapshot() : null;
        for (LexiconEntry e : snap) {
            // 收藏分类：只显示已收藏的词条，忽略类型/词库筛选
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
            // 语义搜索开启时不预筛（否则同义词/模糊命中会在进排序前被 contains 砍掉）
            if (smart) {
                pool.add(e);
            } else if (q.isEmpty()
                    || LexiconManager.keyLower(e).contains(q)
                    || LexiconManager.valueLower(e).contains(q)) {
                pool.add(e);
            }
        }
        List<LexiconEntry> out = pool;
        if (smart && !q.isEmpty()) {
            try {
                out = BcdSmartSearch.rank(pool, q, BcdPerf.searchLimit());
            } catch (LinkageError e) {
                // 运行中把 jar 换掉后，尚未加载过的类会 ClassNotFound：这里退化为普通过滤，
                // 不让渲染帧把整局游戏打成崩溃（完全重启游戏即可恢复语义排序）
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

    // 浮动框词库分类候选：全部词库 + 各词库文件（按 mod_id 排序）；词库版本不变时复用，别每帧排一次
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

    // 词条归属反查（词库 mod_id → 词条）：快照引用变化时才重建，避免每帧重扫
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

    // 截断到指定宽度：二分找最长可放下的前缀，避免逐字符拼接导致 O(n²) 分配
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

    // 指令 key 用中段省略：同一模组下的条目根名相同，只砍尾部会让整列变成一模一样的 ".."，
    // 保留首尾才能区分 class_exists / config / debug 这类子指令
    // 开头固定占一半宽度：原先先塞满结尾，长条目会只剩 ".articles" 这种尾巴，看不出是哪条根指令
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
