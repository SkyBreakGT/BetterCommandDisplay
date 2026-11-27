package com.bcd.bettercommanddisplay.suggest;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

// 搜索点击权重：记录每个词条在搜索栏里被点选的次数，用于排序加成。
// 存成 config/bettercommanddisplay/search_weights.json，纯本地统计，可随时删除重建
public final class BcdSearchWeights {
    // 搜索列表在渲染线程读取，写盘放到后台线程，避免点击一次就同步写一次磁盘
    private static final Map<String, Integer> COUNTS = new ConcurrentHashMap<>();
    private static final Gson GSON = new Gson();
    private static boolean loaded = false;
    // 版本号：每次记录点击后自增，搜索列表据此判断缓存是否需要重算
    private static volatile int version = 0;
    private static final ScheduledExecutorService SAVE = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "BCD-Weights");
        t.setDaemon(true);
        return t;
    });
    private static ScheduledFuture<?> pendingSave = null;

    private BcdSearchWeights() {
    }

    public static int version() {
        return version;
    }

    public static boolean enabled() {
        return BcdConfig.SEARCH_CLICK_WEIGHT.get();
    }

    public static int count(String key) {
        ensureLoaded();
        return key == null ? 0 : COUNTS.getOrDefault(key.toLowerCase(Locale.ROOT), 0);
    }

    public static void record(String key) {
        if (!enabled() || key == null || key.isBlank()) {
            return;
        }
        ensureLoaded();
        COUNTS.merge(key.toLowerCase(Locale.ROOT), 1, (a, b) -> Math.min(1_000_000, a + b));
        version++;
        scheduleSave();
    }

    // 使用频率来源之一：玩家实际发送的指令。
    // 只统计能对上词库的第一段，避免把聊天内容与参数也灌进权重表
    public static void recordInput(String text) {
        if (!enabled() || text == null || text.isBlank()) {
            return;
        }
        String t = text.trim();
        if (!t.startsWith("/")) {
            return;
        }
        t = t.substring(1);
        int sp = t.indexOf(' ');
        String head = sp > 0 ? t.substring(0, sp) : t;
        if (head.isBlank()) {
            return;
        }
        try {
            String key = head.toLowerCase(Locale.ROOT);
            com.bcd.bettercommanddisplay.lexicon.LexiconEntry e =
                    com.bcd.bettercommanddisplay.lexicon.LexiconManager.lookup(key);
            if (e == null) {
                // 词库 key 通常带前导 /，而发送前已经剥掉了斜杠
                e = com.bcd.bettercommanddisplay.lexicon.LexiconManager.lookup("/" + key);
            }
            if (e != null) {
                record(e.key());
            }
        } catch (Throwable ignored) {
            // 词库尚未加载时直接跳过，不影响发送
        }
    }

    // 排序权重模式：0=匹配度 1=使用频率 2=混合
    public static int mode() {
        try {
            int m = com.bcd.bettercommanddisplay.config.BcdConfig.SEARCH_WEIGHT_MODE.get();
            return m < 0 || m > 2 ? 2 : m;
        } catch (Throwable t) {
            return 2;
        }
    }

    // 连续点击只留最后一次写盘：攒 800ms 合并成一次序列化 + 原子替换
    private static void scheduleSave() {
        synchronized (COUNTS) {
            if (pendingSave != null) {
                pendingSave.cancel(false);
            }
            pendingSave = SAVE.schedule(BcdSearchWeights::flush, 800, TimeUnit.MILLISECONDS);
        }
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        // 首次访问时若后台还没读完，直接当空权重处理，不阻塞渲染线程；
        // 下次写入前会再读一次（record 里调用 ensureLoaded，那时通常已加载完）
        if (loadStarted) {
            return;
        }
        preload();
    }

    private static volatile boolean loadStarted = false;

    // 启动时异步读取权重文件，避免首次搜索时同步读盘卡渲染
    public static void preload() {
        if (loadStarted || loaded) {
            return;
        }
        loadStarted = true;
        com.bcd.bettercommanddisplay.client.BcdExecutors.runIo(() -> {
            try {
                Path p = path();
                if (Files.exists(p)) {
                    String json = Files.readString(p, StandardCharsets.UTF_8);
                    Map<String, Double> raw = GSON.fromJson(json, new TypeToken<Map<String, Double>>() {
                    }.getType());
                    if (raw != null) {
                        raw.forEach((k, v) -> COUNTS.put(k.toLowerCase(Locale.ROOT), v.intValue()));
                    }
                }
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 读取搜索权重失败，按空权重继续：{}", e.getMessage());
            } finally {
                loaded = true;
            }
        });
    }

    private static void flush() {
        try {
            Path p = path();
            Files.createDirectories(p.getParent());
            // 原子替换：权重文件高频重写，直接覆盖写一半崩溃会变成损坏 JSON
            Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(COUNTS), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, p, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 写入搜索权重失败：{}", e.getMessage());
        }
    }

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("bettercommanddisplay").resolve("search_weights.json");
    }
}
