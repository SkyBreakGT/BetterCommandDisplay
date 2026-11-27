package com.bcd.bettercommanddisplay.mixin;

import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ChatComponent.class)
public interface ChatComponentInvoker {
    @Invoker("screenToChatX")
    double bcd$chatX(double screenX);

    @Invoker("screenToChatY")
    double bcd$chatRow(double screenY);

    @Invoker("getMessageLineIndexAt")
    int bcd$lineIndexAt(double chatX, double chatRow);

    @Invoker("getScale")
    double bcd$scale();

    @Invoker("getLineHeight")
    int bcd$lineHeight();

    @Invoker("getLinesPerPage")
    int bcd$linesPerPage();
}
