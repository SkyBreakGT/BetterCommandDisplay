package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class BcdFavorites {
    private BcdFavorites() {
    }

    private static final Gson GSON = new Gson();
    private static final Set<String> KEYS = new LinkedHashSet<>();
    private static volatile boolean loaded = false;
    private static volatile boolean dirty = false;

    private static Path file() {
        return LexiconManager.lexiconDir().resolve("favorites.json");
    }

    public static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        BcdExecutors.runIo(() -> {
            try {
                Path p = file();
                if (Files.exists(p)) {
                    String json = Files.readString(p, StandardCharsets.UTF_8);
                    List<String> raw = GSON.fromJson(json, new TypeToken<List<String>>() {
                    }.getType());
                    if (raw != null) {
                        synchronized (KEYS) {
                            for (String k : raw) {
                                if (k != null && !k.isBlank()) {
                                    KEYS.add(k.toLowerCase(Locale.ROOT));
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 读取收藏列表失败：{}", e.getMessage());
            }
        });
    }

    public static boolean isFavorite(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        synchronized (KEYS) {
            return KEYS.contains(key.toLowerCase(Locale.ROOT));
        }
    }

    public static Set<String> snapshot() {
        synchronized (KEYS) {
            return new java.util.HashSet<>(KEYS);
        }
    }

    public static boolean toggle(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        String k = key.toLowerCase(Locale.ROOT);
        boolean nowFav;
        synchronized (KEYS) {
            if (KEYS.contains(k)) {
                KEYS.remove(k);
                nowFav = false;
            } else {
                KEYS.add(k);
                nowFav = true;
            }
        }
        dirty = true;
        save();
        return nowFav;
    }

    public static List<String> all() {
        synchronized (KEYS) {
            return new ArrayList<>(KEYS);
        }
    }

    public static int count() {
        synchronized (KEYS) {
            return KEYS.size();
        }
    }

    private static void save() {
        BcdExecutors.runIo(() -> {
            if (!dirty) {
                return;
            }
            dirty = false;
            List<String> snapshot;
            synchronized (KEYS) {
                snapshot = new ArrayList<>(KEYS);
            }
            try {
                Path p = file();
                Files.createDirectories(p.getParent());
                Path tmp = p.resolveSibling("favorites.json.tmp");
                Files.writeString(tmp, GSON.toJson(snapshot), StandardCharsets.UTF_8);
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 写入收藏列表失败：{}", e.toString());
            }
        });
    }
}
