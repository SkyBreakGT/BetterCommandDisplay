package com.bcd.bettercommanddisplay.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;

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
