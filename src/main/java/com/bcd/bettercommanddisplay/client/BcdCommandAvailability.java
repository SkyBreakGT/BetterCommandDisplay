package com.bcd.bettercommanddisplay.client;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.SharedSuggestionProvider;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

// 词条可用性检测：词库指令根词是否存在于当前服务器的指令树。
// 指令树按连接缓存，换服/掉线后引用变化自动重建；不在世界里返回 null（不标注）
public final class BcdCommandAvailability {
    private static CommandDispatcher<SharedSuggestionProvider> lastTree = null;
    private static final Map<String, Boolean> CACHE = new HashMap<>();

    private BcdCommandAvailability() {
    }

    // true=服务器可用 false=服务器无此指令 null=无法判定（不在世界）
    public static Boolean available(String key) {
        if (!key.startsWith("/")) {
            return null;
        }
        String root = key.substring(1);
        int sp = root.indexOf(' ');
        if (sp > 0) {
            root = root.substring(0, sp);
        }
        if (root.isEmpty()) {
            return null;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientPacketListener conn = player != null ? player.connection : null;
        if (conn == null) {
            return null;
        }
        CommandDispatcher<SharedSuggestionProvider> tree = conn.getCommands();
        if (tree != lastTree) {
            lastTree = tree;
            CACHE.clear();
        }
        String rootLower = root.toLowerCase(Locale.ROOT);
        return CACHE.computeIfAbsent(rootLower, r -> tree.getRoot().getChild(r) != null);
    }
}
