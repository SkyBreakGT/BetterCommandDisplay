package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

public final class BcdCopy {
    private BcdCopy() {
    }

    public static void copy(String raw, boolean stripStar) {
        String text = clean(raw, stripStar);
        if (text.isEmpty()) {
            return;
        }
        if (!com.bcd.bettercommanddisplay.api.BcdApi.safeCopyToClipboard(text)) {
            return;
        }
        feedback(text);
        BetterCommandDisplay.LOGGER.info("[BCD] 点击复制（{} 字符）", text.length());
    }

    public static void feedback(String text) {
        Minecraft mc = Minecraft.getInstance();
        try {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        } catch (Throwable ignored) {
        }
        try {
            String preview = text.length() > 60 ? text.substring(0, 60) + "..." : text;
            SystemToast.add(mc.getToasts(), SystemToast.SystemToastIds.PERIODIC_NOTIFICATION,
                    Component.translatable("toast.bcd.copied"), Component.literal(preview));
        } catch (Throwable ignored) {
        }
    }

    public static String clean(String raw, boolean stripStar) {
        String text = BcdInputSanitizer.clean(raw);
        if (stripStar) {
            while (text.startsWith("*")) {
                text = text.substring(1).trim();
            }
        }
        return text;
    }
}
