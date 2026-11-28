package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

// 聊天内右键菜单：Windows 风格的一级分组 + 侧面弹出二级列表。
// 不再画模糊背景，只画半透明底色，右键位置的内容决定可用分组
public class BcdContextMenu extends Screen {
    private record Entry(String label, Runnable action) {
    }

    private record Group(String label, List<Entry> entries) {
    }

    private static final int ITEM_H = 16;
    private static final int MIN_W = 96;
    private final Screen parent;
    private final String chatInput;
    private final int openX;
    private final int openY;
    private final BcdHudOverlay.RowHit hit;
    private final String translateCommand;
    private final String copySource;
    private int menuX;
    private int menuY;
    private int menuW;
    private List<Group> groups = new ArrayList<>();
    // 当前悬停展开的一级项；-1 表示没有展开
    private int openGroup = -1;
    private int subX;
    private int subY;
    private int subW;
    private int subH;

    public BcdContextMenu(Screen parent, String chatInput, int openX, int openY, BcdHudOverlay.RowHit hit) {
        this(parent, chatInput, openX, openY, hit, null);
    }

    public BcdContextMenu(Screen parent, String chatInput, int openX, int openY, BcdHudOverlay.RowHit hit,
                          String translateCommand) {
        super(Component.empty());
        this.parent = parent;
        this.chatInput = chatInput;
        this.openX = openX;
        this.openY = openY;
        this.hit = hit;
        this.translateCommand = translateCommand;
        String sel = BcdChatSelection.selectedText(Minecraft.getInstance().gui.getChat());
        this.copySource = sel.isBlank()
                ? BcdChatSelection.latestMessage(Minecraft.getInstance().gui.getChat())
                : sel;
    }

    @Override
    protected void init() {
        groups = new ArrayList<>();
        if (translateCommand != null && !translateCommand.isBlank()) {
            groups.add(new Group("当前指令", List.of(
                    new Entry("运行指令：" + translateCommand, this::executeInput),
                    new Entry("复制到剪贴板", () -> BcdChatSelection.clipboard(translateCommand)))));
        }
        if (hit != null && !hit.key().isBlank()) {
            String key = hit.key();
            List<Entry> wordOps = new ArrayList<>(List.of(
                    new Entry("执行指令：" + key, () -> executeKey(key)),
                    new Entry("填入输入框", () -> {
                        if (Minecraft.getInstance().screen instanceof ChatScreenAccessor a
                                && a.bcd$input() != null) {
                            BcdFloatPanels.fillToken(a.bcd$input(), key);
                        }
                    }),
                    new Entry("复制指令", () -> BcdChatSelection.clipboard(key)),
                    new Entry("绑定为宏", () -> bindMacro(key))));
            // 指令词条且能定位到可写回的词库文件时，才提供手动归类
            if (BcdClassifyScreen.classifiable(key)) {
                wordOps.add(new Entry("归类到模组", () -> openClassify(key)));
            }
            groups.add(new Group("词条操作", wordOps));
        }
        boolean hasSrc = !copySource.isBlank();
        // 宏：把输入框里已经写好的指令一键收藏为指令宏 / 按钮宏，或直接打开宏列表
        if (chatInput != null && !chatInput.isBlank()) {
            groups.add(new Group("宏", List.of(
                    new Entry("收藏为指令宏", () -> saveMacro(false)),
                    new Entry("收藏为按钮宏", () -> saveMacro(true)),
                    new Entry("打开宏列表", () -> this.minecraft.setScreen(
                            new BcdMacroScreen(BcdChatScreen.restore(parent)))))));
        }
        groups.add(new Group("复制", List.of(
                new Entry("复制到输入框", () -> {
                    if (hasSrc) {
                        appendToInput(copySource);
                    }
                }),
                new Entry("复制到剪贴板", () -> {
                    if (hasSrc) {
                        BcdChatSelection.clipboard(copySource);
                    }
                }),
                new Entry("复制到两者", () -> {
                    if (hasSrc) {
                        BcdChatSelection.clipboard(copySource);
                        appendToInput(copySource);
                    }
                }),
                new Entry("粘贴到输入框", () -> {
                    if (Minecraft.getInstance().screen instanceof ChatScreenAccessor a) {
                        EditBox box = a.bcd$input();
                        String clip = this.minecraft.keyboardHandler.getClipboard();
                        if (box != null && !clip.isEmpty()) {
                            box.setValue(box.getValue() + clip);
                        }
                    }
                }))));
        groups.add(new Group("面板", List.of(
                new Entry("浏览词库 (Alt+B)", BcdFloatPanels::toggleSearch),
                new Entry("报错面板 (Alt+G)", BcdFloatPanels::toggleError),
                new Entry("重载词库", LexiconManager::reload))));
        List<Entry> settings = new ArrayList<>();
        settings.add(new Entry("打开设置", () -> {
            this.minecraft.setScreen(new BcdConfigScreen(BcdChatScreen.restore(parent)));
        }));
        settings.add(new Entry("NBT 生成器", () -> {
            this.minecraft.setScreen(new BcdNbtGeneratorScreen(parent));
        }));
        groups.add(new Group("设置", settings));
        // 其它模组通过 BcdApi.addContextMenuEntry 注册的扩展项，统一并入「扩展」分组
        List<BcdApi.ContextMenuEntry> extra = BcdApi.contextMenuEntries();
        if (!extra.isEmpty()) {
            List<Entry> apiEntries = new ArrayList<>();
            for (BcdApi.ContextMenuEntry e : extra) {
                apiEntries.add(new Entry(e.label(), e.action()));
            }
            groups.add(new Group("扩展", apiEntries));
        }
        menuW = MIN_W;
        for (Group g : groups) {
            menuW = Math.max(menuW, BcdFont.get().width(g.label()) + 26);
        }
        menuW = Math.min(menuW, 240);
        int menuH = groups.size() * ITEM_H + 2;
        menuX = Math.max(4, Math.min(openX, this.width - menuW - 4));
        menuY = Math.max(4, Math.min(openY, this.height - menuH - 4));
    }

