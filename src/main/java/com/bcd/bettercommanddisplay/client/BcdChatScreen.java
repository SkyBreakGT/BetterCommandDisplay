package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;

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

    public Screen returnScreen() {
        return parent;
    }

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
        }
        Screen back = screen instanceof BcdChatScreen bcd ? bcd.parent : null;
        return new BcdChatScreen(value, back);
    }
}

