package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

public class BcdErrorScreen extends Screen {
    private static final int ROW = 10;
    // 面板位置（会话内记忆），默认屏幕右侧、输入框上方
    private static int px = -1, py = -1;

    private final Screen parent;
    private Button copyBtn, reportBtn, clearBtn, closeBtn;
    private boolean dragging = false;
    private int dragOffX, dragOffY;
    private int selected = 0;
    private int listScroll = 0;
    private int detailScroll = 0;
    private int listX, listY, listW, listH;
    private int detailX, detailY, detailW, detailH;
    private int panelW, panelH;

    public BcdErrorScreen(Screen parent) {
        super(Component.translatable("screen.bcd.error.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        // 面板宽度跟随屏幕，窄屏下不再把右侧按钮切出屏幕
        panelW = Math.min(350, Math.max(240, this.width - 4));
        panelH = Math.max(130, Math.min(this.height - 100, 240));
        if (px < 0 || py < 0) {
            px = this.width - panelW - 8;
            py = Math.max(16, this.height - 44 - panelH);
        }
        px = Math.max(2, Math.min(this.width - panelW - 2, px));
        py = Math.max(2, Math.min(this.height - 70, py));

        // 底部三个按钮按面板宽度均分，避免窄屏下最右侧按钮被切掉
        int bw = bottomButtonW();
        copyBtn = Button.builder(Component.translatable("screen.bcd.error.copy"), b -> {
                    List<BcdErrorPanel.ErrorEntry> entries = BcdErrorPanel.entries();
                    if (!entries.isEmpty() && selected >= 0 && selected < entries.size()) {
                        BcdErrorPanel.ErrorEntry e = entries.get(selected);
                        BcdChatSelection.clipboard(e.translated() + "\n----\n" + e.detail());
                        b.setMessage(Component.translatable("screen.bcd.error.copied"));
                    }
                }).bounds(px + 3, py + panelH - 21, bw, 18).build();

        // 一键上报：版本、系统、模组列表与最近报错打包进剪贴板，玩家直接粘贴反馈
        reportBtn = Button.builder(Component.translatable("screen.bcd.error.report"), b -> {
                    BcdChatSelection.clipboard(buildReport());
                    b.setMessage(Component.translatable("screen.bcd.error.reported"));
                }).bounds(px + 7 + bw, py + panelH - 21, bw, 18).build();

        clearBtn = Button.builder(Component.translatable("screen.bcd.error.clear"), b -> {
                    BcdErrorPanel.clear();
                    selected = 0;
                    listScroll = 0;
                    detailScroll = 0;
                }).bounds(px + 11 + bw * 2, py + panelH - 21, bw, 18).build();

        closeBtn = Button.builder(Component.literal("X"), b -> onClose())
                .bounds(px + panelW - 16, py + 1, 14, 13).build();
        addRenderableWidget(copyBtn);
        addRenderableWidget(reportBtn);
        addRenderableWidget(clearBtn);
        addRenderableWidget(closeBtn);
    }

    // 底部三按钮等分宽度（左右各 3px、按钮间 4px）
    private int bottomButtonW() {
        return (panelW - 14) / 3;
    }

    private void relayout() {
        int bw = bottomButtonW();
        copyBtn.setPosition(px + 3, py + panelH - 21);
        copyBtn.setWidth(bw);
        reportBtn.setPosition(px + 7 + bw, py + panelH - 21);
        reportBtn.setWidth(bw);
        clearBtn.setPosition(px + 11 + bw * 2, py + panelH - 21);
        clearBtn.setWidth(bw);
        closeBtn.setPosition(px + panelW - 16, py + 1);
    }

    // 打包诊断信息：版本、环境、模组列表与最近 5 条报错（含原文）
    private static String buildReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== BCD report ===\n");
        sb.append("Mod ").append(BetterCommandDisplay.VERSION)
                .append(" / MC ").append(net.minecraft.SharedConstants.getCurrentVersion().getName())
                .append(" / Forge ").append(net.minecraftforge.versions.forge.ForgeVersion.getVersion()).append('\n');
        sb.append("OS ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.arch"))
                .append(" / Java ").append(System.getProperty("java.version")).append('\n');
        try {
            var mods = net.minecraftforge.fml.ModList.get().getMods();
            sb.append("Mods (").append(mods.size()).append("): ");
            int n = 0;
            for (var info : mods) {
                if (n++ >= 60) {
                    sb.append("...");
                    break;
                }
                sb.append(info.getModId()).append('@').append(info.getVersion()).append(' ');
            }
            sb.append('\n');
        } catch (Throwable ignored) {
            sb.append("Mods: unavailable\n");
        }
        sb.append("\nErrors (latest 5):\n");
        List<BcdErrorPanel.ErrorEntry> entries = BcdErrorPanel.entries();
        for (int i = 0; i < Math.min(5, entries.size()); i++) {
            BcdErrorPanel.ErrorEntry e = entries.get(i);
            sb.append('[').append(e.time()).append("] ").append(e.title()).append('\n')
                    .append(e.translated()).append('\n').append(e.detail()).append("\n----\n");
        }
        return sb.toString();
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
        listY = py + 17;
        listW = 150;
        listH = panelH - 42;
        detailX = px + 156;
        detailY = py + 17;
        detailW = panelW - 162;
        detailH = panelH - 42;

        List<BcdErrorPanel.ErrorEntry> entries = BcdErrorPanel.entries();
        selected = Mth.clamp(selected, 0, Math.max(0, entries.size() - 1));

        g.fill(listX, listY, listX + listW, listY + listH, 0x40000000);
        g.fill(detailX, detailY, detailX + detailW, detailY + detailH, 0x40000000);

        int maxVisible = listH / ROW;
        listScroll = Mth.clamp(listScroll, 0, Math.max(0, entries.size() - maxVisible));
        for (int i = 0; i < maxVisible; i++) {
            int idx = i + listScroll;
            if (idx >= entries.size()) {
                break;
            }
            BcdErrorPanel.ErrorEntry e = entries.get(idx);
            int y = listY + 2 + i * ROW;
            int color = idx == selected ? 0xFFFFFF50 : 0xE0E0E0;
            String line = e.time() + " " + firstLine(e.title());
            g.drawString(BcdFont.get(), clip(line, listW - 6), listX + 3, y, color, false);
        }

        if (!entries.isEmpty() && selected < entries.size()) {
            BcdErrorPanel.ErrorEntry e = entries.get(selected);
            List<String> wrapped = wrap(e.translated() + "\n----\n" + e.detail(), detailW - 8);
            int contentH = wrapped.size() * 9;
            detailScroll = Mth.clamp(detailScroll, 0, Math.max(0, contentH - detailH + 4));
            int y = detailY + 2 - detailScroll;
            for (String line : wrapped) {
                if (y > detailY + detailH) {
                    break;
                }
                if (y >= detailY - 8) {
                    g.drawString(BcdFont.get(), clip(line, detailW - 6), detailX + 4, y, 0xE0E0E0, false);
                }
                y += 9;
            }
        } else {
            g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.error.empty"),
                    detailX + detailW / 2, listY + listH / 2, 0x808080);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= listX && mouseX <= listX + listW && mouseY >= listY && mouseY <= listY + listH) {
            listScroll -= (int) delta;
            return true;
        }
        if (mouseX >= detailX && mouseX <= detailX + detailW && mouseY >= detailY && mouseY <= detailY + detailH) {
            detailScroll -= (int) delta * 9;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= py && mouseY <= py + 15
                && mouseX >= px && mouseX <= px + panelW - 16) {
            dragging = true;
            dragOffX = (int) (mouseX - px);
            dragOffY = (int) (mouseY - py);
            return true;
        }
        if (button == 0 && mouseX >= listX && mouseX <= listX + listW
                && mouseY >= listY && mouseY <= listY + listH) {
            int idx = ((int) mouseY - listY - 2) / ROW + listScroll;
            if (idx >= 0) {
                selected = idx;
                detailScroll = 0;
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging) {
            px = Math.max(2, Math.min(this.width - panelW - 2, (int) mouseX - dragOffX));
            py = Math.max(2, Math.min(this.height - 70, (int) mouseY - dragOffY));
            for (AbstractWidget w : new AbstractWidget[]{copyBtn, clearBtn, closeBtn}) {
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

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    private String clip(String s, int width) {
        if (BcdFont.get().width(s) <= width) {
            return s;
        }
        int keep = (width - 8) / 6;
        return s.length() > keep ? s.substring(0, keep) + "..." : s;
    }

    private List<String> wrap(String text, int width) {
        List<String> out = new ArrayList<>();
        for (String raw : text.split("\n", -1)) {
            out.addAll(BcdFont.get().split(Component.literal(raw), width).stream()
                    .map(fcs -> {
                        StringBuilder sb = new StringBuilder();
                        fcs.accept((i, style, cp) -> {
                            sb.appendCodePoint(cp);
                            return true;
                        });
                        return sb.toString();
                    })
                    .toList());
        }
        return out;
    }

    @Override
    public void onClose() {
        BcdErrorPanel.markRead();
        this.minecraft.setScreen(parent);
    }
}