    private void executeInput() {
        if (translateCommand.startsWith("/") && this.minecraft.player != null) {
            BcdLog.command("右键菜单运行指令", translateCommand);
            this.minecraft.player.connection.sendCommand(translateCommand.substring(1));
            this.minecraft.setScreen(null);
        }
    }

    private void executeKey(String key) {
        Minecraft mc = this.minecraft;
        if (BcdMacroExecutor.isMacroKey(key)) {
            if (BcdMacroExecutor.executeByKey(key) && mc.player != null) {
                mc.setScreen(null);
            }
            return;
        }
        if (key.startsWith("/") && !key.contains("<") && mc.player != null) {
            BetterCommandDisplay.LOGGER.info("[BCD] 右键菜单执行：{}", key);
            mc.player.connection.sendCommand(key.substring(1));
            mc.setScreen(null);
        }
    }

    // 右键收藏：把当前输入内容存成单步宏。重名时自动追加时间后缀，避免覆盖已有宏
    private void saveMacro(boolean button) {
        if (chatInput == null || chatInput.isBlank()) {
            return;
        }
        String cmd = chatInput.trim();
        if (!cmd.startsWith("/") && !cmd.startsWith("#")) {
            cmd = "/" + cmd;
        }
        String body = cmd.substring(1);
        int sp = body.indexOf(' ');
        String shortName = sp > 0 ? body.substring(0, sp) : body;
        if (shortName.length() > 24) {
            shortName = shortName.substring(0, 24);
        }
        String name = shortName;
        for (BcdMacroStore.Macro m : BcdMacroStore.list()) {
            if (m.name().equalsIgnoreCase("#" + name)) {
                name = shortName + "-" + java.time.LocalTime.now()
                        .format(java.time.format.DateTimeFormatter.ofPattern("HHmmss"));
                break;
            }
        }
        boolean ok = BcdMacroStore.save(name, button, List.of(new BcdMacroStore.Step(cmd, 0)));
        if (this.minecraft.player != null) {
            this.minecraft.player.displayClientMessage(
                    Component.literal(ok ? "已收藏为" + (button ? "按钮宏" : "指令宏") + "：" + name
                            : "收藏失败"), false);
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 右键收藏为{}：{}", button ? "按钮宏" : "指令宏", name);
    }

    private void bindMacro(String cmd) {
        if (!cmd.isBlank() && BcdMacroExecutor.bind(cmd.split(" ")[0], cmd) && this.minecraft.player != null) {
            this.minecraft.player.displayClientMessage(
                    Component.translatable("message.bcd.bound", cmd.split(" ")[0]), false);
        }
    }

    private void openClassify(String key) {
        this.minecraft.setScreen(new BcdClassifyScreen(BcdChatScreen.restore(parent), key));
    }

    private void appendToInput(String text) {
        if (Minecraft.getInstance().screen instanceof ChatScreenAccessor a) {
            EditBox box = a.bcd$input();
            if (box != null) {
                box.setValue(box.getValue() + text);
            }
        }
    }

    // 二级列表的位置：优先贴在一级项右侧，右缘放不下就翻到左侧
    private void layoutSubmenu(int groupIndex) {
        Group g = groups.get(groupIndex);
        subH = g.entries().size() * ITEM_H + 2;
        subW = MIN_W;
        for (Entry e : g.entries()) {
            subW = Math.max(subW, BcdFont.get().width(e.label()) + 20);
        }
        subW = Math.min(subW, 280);
        subY = Math.max(4, Math.min(menuY + groupIndex * ITEM_H, this.height - subH - 4));
        subX = menuX + menuW - 1;
        if (subX + subW > this.width - 4) {
            subX = Math.max(4, menuX - subW + 1);
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 一级菜单底板（半透明，不做模糊）
        int h = groups.size() * ITEM_H + 2;
        g.fill(menuX, menuY, menuX + menuW, menuY + h, 0xF0101018);
        g.renderOutline(menuX, menuY, menuW, h, 0xFF3C3C50);
        for (int i = 0; i < groups.size(); i++) {
            int y = menuY + i * ITEM_H;
            boolean hover = mouseX >= menuX && mouseX <= menuX + menuW && mouseY >= y && mouseY < y + ITEM_H;
            if (hover || openGroup == i) {
                g.fill(menuX + 1, y + 1, menuX + menuW - 1, y + ITEM_H - 1, 0x30FFFFFF);
            }
            g.drawString(BcdFont.get(), groups.get(i).label(), menuX + 8, y + 4, hover ? 0xFFFFA0 : 0xE0E0E0, false);
            // 有子项的一级项右侧画箭头，和 Windows 的级联提示一致
            g.drawString(BcdFont.get(), "▸", menuX + menuW - 11, y + 4, hover ? 0xFFFFA0 : 0x909090, false);
        }
        if (openGroup >= 0 && openGroup < groups.size()) {
            layoutSubmenu(openGroup);
            g.fill(subX, subY, subX + subW, subY + subH, 0xF0101018);
            g.renderOutline(subX, subY, subW, subH, 0xFF3C3C50);
            List<Entry> entries = groups.get(openGroup).entries();
            for (int i = 0; i < entries.size(); i++) {
                int y = subY + i * ITEM_H;
                boolean hover = mouseX >= subX && mouseX <= subX + subW && mouseY >= y && mouseY < y + ITEM_H;
                if (hover) {
                    g.fill(subX + 1, y + 1, subX + subW - 1, y + ITEM_H - 1, 0x30FFFFFF);
                }
                g.drawString(BcdFont.get(), entries.get(i).label(), subX + 8, y + 4, hover ? 0xFFFFA0 : 0xE0E0E0, false);
            }
        }
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        int idx = groupAt(mouseX, mouseY);
        if (idx >= 0) {
            openGroup = idx;
        } else if (openGroup >= 0 && !insideSubmenu(mouseX, mouseY)
                && !insideMain(mouseX, mouseY)) {
            // 鼠标移到菜单外就收起二级列表，避免残留
            openGroup = -1;
        }
        super.mouseMoved(mouseX, mouseY);
    }

    private boolean insideMain(double mx, double my) {
        return mx >= menuX && mx <= menuX + menuW && my >= menuY
                && my < menuY + groups.size() * ITEM_H + 2;
    }

    private boolean insideSubmenu(double mx, double my) {
        return openGroup >= 0 && mx >= subX && mx <= subX + subW && my >= subY && my < subY + subH;
    }

    private int groupAt(double mx, double my) {
        if (mx < menuX || mx > menuX + menuW || my < menuY) {
            return -1;
        }
        int idx = (int) (my - menuY) / ITEM_H;
        return idx >= 0 && idx < groups.size() ? idx : -1;
    }

    private int entryAt(double mx, double my) {
        if (openGroup < 0) {
            return -1;
        }
        layoutSubmenu(openGroup);
        if (mx < subX || mx > subX + subW || my < subY || my >= subY + subH) {
            return -1;
        }
        int idx = (int) (my - subY) / ITEM_H;
        return idx >= 0 && idx < groups.get(openGroup).entries().size() ? idx : -1;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int e = entryAt(mouseX, mouseY);
            if (e >= 0) {
                Entry entry = groups.get(openGroup).entries().get(e);
                this.onClose();
                entry.action().run();
                return true;
            }
            int idx = groupAt(mouseX, mouseY);
            if (idx >= 0) {
                // Win 风格的右键菜单：点一级项只是展开，不直接执行
                openGroup = idx;
                return true;
            }
        }
        this.onClose();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mod) {
        if (key == 256 || key == 1) {
            this.onClose();
            return true;
        }
        return super.keyPressed(key, scan, mod);
    }

    @Override
    public void onClose() {
        // 返回聊天时保留当前输入与来源界面的返回链
        this.minecraft.setScreen(BcdChatScreen.restore(parent));
    }
}
