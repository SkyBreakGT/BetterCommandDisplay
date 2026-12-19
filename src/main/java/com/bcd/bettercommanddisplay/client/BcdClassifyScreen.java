package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

// 手动归类：右键某条指令后弹出，列出本地已装模组，选中后把指令挪进 server-<modid>.json
public class BcdClassifyScreen extends Screen {
    private static final int ROW = 12;
    private static final int PANEL_W = 260;
    private static final int PANEL_H = 220;

    private record ModOption(String id, String name) {
    }

    private final Screen parent;
    private final String key;
    private final List<ModOption> mods = new ArrayList<>();
    private int px;
    private int py;
    private int scroll = 0;

    public BcdClassifyScreen(Screen parent, String key) {
        super(Component.literal("归类到模组"));
        this.parent = parent;
        this.key = key;
        // 排除加载器与主模组自身，只列真正可归类的模组
        for (IModInfo info : ModList.get().getMods()) {
            String id = info.getModId();
            if (id == null || "minecraft".equals(id) || "forge".equals(id) || "fml".equals(id)
                    || "mcp".equals(id) || "bettercommanddisplay".equals(id)) {
                continue;
            }
            mods.add(new ModOption(id, info.getDisplayName()));
        }
        mods.sort(Comparator.comparing(m -> m.name().toLowerCase(Locale.ROOT)));
    }

    @Override
    protected void init() {
        px = Math.max(2, (this.width - PANEL_W) / 2);
        py = Math.max(2, (this.height - PANEL_H) / 2 - 10);
    }

    // 是否可归类：指令词条且能定位到可写回的词库文件
    public static boolean classifiable(String key) {
        if (key == null || !key.startsWith("/")) {
            return false;
        }
        LexiconEntry e = LexiconManager.lookup(key.toLowerCase(Locale.ROOT));
        if (e == null) {
            return false;
        }
        LexiconLoader.LexiconFile f = BcdLexiconEditorScreen.ownerOf(e);
        if (f == null) {
            return false;
        }
        Path src = LexiconManager.sourceFileOf(f.modId(), f.style());
        return src != null && Files.exists(src);
    }

    // 执行归类：把 key 从当前词库挪到 server-<targetModId>.json。含 IO 与整库重载，需在后台线程调用
    public static void apply(String key, String targetModId, String targetCname) throws java.io.IOException {
        LexiconEntry entry = LexiconManager.lookup(key.toLowerCase(Locale.ROOT));
        if (entry == null) {
            throw new java.io.IOException("词库里没有这条指令");
        }
        LexiconLoader.LexiconFile src = BcdLexiconEditorScreen.ownerOf(entry);
        if (src == null) {
            throw new java.io.IOException("找不到所属词库");
        }
        Path srcFile = LexiconManager.sourceFileOf(src.modId(), src.style());
        if (srcFile == null || !Files.exists(srcFile)) {
            throw new java.io.IOException("词库文件不存在，无法写回");
        }
        String targetId = LexiconLoader.safeId(targetModId, "");
        if (targetId.isEmpty()) {
            throw new java.io.IOException("目标模组标识非法");
        }
        Path targetFile = LexiconManager.sourceFileOf("server-" + targetId);
        if (targetFile == null) {
            throw new java.io.IOException("目标文件路径非法");
        }

        List<LexiconEntry> remaining = new ArrayList<>();
        for (LexiconEntry e : src.entries()) {
            if (e.key() == null || !e.key().equalsIgnoreCase(entry.key())) {
                remaining.add(e);
            }
        }

        List<LexiconEntry> targetEntries = new ArrayList<>();
        String headerCname = (targetCname == null || targetCname.isBlank()) ? targetId : targetCname;
        if (Files.exists(targetFile)) {
            LexiconLoader.LexiconFile tf = LexiconLoader.load(targetFile);
            targetEntries.addAll(tf.entries());
            if (tf.cname() != null && !tf.cname().isBlank()) {
                headerCname = tf.cname();
            }
        }
        targetEntries.removeIf(e -> e.key() != null && e.key().equalsIgnoreCase(entry.key()));
        targetEntries.add(entry);

        LexiconExporter.writeTo(targetFile, "server-" + targetId, headerCname, targetEntries, null);

        if (remaining.isEmpty()) {
            Files.deleteIfExists(srcFile);
        } else {
            LexiconExporter.writeTo(srcFile, src.modId(), src.cname(), remaining, src.author(), src.style());
        }

        LexiconManager.reload();
        BetterCommandDisplay.LOGGER.info("[BCD] 指令 {} 已归类到 {}（{}）", key, "server-" + targetId, headerCname);
    }

