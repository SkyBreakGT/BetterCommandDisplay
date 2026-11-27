package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        // 第三方模组兼容检测（渲染管线替换/聊天改版/内存优化/输入法），必须在任何渲染前完成
        BcdCompat.init();
        // 内存红线阈值：低配机器放宽一些，避免误跳过词库加载
        long threshold = BcdPerf.lowEnd() ? 96 : 128;
        BcdMemoryGuard.setLowThresholdMb(threshold);
        // 安卓 / FCL 上先让游戏本体完成加载，6 秒后再读词库；
        // 期间玩家打开聊天会自动提前加载，不影响正常使用
        long delay = 0;
        try {
            if (BcdPerf.isAndroid()) {
                delay = 6000;
            }
        } catch (Throwable ignored) {
            // 平台判定失败时按 PC 处理，直接预加载
        }
        LexiconManager.preloadAsync(delay);
        // bcd-pack 离线包：packs/ 目录存在时才起后台线程装配（绝大多数玩家没有该目录，零开销）。
        // 装配出新生效词库时再触发一次 reload，保证首次启动也能用上包里的内容
        startPackLoad();
        // 语料索引：corpus/ 目录存在时才在后台分块建索引，否则直接跳过
        try {
            if (com.bcd.bettercommanddisplay.config.BcdConfig.CORPUS_ENABLED.get()
                    && com.bcd.bettercommanddisplay.corpus.BcdCorpusLoader.exists()) {
                com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.rebuildAsync();
            }
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 语料索引初始化失败：{}", t.toString());
        }
        // 搜索权重后台预读，避免首次搜索时同步读盘卡渲染
        com.bcd.bettercommanddisplay.suggest.BcdSearchWeights.preload();
        // 使用频率统计：玩家实际发送的指令也计入权重（与搜索栏点击一起构成"使用频率"）
        com.bcd.bettercommanddisplay.api.BcdApi.addSentListener(
                msg -> com.bcd.bettercommanddisplay.suggest.BcdSearchWeights.recordInput(msg.text()));
        // 聊天翻译：注册发送前过滤器（仅当配置开启且扩展包提供翻译服务时才会真正生效）
        BcdChatTranslate.install();
        // 收藏指令列表异步加载
        BcdFavorites.load();
        BcdErrorPanel.installUncaughtHandler();
        // 游戏退出时干净关闭线程池，给挂起的写盘操作 2 秒刷盘时间，
        // 避免权重/宏文件写到一半被强制中断导致损坏。
        // Forge 1.20.1 没有 FMLClientStoppedEvent，用 JVM shutdown hook 兜底
        Runtime.getRuntime().addShutdownHook(new Thread(BcdExecutors::shutdown, "BCD-Shutdown"));
    }

    // 换资源包 / F3+T 后字体表会被重建，清掉 BcdFont 的缓存避免继续用已释放的字形贴图
    @SubscribeEvent
    public static void onRegisterReloadListeners(net.minecraftforge.client.event.RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new BcdFont.ReloadHook());
    }

    private ClientSetup() {
    }

    // 后台装配 bcd-pack 离线包。失败只记日志：离线包是可选内容，不能影响主流程启动
    private static void startPackLoad() {
        try {
            if (!com.bcd.bettercommanddisplay.config.BcdConfig.PACKS_ENABLED.get()) {
                return;
            }
            if (!java.nio.file.Files.isDirectory(com.bcd.bettercommanddisplay.lexicon.BcdPackLoader.packDir())) {
                return;
            }
            Thread t = new Thread(() -> {
                try {
                    int written = com.bcd.bettercommanddisplay.lexicon.BcdPackLoader.loadAll();
                    if (written > 0) {
                        com.bcd.bettercommanddisplay.lexicon.LexiconManager.reload();
                    }
                } catch (Throwable ex) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 离线包装配失败：{}", ex.toString());
                }
            }, "BCD-PackLoad");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 离线包初始化失败：{}", t.toString());
        }
    }

    // 退出世界时清掉宏变量：坐标类变量跨世界复用会指向错误位置
    @Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    static final class WorldEvents {
        private WorldEvents() {
        }

        @SubscribeEvent
        static void onLogout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
            try {
                BcdMacroExecutor.clearVars();
                // 实体高亮缓存的是上个世界的 EntityType，换世界后必须清掉
                BcdEntityHighlight.clear();
            } catch (Throwable ignored) {
                // 登出清理是可选动作，异常不能影响退出流程
            }
        }

        // 筛选器实体高亮：只在聊天输入变化时重算，逐帧开销就是一次字符串比较
        @SubscribeEvent
        static void onClientTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
            if (event.phase == net.minecraftforge.event.TickEvent.Phase.END) {
                try {
                    BcdEntityHighlight.tick();
                } catch (Throwable ignored) {
                    // 实体高亮是纯视觉功能，任何异常都不能影响主循环
                }
            }
        }

        // 聊天翻译：按配置模式翻译他人消息（保留/替换原文），动作栏消息不翻
        @SubscribeEvent
        static void onChatTranslate(net.minecraftforge.client.event.ClientChatReceivedEvent event) {
            BcdChatTranslate.onIncoming(event);
        }

        // 全局 TTS 播报：只在开关打开时才取消息文本，关闭状态下零额外开销。
        // 1.20.1 Forge 把事件拆成 System / Player 两个子类，isOverlay() 只在 System 上有：
        // 动作栏消息（overlay=true）不播报，避免每 tick 刷动作栏时语音不停
        @SubscribeEvent
        static void onChat(net.minecraftforge.client.event.ClientChatReceivedEvent event) {
            if (event instanceof net.minecraftforge.client.event.ClientChatReceivedEvent.System sys
                    && sys.isOverlay()) {
                return;
            }
            try {
                if (!com.bcd.bettercommanddisplay.config.BcdConfig.TTS_ENABLED.get()) {
                    return;
                }
                String self = null;
                net.minecraft.client.multiplayer.ClientLevel level =
                        net.minecraft.client.Minecraft.getInstance().level;
                if (level != null && net.minecraft.client.Minecraft.getInstance().player != null) {
                    self = net.minecraft.client.Minecraft.getInstance().player.getGameProfile().getName();
                }
                BcdTts.speakChat(event.getMessage().getString(), self);
            } catch (Throwable ignored) {
                // 语音是可选功能：任何异常都不能影响聊天消息本身
            }
        }
    }
}
