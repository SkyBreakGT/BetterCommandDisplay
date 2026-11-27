package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.Rect2i;

// 原版补全建议列表的位置追踪：SuggestionsList 每帧渲染时记录矩形，
// 翻译条据此避让（建议在场时画到列表上方，不在场时贴输入框上沿）
public final class BcdVanillaSuggestions {
    private static Rect2i frameRect;

    private BcdVanillaSuggestions() {
    }

    // 位移上限：其它聊天模组可能把输入框挪得很高，位移全量跟随会把建议列表顶出屏幕外
    private static final int MAX_LIFT = 40;

    // 输入框相对原版贴屏底位置上移的像素（0 = 未上移或不在聊天界面）。
    // 原版建议列表与指令报错条都以屏幕底边为锚点，必须按此值同步上移才能继续贴着输入框上方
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
            // 其它模组改写聊天界面导致取不到输入框时按未上移处理，不影响渲染
        }
        return 0;
    }

    public static void noteFrame(Rect2i rect) {
        frameRect = rect;
    }

    // 本帧原版建议列表矩形；null = 不在场
    public static Rect2i current() {
        return frameRect;
    }

    // 每帧渲染层用完后清理，残留矩形不会带到下一帧
    public static void endFrame() {
        frameRect = null;
    }
}
