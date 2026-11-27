package com.bcd.bettercommanddisplay.api;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

// 拓展包设置入口（v7.0 被动注册机制）。
// 拓展包在加载时调用 BcdApi.registerSettingsProvider 注册自身，主分支配置界面
// 遍历注册表为每个实现动态生成一个按钮；点击时主分支用 try-catch 包住调用，
// 拓展包抛异常只会记一条日志，不会把主分支配置界面带崩。
// 实现要求：openSettings 必须是幂等且快速的（只创建界面，不做网络/磁盘重活）。
public interface BcdSettingsProvider {

    // 稳定唯一标识，建议用模组 id 或 "模组id:功能名"；重复注册时后注册的覆盖先注册的
    String id();

    // 配置界面按钮文案
    Component title();

    // 打开拓展包自己的设置界面；parent 供返回时使用
    void openSettings(Screen parent);
}
