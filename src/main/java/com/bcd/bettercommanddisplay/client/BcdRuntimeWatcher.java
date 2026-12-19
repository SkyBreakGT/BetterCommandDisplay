package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class BcdRuntimeWatcher {
    private static final long MIN_INTERVAL_MS = 3000;
    private static long lastRun = 0;
    private static final Set<String> handled = new HashSet<>();

    private BcdRuntimeWatcher() {
    }

    public static void reset() {
        handled.clear();
        lastRun = 0;
    }

    public static void onCommands() {
        long now = System.currentTimeMillis();
        if (now - lastRun < MIN_INTERVAL_MS) {
            return;
        }
        lastRun = now;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null || mc.hasSingleplayerServer()
                || !BcdTemplateGenerator.isDone()) {
            return;
        }
        String tag = LexiconExporter.currentServerTag();
        if (tag == null) {
            return;
        }
        try {
            Set<String> vanilla = BcdTemplateGenerator.vanillaRoots();
            java.util.List<String> fresh = new ArrayList<>();
            for (CommandNode<SharedSuggestionProvider> node : mc.getConnection().commands.getRoot().getChildren()) {
                if (!(node instanceof LiteralCommandNode)) {
                    continue;
                }
                String name = node.getName().toLowerCase(Locale.ROOT);
                String handledKey = tag + '|' + name;
                if (vanilla.contains(name) || handled.contains(handledKey)
                        || LexiconManager.lookup("/" + name) != null) {
                    continue;
                }
                handled.add(handledKey);
                fresh.add(name);
            }
            if (fresh.isEmpty()) {
                return;
            }
            fresh.sort(Comparator.naturalOrder());
            final String fileTag = tag;
            final java.util.List<String> toAppend = fresh;
            Thread t = new Thread(() -> {
                try {
                    int added = appendToServerFile(fileTag, toAppend);
                    if (added <= 0) {
                        return;
                    }
                    LexiconManager.reload();
                    String sample = String.join("、", toAppend.subList(0, Math.min(3, toAppend.size())));
                    BetterCommandDisplay.LOGGER.info("[BCD] 检测到运行时新指令 {} 条（{}），已补入服务器词库模板",
                            added, sample);
                    Minecraft client = Minecraft.getInstance();
                    client.execute(() -> {
                        if (client.player != null) {
                            client.player.displayClientMessage(Component.literal("[BCD] 检测到 " + added
                                    + " 条新指令（/" + sample.replace("、", "、/") + "），已补入服务器词库模板，可在词库编辑器补释义")
                                    .withStyle(ChatFormatting.GOLD), false);
                        }
                    });
                } catch (Exception e) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 运行时新指令检测失败：{}", e.toString());
                }
            }, "BCD-RuntimeCmd");
            t.setDaemon(true);
            t.start();
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 运行时新指令检测失败：{}", e.toString());
        }
    }

    private static int appendToServerFile(String tag, java.util.List<String> fresh) throws Exception {
        Path file = LexiconManager.lexiconDir().resolve("server-" + tag + ".json");
        Map<String, LexiconEntry> old = new LinkedHashMap<>();
        String cname = "服务器指令";
        if (Files.exists(file)) {
            LexiconLoader.LexiconFile f = LexiconLoader.load(file);
            if (!f.cname().isBlank()) {
                cname = f.cname();
            }
            for (LexiconEntry e : f.entries()) {
                old.put(e.key().toLowerCase(Locale.ROOT), e);
            }
        }
        int added = 0;
        for (String name : fresh) {
            if (old.putIfAbsent("/" + name,
                    new LexiconEntry("/" + name, "", "command", java.util.List.of(), java.util.List.of(), "")) == null) {
                added++;
            }
        }
        if (added > 0) {
            LexiconExporter.writeTo(file, "server-" + tag, cname, new ArrayList<>(old.values()), null);
        }
        return added;
    }
}
