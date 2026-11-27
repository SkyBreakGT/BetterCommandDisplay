package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.client.BcdErrorPanel;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 系统消息总入口：聊天区消息与指令报错覆盖条都从这里过。
// Forge 的 ClientChatReceivedEvent 对覆盖条报错（overlay=true）不触发，报错面板因此收不到实时报错
@Mixin(net.minecraft.client.multiplayer.chat.ChatListener.class)
public class ChatListenerMixin {
    @Inject(method = "handleSystemMessage(Lnet/minecraft/network/chat/Component;Z)V", at = @At("HEAD"))
    private void bcd$inspectSystem(Component message, boolean overlay, CallbackInfo ci) {
        try {
            BcdErrorPanel.inspectChatMessage(message.getString());
        } catch (Throwable ignored) {
            // 服务端下发的文本不可信：解析/翻译出错绝不能影响聊天消息的正常投递
        }
    }
}
