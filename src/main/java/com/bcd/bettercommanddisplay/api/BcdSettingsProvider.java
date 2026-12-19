package com.bcd.bettercommanddisplay.api;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public interface BcdSettingsProvider {

    String id();

    Component title();

    void openSettings(Screen parent);
}
