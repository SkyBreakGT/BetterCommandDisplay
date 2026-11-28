package com.bcd.bettercommanddisplay.network;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.client.BcdExecutors;
import com.bcd.bettercommanddisplay.client.LexiconExporter;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Supplier;

// 双端词库下发：服务端配套模组经该通道把词库 JSON 原文推给客户端，客户端落盘为 server-<地址>.json 并重载。
// 通道名、协议版本、消息索引必须和服务端模组完全一致；消息就是一条 UTF 字符串（词库文件原文）
public final class BcdNetwork {
    private static final String PROTOCOL_VERSION = "1";
    private static final int MAX_BYTES = 1_048_576;

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("bettercommanddisplay", "lexicon_push"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    private BcdNetwork() {
    }

    public static void register() {
        CHANNEL.registerMessage(0, String.class,
                (String s, FriendlyByteBuf buf) -> buf.writeUtf(s, MAX_BYTES),
                buf -> buf.readUtf(MAX_BYTES),
                BcdNetwork::handle);
    }

    private static void handle(String content, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> receive(content));
        ctx.setPacketHandled(true);
    }

    // 已回到客户端主线程；把 IO + 重载丢到后台，避免卡帧
    private static void receive(String content) {
        BcdExecutors.runIo(() -> {
            try {
                doApply(content);
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 服务端词库处理失败：{}", t.toString());
            }
        });
    }

    private static void doApply(String content) throws Exception {
        if (content == null || content.isBlank()) {
            return;
        }
        // 编码层已按字符数限长，这里再按字节数拦一道，防止恶意服务端塞超大词库
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 服务端下发的词库超过 1 MiB，已拒绝");
            return;
        }
        LexiconLoader.LexiconFile f = LexiconLoader.parseFile(content, "server-push.json");
        if (f.entries().isEmpty()) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 服务端下发的词库没有可用条目，已忽略");
            return;
        }
        String tag = currentServerTag();
        Path file = LexiconManager.sourceFileOf("server-" + tag);
        if (file == null) {
            return;
        }
        String cname = f.cname() == null || f.cname().isBlank() ? "服务器下发" : f.cname();
        LexiconExporter.writeTo(file, "server-" + tag, cname, f.entries(), f.author());
        LexiconManager.reload();
        int n = f.entries().size();
        BetterCommandDisplay.LOGGER.info("[BCD] 已接收服务端词库 {} 条，落盘为 server-{}.json", n, tag);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.execute(() -> mc.player.displayClientMessage(
                    Component.literal("[BCD] 服务端词库已更新，共 " + n + " 条"), false));
        }
    }

    // 当前服务器地址归一化为文件名后缀（单机回退 local）
    private static String currentServerTag() {
        Minecraft mc = Minecraft.getInstance();
        net.minecraft.client.multiplayer.ServerData data = mc.getCurrentServer();
        if (mc.hasSingleplayerServer() || data == null || data.ip == null) {
            return "local";
        }
        return data.ip.replaceAll("[^a-zA-Z0-9.-]", "_").toLowerCase(Locale.ROOT);
    }
}
