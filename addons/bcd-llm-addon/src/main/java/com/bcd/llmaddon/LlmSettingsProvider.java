package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdSettingsProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

// 通过主分支的被动注册机制向 BCD 配置界面登记一个「AI 节点」入口。
// 主分支不知道这个类的存在，只认 BcdSettingsProvider 接口；
// 本扩展没装时主分支的拓展包区域保持空态，两边完全解耦。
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
