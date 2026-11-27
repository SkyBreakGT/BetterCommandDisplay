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

// 系统消息 / 指令树双入口监听，加上发送管线的最后一道闸门
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    // 每个连接一个实例；改写后重入发送时要跳过过滤，否则会无限套娃。
    // 用实例字段而不是静态字段：Mixin 不合并静态初始化块，静态 ThreadLocal 会是 null
    @Unique
    private boolean bcd$filtering;

    // 系统消息入口：聊天区消息与指令报错覆盖条都从这里进报错面板，作为 ChatListener 之外的兜底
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

    // 换服时指令树刷新，重新生成服务器词库与可用性标注
    @Inject(method = "handleCommands", at = @At("TAIL"))
    private void bcd$watchCommands(ClientboundCommandsPacket packet, CallbackInfo ci) {
        try {
            BcdRuntimeWatcher.onCommands();
        } catch (Throwable ignored) {
        }
    }

    // 输入管线闸门：所有指令与聊天最终都会走 sendCommand / sendChat，
    // 在这里统一跑开放 API 的发送前过滤器，并广播"已发送"事件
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
            // 过滤器/监听器异常一律放行原消息，不能因为扩展出错让玩家发不出话
        }
    }
}
