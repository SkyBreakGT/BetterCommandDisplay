package com.bcd.llmaddon;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.nio.file.Files;
import java.nio.file.Path;

// 客户端入口：
// 1) /bcdllm download|status|reload 三个子指令；没装模型时进世界会发一条可点击的「一键下载」提示
// 2) 下载进度走动作栏，里程碑与结果走聊天栏，全部切回客户端线程再更新界面
@Mod.EventBusSubscriber(modid = BcdLlmAddon.MOD_ID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class LlmClientEvents {
    // 每个游戏会话只提示一次，避免反复刷屏
    private static boolean prompted = false;

    private LlmClientEvents() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterClientCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("bcdllm")
                .then(Commands.literal("download").executes(ctx -> {
                    startDownload();
                    return 1;
                }))
                .then(Commands.literal("status").executes(ctx -> {
                    printStatus();
                    return 1;
                }))
                .then(Commands.literal("reload").executes(ctx -> {
                    if (!BgeSemanticProvider.isReady()) {
                        chat("§e[BCD] 还没有模型文件，先执行 §b/bcdllm download");
                        return 0;
                    }
                    BgeSemanticProvider.reload();
                    chat("§b[BCD] 正在重新加载语义模型…");
                    return 1;
                }))
                // 只输 /bcdllm 时等同于 status
                .executes(ctx -> {
                    printStatus();
                    return 1;
                });
        event.getDispatcher().register(root);
    }

    // 进世界时若缺模型，给一条可点击的一键下载提示
    @SubscribeEvent
    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        if (prompted) {
            return;
        }
        prompted = true;
        // 同进程已有 onnxruntime.dll（如 Verity 的 sherpa-onnx）时扩展会主动停用，
        // 这时提示下载模型没有意义，直接说明原因
        String host = OrtConflict.knownHost();
        if (host != null) {
            chat("§e[BCD] 检测到 " + host + " 已加载 ONNX Runtime，语义检索扩展已自动停用（避免原生库冲突）");
            return;
        }
        if (BgeSemanticProvider.isReady()) {
            return;
        }
        Component msg = Component.literal("§e[BCD] 已安装语义检索扩展，但缺少模型文件。")
                .append(Component.literal("§b§n[一键下载]")
                        .withStyle(s -> s
                                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/bcdllm download"))
                                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                        Component.literal("约 24 MB，来自 hf-mirror.com / huggingface.co")))))
                .append(Component.literal(" §7或手动放入 config/bettercommanddisplay/llm/"));
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.gui.getChat().addMessage(msg));
    }

    private static void startDownload() {
        // 原生库冲突时下载了也用不了，别让玩家白等 24 MB
        String host = OrtConflict.knownHost();
        if (host != null && !Boolean.getBoolean("bcd.llm.ignoreOrtConflict")) {
            chat("§c[BCD] 检测到 " + host + " 已加载 ONNX Runtime，语义扩展无法启用，已取消下载");
            return;
        }
        if (ModelDownloader.isRunning()) {
            chat("§e[BCD] 模型正在下载中，稍等…");
            return;
        }
        chat("§b[BCD] 开始下载语义模型（model.onnx + vocab.txt）…");
        ModelDownloader.startAsync(LlmClientEvents::progress, ok -> {
            if (ok) {
                chat("§a[BCD] 模型下载完成，正在后台加载");
            } else {
                chat("§c[BCD] 模型下载失败，可重试 §b/bcdllm download");
            }
        });
    }

    // 下载线程回调：百分比走动作栏，其它状态走聊天栏
    private static void progress(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (text.startsWith("下载中")) {
            mc.execute(() -> mc.gui.setOverlayMessage(Component.literal("§b[BCD] " + text), false));
        } else {
            chat("§b[BCD] " + text);
        }
    }

    private static void printStatus() {
        Path dir = BgeSemanticProvider.dir();
        boolean ready = BgeSemanticProvider.isReady();
        chat("§b[BCD] 语义模型目录：§f" + dir);
        chat("§b[BCD] 模型文件：" + (ready ? "§a已就绪" : "§c缺失")
                + " §7(model.onnx " + sizeOf(BgeSemanticProvider.modelFile())
                + " / vocab.txt " + sizeOf(BgeSemanticProvider.vocabFile()) + ")");
        String host = OrtConflict.knownHost();
        if (host != null) {
            chat("§b[BCD] 原生库冲突：§c" + host + " §7已加载 ONNX Runtime，语义检索已停用");
        }
        if (ready) {
            if (BgeSemanticProvider.active()) {
                chat("§b[BCD] 推理引擎：§a已加载");
            } else if (BgeSemanticProvider.isLoading()) {
                chat("§b[BCD] 推理引擎：§e正在加载向量索引…");
            } else if (!BgeSemanticProvider.lastError().isEmpty()) {
                chat("§b[BCD] 推理引擎：§c加载失败 §7" + BgeSemanticProvider.lastError());
            }
        }
        if (ModelDownloader.isRunning()) {
            chat("§b[BCD] 下载状态：§e进行中");
        }
        if (!ready) {
            chat("§b[BCD] 输入 §f/bcdllm download §b一键下载，或手动放置文件");
        }
    }

    private static String sizeOf(Path p) {
        try {
            if (!Files.isRegularFile(p)) {
                return "无";
            }
            long bytes = Files.size(p);
            return bytes >= 1024 * 1024 ? (bytes / 1024 / 1024) + " MB" : (bytes / 1024) + " KB";
        } catch (Exception e) {
            return "?";
        }
    }

    private static void chat(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.gui.getChat().addMessage(Component.literal(text)));
    }
}
