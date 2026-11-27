package com.bcd.bettercommanddisplay.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;

// 跨平台文件操作：PC 端直接调系统文件管理器打开目录；
// 安卓/FCL 没有可用的系统文件管理器入口，回退为把绝对路径复制到剪贴板并提示玩家
public final class BcdPlatform {
    private BcdPlatform() {
    }

    public static void openFolder(Path path) {
        String abs = path.toAbsolutePath().toString();
        boolean opened = false;
        try {
            net.minecraft.Util.getPlatform().openFile(path.toFile());
            opened = true;
        } catch (Exception ignored) {
        }
        // 安卓上 openFile 往往不抛异常但也没有实际动作，一律复制路径兜底
        if (!opened || BcdPerf.isAndroid()) {
            copyAndToast(abs);
        }
    }

    private static void copyAndToast(String path) {
        Minecraft mc = Minecraft.getInstance();
        try {
            mc.keyboardHandler.setClipboard(path);
        } catch (Exception ignored) {
        }
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(
                        Component.literal("[BCD] 当前平台无法直接打开目录，路径已复制到剪贴板：" + path), false);
            }
        });
    }
}
