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

    protected LlmSettingsScreen(Screen parent) {
        super(Component.literal("AI 节点设置"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        reloadData();
        int cx = this.width / 2;
        int left = cx - 155;
        int y = 52;
        int shown = 0;
        for (EndpointConfig cfg : configs) {
            if (shown >= MAX_ROWS) {
                break;
            }
            final String id = cfg.id();
            String label = (cfg.enabled() ? "● " : "○ ") + cfg.id()
                    + " · " + (cfg.model().isEmpty() ? "未填模型" : cfg.model())
                    + " · key " + (cfg.hasKey() ? "已配置" : "未配置");
            Button b = Button.builder(Component.literal(label), btn -> {
                if (ProviderRegistry.toggleEnabled(id)) {
                    this.rebuildWidgets();
                }
            }).bounds(left, y, 310, 20).build();
            addRenderableWidget(b);
            y += ROW_H;
            shown++;
        }
        if (configs.isEmpty()) {
            Button none = Button.builder(Component.literal("还没有节点，先在配置文件里添加"), b -> {
            }).bounds(left, y, 310, 20).build();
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
                }).bounds(left, y, 150, 20).build());
        addRenderableWidget(Button.builder(
                Component.literal("本地代理: " + (com.bcd.llmaddon.provider.ProxyServer.running() ? "开" : "关")), b -> {
                    boolean on = com.bcd.llmaddon.provider.ProxyServer.toggle();
                    b.setMessage(Component.literal("本地代理: " + (on ? "开" : "关")));
                }).bounds(left + 160, y, 150, 20).build());
        y += ROW_H;
        int by = this.height - 52;
        addRenderableWidget(Button.builder(Component.literal("打开配置目录"), b ->
                        Util.getPlatform().openFile(ProviderRegistry.configFile().getParent().toFile()))
                .bounds(left, by, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("重新加载"), b -> {
            BcdChatApi.reload();
            reloadData();
            this.rebuildWidgets();
        }).bounds(left + 160, by, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"), b -> onClose())
                .bounds(left, this.height - 28, 310, 20).build());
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
        g.drawCenteredString(this.font, this.title, this.width / 2, 20, 0xFFFFFF);
        String hint = chain.isEmpty() ? "当前没有启用的节点，AI 功能会自动回退到本地搜索" : "路由链：" + chain;
        g.drawCenteredString(this.font, hint, this.width / 2, 34, 0xAAAAAA);
        g.drawCenteredString(this.font, "点击条目切换启用状态；key 请通过 apiKeyEnv 环境变量提供",
                this.width / 2, this.height - 68, 0x808080);
        g.drawCenteredString(this.font, "代理: " + com.bcd.llmaddon.provider.ProxyServer.status()
                        + "（127.0.0.1，供其它模组接入）",
                this.width / 2, this.height - 82, 0x707070);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }
}
