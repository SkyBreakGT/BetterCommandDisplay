package com.bcd.llmaddon;

import com.bcd.llmaddon.provider.BcdChatApi;
import com.bcd.llmaddon.provider.EndpointConfig;
import com.bcd.llmaddon.provider.ProviderRegistry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.Util;

import java.util.List;

public final class LlmSettingsScreen extends Screen {

    private static final int ROW_H = 24;
    private static final int MAX_ROWS = 8;

    private final Screen parent;
    private List<EndpointConfig> configs = List.of();
    private String chain = "";
    private int hiddenCount;

    protected LlmSettingsScreen(Screen parent) {
        super(Component.literal("AI 节点设置"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        reloadData();
        int panelW = Math.min(310, Math.max(160, this.width - 8));
        int left = (this.width - panelW) / 2;
        int gap = 10;
        int colW = (panelW - gap) / 2;
        int rowLimit = Math.max(1, (this.height - 154) / ROW_H);
        int maxRows = Math.min(MAX_ROWS, rowLimit);
        int y = 52;
        int shown = 0;
        hiddenCount = 0;
        for (EndpointConfig cfg : configs) {
            if (shown >= maxRows) {
                hiddenCount++;
                continue;
            }
            final String id = cfg.id();
            String label = (cfg.enabled() ? "● " : "○ ") + cfg.id()
                    + " · " + (cfg.model().isEmpty() ? "未填模型" : cfg.model())
                    + " · key " + (cfg.hasKey() ? "已配置" : "未配置");
            Button b = Button.builder(Component.literal(label), btn -> {
                if (ProviderRegistry.toggleEnabled(id)) {
                    this.rebuildWidgets();
                }
            }).bounds(left, y, panelW, 20).build();
            addRenderableWidget(b);
            y += ROW_H;
            shown++;
        }
        if (configs.isEmpty()) {
            Button none = Button.builder(Component.literal("还没有节点，先在配置文件里添加"), b -> {
            }).bounds(left, y, panelW, 20).build();
            none.active = false;
            addRenderableWidget(none);
            y += ROW_H;
        }
        boolean transOn = com.bcd.llmaddon.provider.LlmTranslateProvider.instance().enabled();
        addRenderableWidget(Button.builder(
                Component.literal("聊天翻译: " + (transOn ? "开" : "关")), b -> {
                    var lp = com.bcd.llmaddon.provider.LlmTranslateProvider.instance();
                    lp.setEnabled(!lp.enabled());
                    b.setMessage(Component.literal("聊天翻译: " + (lp.enabled() ? "开" : "关")));
                }).bounds(left, y, colW, 20).build());
        addRenderableWidget(Button.builder(
                Component.literal("本地代理: " + (com.bcd.llmaddon.provider.ProxyServer.running() ? "开" : "关")), b -> {
                    boolean on = com.bcd.llmaddon.provider.ProxyServer.toggle();
                    b.setMessage(Component.literal("本地代理: " + (on ? "开" : "关")));
                }).bounds(left + colW + gap, y, colW, 20).build());
        y += ROW_H;
        int by = this.height - 52;
        addRenderableWidget(Button.builder(Component.literal("打开配置目录"), b ->
                        Util.getPlatform().openFile(ProviderRegistry.configFile().getParent().toFile()))
                .bounds(left, by, colW, 20).build());
        addRenderableWidget(Button.builder(Component.literal("重新加载"), b -> {
            BcdChatApi.reload();
            reloadData();
            this.rebuildWidgets();
        }).bounds(left + colW + gap, by, colW, 20).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left, this.height - 28, panelW, 20).build());
    }

    private void reloadData() {
        try {
            configs = ProviderRegistry.configs();
            chain = BcdChatApi.describeRoutes();
        } catch (Throwable t) {
            configs = List.of();
            chain = "";
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        drawFit(g, this.title.getString(), 20, 0xFFFFFF);
        String hint = chain.isEmpty() ? "当前没有启用的节点，AI 功能会自动回退到本地搜索" : "路由链：" + chain;
        if (hiddenCount > 0) {
            hint = "还有 " + hiddenCount + " 个节点未显示 · " + hint;
        }
        drawFit(g, hint, 34, 0xAAAAAA);
        if (this.height >= 190) {
            drawFit(g, "点击条目切换启用状态；key 请通过 apiKeyEnv 环境变量提供", this.height - 68, 0x808080);
            drawFit(g, "代理: " + com.bcd.llmaddon.provider.ProxyServer.status()
                    + "（127.0.0.1，供其它模组接入）", this.height - 82, 0x707070);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawFit(GuiGraphics g, String text, int y, int color) {
        String s = text == null ? "" : text;
        int maxW = Math.max(20, this.width - 8);
        if (this.font.width(s) > maxW) {
            while (s.length() > 1 && this.font.width(s + "...") > maxW) {
                s = s.substring(0, s.length() - 1);
            }
            s = s + "...";
        }
        g.drawCenteredString(this.font, s, this.width / 2, y, color);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }
}
