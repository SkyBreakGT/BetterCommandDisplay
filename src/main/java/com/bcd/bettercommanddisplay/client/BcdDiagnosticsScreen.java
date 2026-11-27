package com.bcd.bettercommanddisplay.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

// 开发者诊断页：实时展示 BcdMetrics 采集的性能指标，便于定位卡顿/内存问题。
// 数据每帧重算（BcdMetrics.snapshot() 开销极小），无需刷新按钮。
public class BcdDiagnosticsScreen extends Screen {
    private final Screen parent;

    public BcdDiagnosticsScreen(Screen parent) {
        super(Component.literal("BCD 开发者诊断"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        addRenderableWidget(Button.builder(Component.literal("重置指标"), b -> BcdMetrics.reset())
                .bounds(cx - 155, this.height - 30, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(cx + 5, this.height - 30, 150, 20).build());
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        super.renderBackground(g);
        // 半透明深色遮罩，与设置页风格一致
        g.fill(0, 0, this.width, this.height, 0xF0101014);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(BcdFont.get(), this.title, this.width / 2, 12, 0xFFFF55);
        g.drawCenteredString(BcdFont.get(), "指标每帧自动刷新", this.width / 2, 26, 0x808080);

        BcdMetrics.Snapshot s = BcdMetrics.snapshot();
        int x = this.width / 2 - 160;
        int y = 48;
        int lineH = 14;

        // 词库加载
        row(g, x, y, "词库加载次数", String.valueOf(s.lexiconLoadCount)); y += lineH;
        row(g, x, y, "词库加载平均耗时", s.lexiconLoadAvgMs + " ms"); y += lineH;
        row(g, x, y, "词库加载上次耗时", s.lexiconLoadLastMs + " ms"); y += lineH;
        row(g, x, y, "词库词条数", String.valueOf(s.lexiconEntries)); y += lineH + 6;

        // 搜索耗时
        row(g, x, y, "搜索次数", String.valueOf(s.searchCount)); y += lineH;
        row(g, x, y, "搜索平均耗时", s.searchAvgUs + " μs"); y += lineH;
        row(g, x, y, "搜索最大耗时", s.searchMaxUs + " μs"); y += lineH;
        row(g, x, y, "搜索 p95 耗时", s.searchP95Us + " μs"); y += lineH + 6;

        // # 建议
        row(g, x, y, "# 建议命中", String.valueOf(s.hashSuggestHits)); y += lineH + 6;

        // GC
        row(g, x, y, "GC 次数", String.valueOf(s.gcCount)); y += lineH;
        row(g, x, y, "GC 总耗时", s.gcTimeMs + " ms"); y += lineH + 6;

        // 内存
        row(g, x, y, "已用内存", s.usedMemMb + " MB"); y += lineH;
        row(g, x, y, "最大内存", s.maxMemMb + " MB"); y += lineH + 6;

        // 线程
        row(g, x, y, "BCD 线程数", String.valueOf(s.activeThreads));
    }

    private void row(GuiGraphics g, int x, int y, String label, String value) {
        g.drawString(BcdFont.get(), label, x, y, 0xAAAAAA);
        g.drawString(BcdFont.get(), value, x + 160, y, 0xFFFFFF);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }
}
