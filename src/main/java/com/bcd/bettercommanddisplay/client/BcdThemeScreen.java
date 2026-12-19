package com.bcd.bettercommanddisplay.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

// 主题选择：内置预设排前面，packs 的 themes/*.json 排后面，点击卡片立即应用
public class BcdThemeScreen extends Screen {

    private static final int CARD_W = 176;
    private static final int CARD_H = 48;
    private static final int GAP = 10;
    private static final int COLS = 2;
    private static final int GRID_TOP = 68;

    private final Screen parent;
    private final List<BcdThemeStore.NamedTheme> themes = new ArrayList<>();
    private EditBox nameBox;
    private int scrollRow = 0;
    private String status = "";
    private boolean statusOk = true;
    private long statusAt = 0;

    public BcdThemeScreen(Screen parent) {
        super(Component.translatable("screen.bcd.theme_screen.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        themes.clear();
        themes.addAll(BcdThemeStore.all());
        int gridW = COLS * CARD_W + (COLS - 1) * GAP;
        int gx = (this.width - gridW) / 2;
        nameBox = new EditBox(this.font, gx, 46, 176, 16, Component.translatable("screen.bcd.theme_screen.name"));
        nameBox.setMaxLength(24);
        nameBox.setHint(Component.translatable("screen.bcd.theme_screen.name_hint"));
        addRenderableWidget(nameBox);
        addRenderableWidget(Button.builder(Component.translatable("screen.bcd.theme_screen.save_current"), b -> {
            java.nio.file.Path saved = BcdThemeStore.saveCurrent(nameBox.getValue());
            if (saved != null) {
                setStatus(Component.translatable("screen.bcd.theme_screen.saved", saved.getFileName().toString()).getString(), true);
                rebuildWidgets();
            } else {
                setStatus(Component.translatable("screen.bcd.theme_save_fail").getString(), false);
            }
        }).bounds(gx + 182, 46, 76, 16).build());
        int bw = Math.min(90, (this.width - 20 - 18) / 4);
        int total = bw * 4 + 18;
        int bx = (this.width - total) / 2;
        int by = this.height - 34;
        addRenderableWidget(Button.builder(Component.translatable("screen.bcd.theme_screen.reset"), b -> {
            BcdThemeStore.NamedTheme d = BcdThemeStore.defaultTheme();
            BcdThemeStore.apply(d);
            setStatus(Component.translatable("screen.bcd.theme_screen.applied", d.name()).getString(), true);
        }).bounds(bx, by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.bcd.theme_screen.copy"), b -> {
            BcdCopy.copy(BcdThemeShare.encode(), false);
            setStatus(Component.translatable("screen.bcd.theme_code_copied").getString(), true);
        }).bounds(bx + bw + 6, by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.bcd.theme_screen.import"), b -> {
            boolean ok = BcdThemeShare.importCode(this.minecraft.keyboardHandler.getClipboard());
            setStatus(Component.translatable(ok
                    ? "screen.bcd.theme_imported" : "screen.bcd.theme_import_fail").getString(), ok);
        }).bounds(bx + (bw + 6) * 2, by, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.bcd.theme_screen.done"), b ->
                        this.minecraft.setScreen(parent))
                .bounds(bx + (bw + 6) * 3, by, bw, 20).build());
    }

    private int visibleRows() {
        return Math.max(1, (this.height - GRID_TOP - 44) / (CARD_H + GAP));
    }

