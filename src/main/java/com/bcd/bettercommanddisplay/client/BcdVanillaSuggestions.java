package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.Rect2i;

public final class BcdVanillaSuggestions {
    private static Rect2i frameRect;

    private BcdVanillaSuggestions() {
    }

    private static final int MAX_LIFT = 40;

    public static int inputLift() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen instanceof ChatScreen chat) {
                EditBox input = ((ChatScreenAccessor) chat).bcd$input();
                if (input != null) {
                    int lift = mc.getWindow().getGuiScaledHeight() - 12 - input.getY();
                    return Math.min(MAX_LIFT, Math.max(0, lift));
                }
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    public static void noteFrame(Rect2i rect) {
        frameRect = rect;
    }

    public static Rect2i current() {
        return frameRect;
    }

    public static void endFrame() {
        frameRect = null;
    }
}
