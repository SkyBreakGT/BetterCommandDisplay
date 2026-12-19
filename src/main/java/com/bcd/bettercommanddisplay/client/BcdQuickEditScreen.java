package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

// 浮动框条目右键弹出的单条释义编辑
public class BcdQuickEditScreen extends Screen {
    private static final int W = 260;
    private static final int H = 78;

    private final Screen parent;
    private final LexiconEntry entry;
    private EditBox valueBox;
    private Button saveBtn;
    private boolean dragging = false;
    private int dragOffX, dragOffY;
    private int px, py;

    public BcdQuickEditScreen(Screen parent, LexiconEntry entry) {
        super(Component.translatable("screen.bcd.quick.title", entry.key()));
        this.parent = parent;
        this.entry = entry;
    }

    @Override
    protected void init() {
        px = Math.max(2, (this.width - W) / 2);
        py = Math.max(2, (this.height - H) / 2 - 10);
        valueBox = new EditBox(BcdFont.get(), px + 6, py + 26, W - 12, 16, Component.empty());
        valueBox.setMaxLength(256);
        valueBox.setValue(entry.value());
        addRenderableWidget(valueBox);
        setInitialFocus(valueBox);
        saveBtn = Button.builder(Component.translatable("screen.bcd.quick.save"), b -> save())
                .bounds(px + 6, py + 50, W - 12, 18).build();
        addRenderableWidget(saveBtn);
    }

    private void save() {
        LexiconLoader.LexiconFile f = BcdLexiconEditorScreen.ownerOf(entry);
        if (f == null) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 条目 {} 未找到所属词库，无法保存", entry.key());
            closeWith(Component.translatable("screen.bcd.export_fail"));
            return;
        }
        Path src = LexiconManager.sourceFileOf(f.modId(), f.style());
        if (src == null) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 标识非法，已拒绝写回", f.modId());
            closeWith(Component.translatable("screen.bcd.editor.no_zip"));
            return;
        }
        if (!Files.exists(src)) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 来自 zip 包，不支持写回", f.modId());
            closeWith(Component.translatable("screen.bcd.editor.no_zip"));
            return;
        }
        List<LexiconEntry> updated = new ArrayList<>();
        for (LexiconEntry e : f.entries()) {
            // 重载后条目是新对象，引用比较会漏改，补上内容相等判断
            updated.add(e == entry || e.equals(entry)
                    ? new LexiconEntry(e.key(), valueBox.getValue(), e.type(), e.nbtSchema(), e.idSegments(), e.detail())
                    : e);
        }
        try {
            LexiconExporter.writeTo(src, f.modId(), f.cname(), updated, f.author());
        } catch (Exception ex) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 条目 {} 保存失败：{}", entry.key(), ex.toString());
            closeWith(Component.translatable("screen.bcd.export_fail"));
            return;
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 条目 {} 释义已保存：{}", entry.key(), valueBox.getValue());
        LexiconManager.reload();
        closeWith(Component.translatable("screen.bcd.editor.saved"));
    }

    private void closeWith(Component msg) {
        if (this.minecraft != null && this.minecraft.player != null) {
            this.minecraft.player.displayClientMessage(msg, false);
        }
        this.minecraft.setScreen(BcdChatScreen.restore(parent));
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 浮动面板，不做全屏暗化
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(px, py, px + W, py + H, 0xB0000000);
        boolean onBar = mouseY >= py && mouseY <= py + 15 && mouseX >= px && mouseX <= px + W;
        g.fill(px, py, px + W, py + 15, onBar ? 0x60506090 : 0x40405070);
        g.drawString(BcdFont.get(), this.title, px + 5, py + 4, 0xFFFFFF, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= py && mouseY <= py + 15 && mouseX >= px && mouseX <= px + W) {
            dragging = true;
            dragOffX = (int) (mouseX - px);
            dragOffY = (int) (mouseY - py);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging) {
            px = Math.max(2, Math.min(this.width - W - 2, (int) mouseX - dragOffX));
            py = Math.max(2, Math.min(this.height - H - 2, (int) mouseY - dragOffY));
            valueBox.setPosition(px + 6, py + 26);
            saveBtn.setPosition(px + 6, py + 50);
            for (AbstractWidget w : new AbstractWidget[]{valueBox, saveBtn}) {
                w.setFocused(false);
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragging = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(BcdChatScreen.restore(parent));
    }
}
