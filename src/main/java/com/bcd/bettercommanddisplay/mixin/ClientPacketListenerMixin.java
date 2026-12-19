package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.client.BcdErrorPanel;
import com.bcd.bettercommanddisplay.client.BcdRuntimeWatcher;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @Unique
    private boolean bcd$filtering;

    @Inject(method = "handleSystemChat", at = @At("TAIL"))
    private void bcd$inspectSystemChat(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        try {
            Component content = packet.content();
            if (content != null) {
                BcdErrorPanel.inspectChatMessage(content.getString());
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = "handleCommands", at = @At("TAIL"))
    private void bcd$watchCommands(ClientboundCommandsPacket packet, CallbackInfo ci) {
        try {
            BcdRuntimeWatcher.onCommands();
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true)
    private void bcd$filterCommand(String command, CallbackInfo ci) {
        bcd$handle(command, true, ci);
    }

    @Inject(method = "sendChat", at = @At("HEAD"), cancellable = true)
    private void bcd$filterChat(String message, CallbackInfo ci) {
        bcd$handle(message, false, ci);
    }

    @Unique
    private void bcd$handle(String text, boolean command, CallbackInfo ci) {
        if (bcd$filtering) {
            return;
        }
        try {
            if (BcdApi.hasPreSendFilters()) {
                String out = BcdApi.runPreSendFilters(text, command);
                if (out == null) {
                    ci.cancel();
                    return;
                }
                if (!out.equals(text)) {
                    bcd$filtering = true;
                    try {
                        ClientPacketListener self = (ClientPacketListener) (Object) this;
                        if (command) {
                            self.sendCommand(out);
                        } else {
                            self.sendChat(out);
                        }
                    } finally {
                        bcd$filtering = false;
                    }
                    ci.cancel();
                    return;
                }
            }
            BcdApi.fireSent(text, command);
        } catch (Throwable ignored) {
        }
    }
}