    private int maxScrollRow() {
        int rows = (themes.size() + COLS - 1) / COLS;
        return Math.max(0, rows - visibleRows());
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        super.renderBackground(g);
        BcdThemeStore.paintScreenBackground(g, this.width, this.height);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        scrollRow = Math.min(scrollRow, maxScrollRow());
        renderBackground(g);
        g.drawCenteredString(this.font, this.title, this.width / 2, 16, 0xFFFFFF);
        g.drawCenteredString(this.font, Component.translatable("screen.bcd.theme_screen.hint").getString(),
                this.width / 2, 34, 0xA0A0A0);

        int gridW = COLS * CARD_W + (COLS - 1) * GAP;
        int x0 = (this.width - gridW) / 2;
        int start = scrollRow * COLS;
        int end = Math.min(themes.size(), start + visibleRows() * COLS);
        for (int i = start; i < end; i++) {
            int slot = i - start;
            int col = slot % COLS;
            int row = slot / COLS;
            int x = x0 + col * (CARD_W + GAP);
            int y = GRID_TOP + row * (CARD_H + GAP);
            drawCard(g, themes.get(i), x, y, mouseX, mouseY);
        }
        if (maxScrollRow() > 0) {
            String page = Component.translatable("screen.bcd.theme_screen.page",
                    scrollRow + 1, maxScrollRow() + 1).getString();
            g.drawCenteredString(this.font, page, this.width / 2, this.height - 46, 0x909090);
        }
        if (!status.isEmpty() && System.currentTimeMillis() - statusAt < 4000) {
            g.drawCenteredString(this.font, status, this.width / 2, this.height - 48,
                    statusOk ? 0x80FF80 : 0xFF8080);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawCard(GuiGraphics g, BcdThemeStore.NamedTheme nt, int x, int y, int mouseX, int mouseY) {
        BcdThemeShare.UiTheme t = nt.theme();
        boolean hover = mouseX >= x && mouseX < x + CARD_W && mouseY >= y && mouseY < y + CARD_H;
        boolean current = BcdThemeStore.isCurrent(t);
        int top = 0xFF000000 | BcdHudOverlay.parseHex(t.bgColor(), 0x101014);
        int bottom = BcdHudOverlay.parseHex(t.bgColor2(), top & 0xFFFFFF);
        if ((top & 0xFFFFFF) == bottom) {
            g.fill(x, y, x + CARD_W, y + CARD_H, top);
        } else {
            g.fillGradient(x, y, x + CARD_W, y + CARD_H, top, 0xFF000000 | bottom);
        }
        g.renderOutline(x, y, CARD_W, CARD_H, current ? 0xFFFFFFFF
                : (hover ? 0xFFB0B0B0 : 0xFF3C3C50));
        int nameColor = 0xFF000000 | BcdHudOverlay.parseHex(t.themeColor(), 0x60E060);
        String label = nt.name() + (nt.builtin() ? "" : " (包)") + (current ? " · 当前" : "");
        g.drawString(this.font, label, x + 7, y + 5, nameColor, false);
        g.drawString(this.font, "可用", x + 7, y + 19,
                0xFF000000 | BcdHudOverlay.parseHex(t.availYes(), 0x40E060), false);
        g.drawString(this.font, "不可用", x + 38, y + 19,
                0xFF000000 | BcdHudOverlay.parseHex(t.availNo(), 0xE04040), false);
        g.drawString(this.font, "释义示例", x + 7, y + 32,
                0xFF000000 | BcdHudOverlay.parseHex(t.colorValue(), 0x60E060), false);
        String bg = t.bgColor() + (t.bgColor2() != null && !t.bgColor2().isEmpty() ? "→" + t.bgColor2() : "");
        g.drawString(this.font, bg, x + CARD_W - this.font.width(bg) - 7, y + 32, 0xFF909090, false);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int max = maxScrollRow();
        if (max > 0) {
            scrollRow = Math.max(0, Math.min(max, scrollRow - (int) Math.signum(delta)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        int gridW = COLS * CARD_W + (COLS - 1) * GAP;
        int x0 = (this.width - gridW) / 2;
        for (int i = scrollRow * COLS; i < themes.size(); i++) {
            int slot = i - scrollRow * COLS;
            int col = slot % COLS;
            int row = slot / COLS;
            if (row >= visibleRows()) {
                break;
            }
            int x = x0 + col * (CARD_W + GAP);
            int y = GRID_TOP + row * (CARD_H + GAP);
            if (mouseX >= x && mouseX < x + CARD_W && mouseY >= y && mouseY < y + CARD_H) {
                BcdThemeStore.NamedTheme nt = themes.get(i);
                if (BcdThemeStore.apply(nt)) {
                    this.minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    setStatus(Component.translatable("screen.bcd.theme_screen.applied", nt.name()).getString(), true);
                }
                return true;
            }
        }
        return false;
    }

    private void setStatus(String s, boolean ok) {
        this.status = s;
        this.statusOk = ok;
        this.statusAt = System.currentTimeMillis();
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }
}
