package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.BcdPackLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID,
        bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class BcdClientCommands {

    private BcdClientCommands() {
    }

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("bcd")
                .then(Commands.literal("reload")
                        .then(Commands.literal("all").executes(ctx -> reloadAll(ctx.getSource())))
                        .then(Commands.literal("lexicon").executes(ctx -> reloadLexicon(ctx.getSource())))
                        .then(Commands.literal("packs").executes(ctx -> reloadPacks(ctx.getSource())))
                        .then(Commands.literal("corpus").executes(ctx -> reloadCorpus(ctx.getSource())))
                        .executes(ctx -> reloadAll(ctx.getSource())))
                .then(Commands.literal("packs").executes(ctx -> reloadPacks(ctx.getSource())))
                .then(Commands.literal("corpus")
                        .then(Commands.argument("query", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                .executes(ctx -> searchCorpus(ctx.getSource(),
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "query"))))));
    }

    private static int searchCorpus(CommandSourceStack source, String query) {
        java.util.List<com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.Hit> hits =
                com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.search(query, 5);
        if (hits.isEmpty()) {
            int size = com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.size();
            source.sendSuccess(() -> Component.literal(size == 0
                    ? "[BCD] 语料索引为空：把 .md/.txt/.json 放进 config/bettercommanddisplay/corpus/"
                    : "[BCD] 没有命中（索引 " + size + " 块）"), false);
            return 0;
        }
        for (com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.Hit h : hits) {
            Component line = Component.literal("[" + h.score() + "] " + h.chunk().preview(160));
            source.sendSuccess(() -> line, false);
        }
        return hits.size();
    }

    private static int reloadCorpus(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("[BCD] 正在重建语料索引…"), false);
        Minecraft mc = Minecraft.getInstance();
        BcdExecutors.runIo(() -> {
            com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.rebuild();
            int size = com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.size();
            notify(mc, source, size == 0
                    ? "[BCD] 语料索引为空（corpus 目录没有可读文件）"
                    : "[BCD] 语料索引已重建：" + size + " 块");
        });
        return 1;
    }

    private static int reloadAll(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("[BCD] 正在重载词库与离线包…"), false);
        Minecraft mc = Minecraft.getInstance();
        BcdExecutors.runIo(() -> {
            int written = 0;
            try {
                written = BcdPackLoader.loadAll();
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 离线包装配失败：{}", t.toString());
            }
            LexiconManager.reload();
            try {
                if (com.bcd.bettercommanddisplay.config.BcdConfig.CORPUS_ENABLED.get()) {
                    com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.rebuild();
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 语料重建失败：{}", t.toString());
            }
            notify(mc, source, written > 0
                    ? "[BCD] 已重载：" + written + " 个离线包词库 + 全部词库"
                    : "[BCD] 词库已重载（离线包无变化）");
        });
        return 1;
    }

    private static int reloadLexicon(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("[BCD] 正在重载词库…"), false);
        Minecraft mc = Minecraft.getInstance();
        BcdExecutors.runLexicon(() -> {
            LexiconManager.reload();
            notify(mc, source, "[BCD] 词库已重载");
        });
        return 1;
    }

    private static int reloadPacks(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("[BCD] 正在装配离线包…"), false);
        Minecraft mc = Minecraft.getInstance();
        BcdExecutors.runIo(() -> {
            int written;
            try {
                written = BcdPackLoader.loadAll();
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 离线包装配失败：{}", t.toString());
                notify(mc, source, "[BCD] 离线包装配失败：" + t);
                return;
            }
            if (written > 0) {
                LexiconManager.reload();
            }
            notify(mc, source, written > 0
                    ? "[BCD] 已装配 " + written + " 个离线包词库并重载"
                    : "[BCD] 离线包无变化");
        });
        return 1;
    }

    private static void notify(Minecraft mc, CommandSourceStack source, String message) {
        try {
            mc.execute(() -> source.sendSuccess(() -> Component.literal(message), false));
        } catch (Throwable ignored) {
        }
    }
}
