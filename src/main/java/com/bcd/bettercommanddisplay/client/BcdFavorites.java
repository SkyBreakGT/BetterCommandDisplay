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

// 收藏指令：把常用指令 key 持久化到 favorites.json，搜索面板可按「收藏」筛选，
// 输入 / 时收藏项置顶。读写都在后台线程，不阻塞渲染。
public final class BcdFavorites {
    private BcdFavorites() {
    }

    private static final Gson GSON = new Gson();
    // 用 LinkedHashSet 保序 + 去重，收藏顺序即用户点击顺序
    private static final Set<String> KEYS = new LinkedHashSet<>();
    private static volatile boolean loaded = false;
    private static volatile boolean dirty = false;

    private static Path file() {
        return LexiconManager.lexiconDir().resolve("favorites.json");
    }

    // 启动时异步加载；ensureLoaded 保证首次调用前一定读完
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

    // 一次性返回收藏 key 的小写集合副本：suggest/search 遍历词库时逐词条调用 isFavorite
    // 会产生数千次加锁，改为先取快照再用 HashSet 查，把 N 次锁降到 1 次
    public static Set<String> snapshot() {
        synchronized (KEYS) {
            return new java.util.HashSet<>(KEYS);
        }
    }

    // 切换收藏状态，返回切换后是否为收藏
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

    // 异步写盘；短时间内多次 toggle 只写一次（dirty 标志 + 后台单线程串行）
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