    private void pick(ModOption m) {
        Minecraft mc = this.minecraft;
        this.onClose();
        BcdExecutors.runIo(() -> {
            try {
                apply(key, m.id(), m.name());
                if (mc.player != null) {
                    mc.execute(() -> mc.player.displayClientMessage(
                            Component.literal("已归类到 " + m.name()), false));
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 归类失败：{}", t.toString());
                if (mc.player != null) {
                    mc.execute(() -> mc.player.displayClientMessage(
                            Component.literal("归类失败，详见日志"), false));
                }
            }
        });
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 浮动面板，不做全屏暗化
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(px, py, px + PANEL_W, py + PANEL_H, 0xC0000000);
        boolean onBar = mouseY >= py && mouseY <= py + 15 && mouseX >= px && mouseX <= px + PANEL_W;
        g.fill(px, py, px + PANEL_W, py + 15, onBar ? 0x60506090 : 0x40405070);
        g.drawString(BcdFont.get(), this.title, px + 5, py + 4, 0xFFFFFF, false);
        g.drawString(BcdFont.get(), "[X]", px + PANEL_W - 15, py + 4, 0xFF9090, false);

        g.drawString(BcdFont.get(), clip(key, PANEL_W - 12), px + 6, py + 20, 0x60E060, false);

        int listX = px + 4;
        int listY = py + 36;
        int listW = PANEL_W - 8;
        int listH = PANEL_H - 42;
        int maxRows = listH / ROW;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, mods.size() - maxRows)));
        g.fill(listX, listY, listX + listW, listY + listH, 0x40000000);
        for (int i = 0; i < maxRows && i + scroll < mods.size(); i++) {
            ModOption m = mods.get(i + scroll);
            int y = listY + i * ROW;
            boolean hover = mouseX >= listX && mouseX <= listX + listW && mouseY >= y && mouseY < y + ROW;
            if (hover) {
                g.fill(listX, y, listX + listW, y + ROW, 0x30FFFFFF);
            }
            g.drawString(BcdFont.get(), clip(m.name(), listW - 110), listX + 4, y + 2, 0xFFFFFF, false);
            g.drawString(BcdFont.get(), clip(m.id(), 100), listX + listW - 104, y + 2, 0x909090, false);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= py && mouseY <= py + 15 && mouseX >= px && mouseX <= px + PANEL_W - 16) {
            this.onClose();
            return true;
        }
        int listX = px + 4;
        int listY = py + 36;
        int listW = PANEL_W - 8;
        int listH = PANEL_H - 42;
        if (button == 0 && mouseX >= listX && mouseX <= listX + listW
                && mouseY >= listY && mouseY <= listY + listH) {
            int visibleRows = listH / ROW;
            if ((int) mouseY >= listY + visibleRows * ROW) {
                return true;
            }
            int row = ((int) mouseY - listY) / ROW + scroll;
            if (row >= 0 && row < mods.size()) {
                pick(mods.get(row));
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        scroll -= (int) delta;
        return true;
    }

    private String clip(String s, int width) {
        if (BcdFont.get().width(s) <= width) {
            return s;
        }
        int keep = (width - 10) / 6;
        if (keep <= 0) {
            return "";
        }
        return s.length() > keep ? s.substring(0, keep) + "..." : s;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(BcdChatScreen.restore(parent));
    }
}
