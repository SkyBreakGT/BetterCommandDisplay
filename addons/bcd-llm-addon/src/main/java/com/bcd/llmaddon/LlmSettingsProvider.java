package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdSettingsProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class LlmSettingsProvider implements BcdSettingsProvider {

    @Override
    public String id() {
        return "bcd_llm_addon:nodes";
    }

    @Override
    public Component title() {
        return Component.literal("AI 节点设置");
    }

    @Override
    public void openSettings(Screen parent) {
        Minecraft.getInstance().setScreen(new LlmSettingsScreen(parent));
    }
}
