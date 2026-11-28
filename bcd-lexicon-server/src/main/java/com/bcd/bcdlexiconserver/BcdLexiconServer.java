package com.bcd.bcdlexiconserver;

import com.mojang.logging.LogUtils;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;

// BetterCommandDisplay 的服务端配套模组：玩家登录时把服务器词库 JSON 原文推给客户端。
// 通道名、协议版本、消息索引必须和客户端主模组（BcdNetwork）完全一致
@Mod(BcdLexiconServer.MOD_ID)
public class BcdLexiconServer {
    public static final String MOD_ID = "bcd_lexicon_server";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static final String PROTOCOL_VERSION = "1";
    private static final int MAX_BYTES = 1_048_576;

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("bettercommanddisplay", "lexicon_push"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    public BcdLexiconServer() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, ServerConfig.SPEC);
        // 只发包不收包：encoder 用和服务端一致的写串格式，decoder/handler 仅为满足注册
        CHANNEL.registerMessage(0, String.class,
                (String s, FriendlyByteBuf buf) -> buf.writeUtf(s, MAX_BYTES),
                buf -> buf.readUtf(MAX_BYTES),
                (s, ctx) -> ctx.get().setPacketHandled(true));
        LOGGER.info("[BCD-Server] 词库下发模组已加载");
    }

    @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class Events {
        private Events() {
        }

        @SubscribeEvent
        public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
            if (!(event.getEntity() instanceof ServerPlayer sp)) {
                return;
            }
            String content = ServerConfig.loadLexicon();
            if (content == null) {
                return;
            }
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), content);
            LOGGER.info("[BCD-Server] 已向 {} 推送词库（{} 字节）",
                    sp.getGameProfile().getName(), content.getBytes(StandardCharsets.UTF_8).length);
        }
    }
}
