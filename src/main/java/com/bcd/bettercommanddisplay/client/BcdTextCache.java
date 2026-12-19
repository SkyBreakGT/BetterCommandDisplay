package com.bcd.bettercommanddisplay.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class BcdTextCache {
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();
    private static volatile String lang = null;

    private BcdTextCache() {
    }

    public static String get(String key) {
        refreshLang();
        String v = CACHE.get(key);
        if (v != null) {
            return v;
        }
        return CACHE.computeIfAbsent(key, k -> Component.translatable(k).getString());
    }

    public static String get(String key, Object arg) {
        refreshLang();
        String cacheKey = key + '|' + arg;
        String v = CACHE.get(cacheKey);
        if (v != null) {
            return v;
        }
        return CACHE.computeIfAbsent(cacheKey, k -> Component.translatable(key, arg).getString());
    }

    public static String lang() {
        return currentLang();
    }

    private static void refreshLang() {
        String cur = currentLang();
        if (cur.equals(lang)) {
            return;
        }
        synchronized (CACHE) {
            if (!cur.equals(lang)) {
                CACHE.clear();
                lang = cur;
            }
        }
    }

    private static String currentLang() {
        try {
            String code = Minecraft.getInstance().getLanguageManager().getSelected();
            return code == null ? "" : code;
        } catch (Throwable ignored) {
            return "";
        }
    }
}
