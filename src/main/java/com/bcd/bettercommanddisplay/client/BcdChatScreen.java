package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;

// 带来源界面的聊天屏：从词库浏览、设置或任意界面跳转过来时，
// ESC / 安卓返回键关闭聊天会回到来源界面；直接发送指令仍按原版回游戏
public class BcdChatScreen extends ChatScreen {
    private final Screen parent;

    public BcdChatScreen(String initial, Screen parent) {
        super(initial);
        this.parent = parent;
    }

    @Override
    public void onClose() {
        if (parent == null) {
            super.onClose();
            return;
        }
        Minecraft.getInstance().setScreen(parent);
    }

    // 供子界面（NBT 生成器等）继续沿用当前返回链
    public Screen returnScreen() {
        return parent;
    }

    // 返回聊天时用：setScreen 会重新 init 聊天屏，直接复用旧实例会把用户输入重置成构造参数。
    // 这里读取旧输入框内容，新建一个保留输入与返回来源的聊天屏；非聊天屏原样返回
    public static Screen restore(Screen screen) {
        if (!(screen instanceof ChatScreen chat)) {
            return screen;
        }
        String value = "";
        try {
            EditBox box = ((ChatScreenAccessor) chat).bcd$input();
            if (box != null) {
                value = box.getValue();
            }
        } catch (Throwable ignored) {
            // 取不到输入时按空内容恢复，不影响界面跳转
        }
        Screen back = screen instanceof BcdChatScreen bcd ? bcd.parent : null;
        return new BcdChatScreen(value, back);
    }
}

