package com.bcd.bettercommanddisplay.client;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.SharedSuggestionProvider;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class BcdCommandAvailability {
    private static CommandDispatcher<SharedSuggestionProvider> lastTree = null;
    private static final Map<String, Boolean> CACHE = new HashMap<>();

    private BcdCommandAvailability() {
    }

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
