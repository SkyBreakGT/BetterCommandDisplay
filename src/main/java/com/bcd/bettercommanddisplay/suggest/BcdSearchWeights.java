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

public final class BcdSearchWeights {
    private static final Map<String, Integer> COUNTS = new ConcurrentHashMap<>();
    private static final Gson GSON = new Gson();
    private static boolean loaded = false;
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
                e = com.bcd.bettercommanddisplay.lexicon.LexiconManager.lookup("/" + key);
            }
            if (e != null) {
                record(e.key());
            }
        } catch (Throwable ignored) {
        }
    }

    public static int mode() {
        try {
            int m = com.bcd.bettercommanddisplay.config.BcdConfig.SEARCH_WEIGHT_MODE.get();
            return m < 0 || m > 2 ? 2 : m;
        } catch (Throwable t) {
            return 2;
        }
    }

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
        if (loadStarted) {
            return;
        }
        preload();
    }

    private static volatile boolean loadStarted = false;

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
