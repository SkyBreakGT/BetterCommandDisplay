package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.client.BcdErrorPanel;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(net.minecraft.client.multiplayer.chat.ChatListener.class)
public class ChatListenerMixin {
    @Inject(method = "handleSystemMessage(Lnet/minecraft/network/chat/Component;Z)V", at = @At("HEAD"))
    private void bcd$inspectSystem(Component message, boolean overlay, CallbackInfo ci) {
        try {
            BcdErrorPanel.inspectChatMessage(message.getString());
        } catch (Throwable ignored) {
        }
    }
}
