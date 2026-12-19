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
        BcdCompat.init();
        long threshold = BcdPerf.lowEnd() ? 96 : 128;
        BcdMemoryGuard.setLowThresholdMb(threshold);
        long delay = 0;
        try {
            if (BcdPerf.isAndroid()) {
                delay = 6000;
            }
        } catch (Throwable ignored) {
        }
        LexiconManager.preloadAsync(delay);
        startPackLoad();
        try {
            if (com.bcd.bettercommanddisplay.config.BcdConfig.CORPUS_ENABLED.get()
                    && com.bcd.bettercommanddisplay.corpus.BcdCorpusLoader.exists()) {
                com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.rebuildAsync();
            }
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 语料索引初始化失败：{}", t.toString());
        }
        com.bcd.bettercommanddisplay.suggest.BcdSearchWeights.preload();
        com.bcd.bettercommanddisplay.api.BcdApi.addSentListener(
                msg -> com.bcd.bettercommanddisplay.suggest.BcdSearchWeights.recordInput(msg.text()));
        BcdChatTranslate.install();
        BcdFavorites.load();
        BcdErrorPanel.installUncaughtHandler();
        Runtime.getRuntime().addShutdownHook(new Thread(BcdExecutors::shutdown, "BCD-Shutdown"));
    }

    @SubscribeEvent
    public static void onRegisterReloadListeners(net.minecraftforge.client.event.RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new BcdFont.ReloadHook());
    }

    private ClientSetup() {
    }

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

    @Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    static final class WorldEvents {
        private WorldEvents() {
        }

        @SubscribeEvent
        static void onLogout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
            try {
                BcdMacroExecutor.clearVars();
                BcdEntityHighlight.clear();
            } catch (Throwable ignored) {
            }
        }

        @SubscribeEvent
        static void onClientTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
            if (event.phase == net.minecraftforge.event.TickEvent.Phase.END) {
                try {
                    BcdEntityHighlight.tick();
                } catch (Throwable ignored) {
                }
            }
        }

        @SubscribeEvent
        static void onChatTranslate(net.minecraftforge.client.event.ClientChatReceivedEvent event) {
            BcdChatTranslate.onIncoming(event);
        }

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
            }
        }
    }
}
