package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class BcdBrowserScreen extends Screen {
    public static final String[] TYPES = {"all", "command", "macro", "item", "entity", "fav"};
    private static final int ROW = 12;
    private static int typeIdx = 0;
    private static int modIdx = 0;
    // 面板位置（会话内记忆），默认屏幕右侧、输入框上方
    private static int px = -1, py = -1;

    private final Screen parent;
    private EditBox search;
    private Button catBtn, modBtn, closeBtn, editorBtn;
    private boolean dragging = false;
    private int dragOffX, dragOffY;
    private int scroll = 0;
    private long lastClickTime = 0;
    private int lastClickRow = -1;
    private int listX, listY, listW, listH;
    private int panelW, panelH;
    private final Map<LexiconEntry, String> owners = new java.util.IdentityHashMap<>();
    // 列表与归属每帧都要用：按词库版本 + 当前筛选条件缓存，词库没变时不再全量重扫
    private int ownersRev = -1;
    private int modListRev = -1;
    private final List<String> modListCache = new ArrayList<>();
    private int cacheRev = -1;
    private String cacheQ = null;
    private String cacheType = null;
    private String cacheMod = null;
    private List<LexiconEntry> cacheList = null;

    public BcdBrowserScreen(Screen parent) {
        super(Component.translatable("screen.bcd.browser.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        // 面板宽度不能超过屏幕：320 GUI 宽（部分安卓/低分辨率窗口）时 350 会把右侧按钮切掉
        panelW = Math.min(350, Math.max(200, this.width - 4));
        panelH = Math.max(120, Math.min(this.height - 100, 260));
        if (px < 0 || py < 0) {
            px = this.width - panelW - 8;
            py = Math.max(16, this.height - 44 - panelH);
        }
        px = Math.max(2, Math.min(this.width - panelW - 2, px));
        py = Math.max(2, Math.min(this.height - 60, py));

        search = new EditBox(BcdFont.get(), px + 3, py + 35, panelW - 6, 18, Component.translatable("screen.bcd.browser.filter"));
        search.setMaxLength(64);
        search.setHint(Component.translatable("screen.bcd.browser.filter"));
        search.setResponder(s -> scroll = 0);
        addRenderableWidget(search);
        setInitialFocus(search);

        catBtn = Button.builder(
                        Component.translatable("screen.bcd.browser.cat", typeName(TYPES[typeIdx])), b -> {
                            typeIdx = (typeIdx + 1) % TYPES.length;
                            b.setMessage(Component.translatable("screen.bcd.browser.cat", typeName(TYPES[typeIdx])));
                            scroll = 0;
                        }).bounds(px + 3, py + 17, (panelW - 7) / 2, 16).build();

        List<String> mods = modList();
        if (modIdx >= mods.size()) {
            modIdx = 0;
        }
        // 分类两个按钮按面板宽度对半分，窄屏下不会顶出面板
        int halfW = (panelW - 7) / 2;
        modBtn = Button.builder(
                        Component.translatable("screen.bcd.browser.mod", modName(mods.get(modIdx))), b -> {
                            modIdx = (modIdx + 1) % modList().size();
                            b.setMessage(Component.translatable("screen.bcd.browser.mod", modName(modList().get(modIdx))));
                            scroll = 0;
                        }).bounds(px + 4 + halfW, py + 17, halfW, 16).build();

        closeBtn = Button.builder(Component.literal("X"), b -> onClose())
                .bounds(px + panelW - 16, py + 1, 14, 13).build();
        editorBtn = Button.builder(Component.translatable("screen.bcd.open_editor"), b ->
                        this.minecraft.setScreen(new BcdLexiconEditorScreen(this)))
                .bounds(px + panelW - 84, py + panelH - 15, 78, 13).build();
        addRenderableWidget(catBtn);
        addRenderableWidget(modBtn);
        addRenderableWidget(closeBtn);
        addRenderableWidget(editorBtn);
    }

    private void relayout() {
        search.setPosition(px + 3, py + 35);
        int halfW = (panelW - 7) / 2;
        catBtn.setPosition(px + 3, py + 17);
        catBtn.setWidth(halfW);
        modBtn.setPosition(px + 4 + halfW, py + 17);
        modBtn.setWidth(halfW);
        closeBtn.setPosition(px + panelW - 16, py + 1);
        editorBtn.setPosition(px + panelW - 84, py + panelH - 15);
    }

    private List<LexiconEntry> filtered() {
        // 词条归属反查表：避免逐条全词库 equals 的 O(N^2) 开销
        rebuildOwners();
        String q = search.getValue().trim().toLowerCase(Locale.ROOT);
        String type = TYPES[typeIdx];
        // 后台重载可能让模组列表变短，取之前先钳制，否则会抛下标越界
        List<String> mods = modList();
        if (modIdx >= mods.size()) {
            modIdx = 0;
        }
        String mod = mods.get(modIdx);
        // 条件与词库版本都没变时直接复用上一帧结果（搜索界面开着时每帧都会走这里）
        if (cacheList != null && cacheRev == LexiconManager.version()
                && type.equals(cacheType) && mod.equals(cacheMod) && q.equals(cacheQ)) {
            return cacheList;
        }
        List<LexiconEntry> out = new ArrayList<>();
        // 收藏分类一次性取快照，避免逐词条加锁
        java.util.Set<String> favSet = "fav".equals(type) ? BcdFavorites.snapshot() : null;
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if ("fav".equals(type)) {
                if (!favSet.contains(LexiconManager.keyLower(e))) {
                    continue;
                }
            } else {
                if (!"all".equals(type) && !type.equals(e.type())) {
                    continue;
                }
                if (!"all".equals(mod)) {
                    String entryMod = modOf(e);
                    if (!mod.equals(entryMod)) {
                        continue;
                    }
                }
            }
            if (q.isEmpty()) {
                out.add(e);
                continue;
            }
            String k = LexiconManager.keyLower(e);
            String v = LexiconManager.valueLower(e);
            // 残缺字符：所有字符按顺序出现于 key 或 value 中
            if (k.contains(q) || v.contains(q) || subsequence(k, q) || subsequence(v, q)) {
                out.add(e);
            }
        }
        cacheList = out;
        cacheRev = LexiconManager.version();
        cacheQ = q;
        cacheType = type;
        cacheMod = mod;
        return out;
    }

    private static boolean subsequence(String text, String frag) {
        if (frag.isEmpty()) {
            return false;
        }
        int i = 0;
        for (char c : text.toCharArray()) {
            if (c == frag.charAt(i) && ++i == frag.length()) {
                return true;
            }
        }
        return false;
    }

    private List<String> modList() {
        int rev = LexiconManager.version();
        if (rev == modListRev) {
            return modListCache;
        }
        List<String> out = new ArrayList<>();
        out.add("all");
        out.addAll(LexiconManager.files().keySet().stream().sorted().toList());
        modListCache.clear();
        modListCache.addAll(out);
        modListRev = rev;
        return modListCache;
    }

    public static String modName(String id) {
        if ("all".equals(id)) {
            return BcdTextCache.get("screen.bcd.browser.all_mods");
        }
        LexiconLoader.LexiconFile f = LexiconManager.files().get(id);
        return f != null && !f.cname().isBlank() ? f.cname() : id;
    }

    private void rebuildOwners() {
        int rev = LexiconManager.version();
        if (rev == ownersRev) {
            return;
        }
        owners.clear();
        for (var kv : LexiconManager.files().entrySet()) {
            for (LexiconEntry le : kv.getValue().entries()) {
                owners.putIfAbsent(le, kv.getKey());
            }
        }
        ownersRev = rev;
    }

    private String modOf(LexiconEntry e) {
        return owners.getOrDefault(e, "");
    }

    public static String typeName(String t) {
        String key = switch (t) {
            case "command", "macro", "item", "entity", "fav" -> t;
            default -> "all";
        };
        return BcdTextCache.get("screen.bcd.type." + key);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 浮动面板，不做全屏暗化
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);

        g.fill(px, py, px + panelW, py + panelH, 0xB0000000);
        boolean onBar = mouseY >= py && mouseY <= py + 15 && mouseX >= px && mouseX <= px + panelW - 16;
        g.fill(px, py, px + panelW, py + 15, onBar ? 0x60506090 : 0x40405070);
        g.drawString(BcdFont.get(), this.title, px + 5, py + 4, 0xFFFFFF, false);
        g.drawString(BcdFont.get(), "[X]", px + panelW - 15, py + 4, 0xFF9090, false);

        listX = px + 3;
        listY = py + 55;
        listW = panelW - 6;
        listH = panelH - 70;

        List<LexiconEntry> list = filtered();
        int maxRows = listH / ROW;
        // 上下界都钳制，向上滚过顶出现负索引会直接越界闪退
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - maxRows)));
        g.fill(listX, listY, listX + listW, listY + listH, 0x40000000);

        if (list.isEmpty()) {
            g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.browser.empty"),
                    listX + listW / 2, listY + listH / 2 - 4, 0x808080);
        }
        for (int i = 0; i < maxRows && i + scroll < list.size(); i++) {
            LexiconEntry e = list.get(i + scroll);
            int y = listY + i * ROW;
            boolean hover = mouseX >= listX && mouseX <= listX + listW && mouseY >= y && mouseY < y + ROW;
            if (hover) {
                g.fill(listX, y, listX + listW, y + ROW, 0x30FFFFFF);
            }
            String typeTag = "[" + typeName(e.type()) + "]";
            g.drawString(BcdFont.get(), clip(e.key(), 100), listX + 4, y + 2, 0xFFFFFF, false);
            g.drawString(BcdFont.get(), clip(e.value(), 120), listX + 110, y + 2, 0x60E060, false);
            String right = typeTag + " " + modName(modOf(e));
            g.drawString(BcdFont.get(), clip(right, listW - 260), listX + listW - BcdFont.get().width(
                    clip(right, listW - 260)) - 18, y + 2, 0x909090, false);
            // 收藏星标：行最右侧
            boolean fav = BcdFavorites.isFavorite(e.key());
            g.drawString(BcdFont.get(), fav ? "★" : "☆", listX + listW - 14, y + 2,
                    fav ? 0xFFD700 : 0x606060, false);
        }
        g.drawString(BcdFont.get(), BcdTextCache.get("screen.bcd.browser.copy_hint"),
                listX + 4, py + panelH - 12, 0x707070, false);

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // 标题栏拖拽
        if (button == 0 && mouseY >= py && mouseY <= py + 15
                && mouseX >= px && mouseX <= px + panelW - 16) {
            dragging = true;
            dragOffX = (int) (mouseX - px);
            dragOffY = (int) (mouseY - py);
            return true;
        }
        if (button == 0 && mouseX >= listX && mouseX <= listX + listW
                && mouseY >= listY && mouseY <= listY + listH) {
            // 只认完整可见的行：列表高度不是行高整数倍时，底部露出的半行属于被裁掉的条目
            int visibleRows = listH / ROW;
            if ((int) mouseY >= listY + visibleRows * ROW) {
                return true;
            }
            int row = ((int) mouseY - listY) / ROW + scroll;
            List<LexiconEntry> list = filtered();
            if (row >= 0 && row < list.size()) {
                LexiconEntry e = list.get(row);
                // 点击星标区（行最右 18px）：切换收藏，不复制
                if (mouseX >= listX + listW - 18) {
                    BcdFavorites.toggle(e.key());
                    cacheList = null; // 强制刷新列表（收藏分类可能变化）
                    return true;
                }
                long now = System.currentTimeMillis();
                boolean doubleClick = now - lastClickTime < 400 && lastClickRow == row;
                lastClickTime = now;
                lastClickRow = row;
                if (doubleClick) {
                    doubleClickEntry(e);
                    return true;
                }
                BcdChatSelection.copyPublic(e.key());
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging) {
            px = Math.max(2, Math.min(this.width - panelW - 2, (int) mouseX - dragOffX));
            py = Math.max(2, Math.min(this.height - 60, (int) mouseY - dragOffY));
            for (AbstractWidget w : new AbstractWidget[]{search, catBtn, modBtn, closeBtn}) {
                if (w != null) {
                    w.setFocused(false);
                }
            }
            relayout();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragging = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void doubleClickEntry(LexiconEntry e) {
        if ("macro".equals(e.type()) || BcdMacroExecutor.isMacroKey(e.key())) {
            if (!BcdMacroExecutor.executeByKey(e.key())) {
                BcdMacroExecutor.execute(e.detail());
            }
            this.onClose();
            return;
        }
        this.minecraft.setScreen(new BcdChatScreen(e.key(), this));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseY >= listY && mouseY <= listY + listH && mouseX >= listX && mouseX <= listX + listW) {
            scroll -= (int) delta;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private String clip(String s, int width) {
        if (BcdFont.get().width(s) <= width) {
            return s;
        }
        // 宽度不够塞下省略号时直接不画，否则算出的保留字符数是负数，截取会抛异常
        int keep = (width - 10) / 6;
        if (keep <= 0) {
            return "";
        }
        return s.length() > keep ? s.substring(0, keep) + "..." : s;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }
}
