package com.bcd.bettercommanddisplay.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// 常用界面文案缓存：浮动框每帧都要画几十个标签，逐帧 Component.translatable(...).getString()
// 会反复走语言表查找并产生大量临时对象。这里按当前语言缓存，切语言时整表清空。
// 读取走 ConcurrentHashMap 无锁快路径，避免每帧几十次 synchronized 抢锁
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

    // 带一个参数的模板文案：参数通常只有很少几种取值，同样缓存
    public static String get(String key, Object arg) {
        refreshLang();
        String cacheKey = key + '|' + arg;
        String v = CACHE.get(cacheKey);
        if (v != null) {
            return v;
        }
        return CACHE.computeIfAbsent(cacheKey, k -> Component.translatable(key, arg).getString());
    }

    // 当前界面语言代码：其它缓存（如词库归属标签）据此判断是否需要整体失效
    public static String lang() {
        return currentLang();
    }

    private static void refreshLang() {
        String cur = currentLang();
        if (cur.equals(lang)) {
            return;
        }
        // 切语言才清空；双重检查避免每帧都进同步块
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
