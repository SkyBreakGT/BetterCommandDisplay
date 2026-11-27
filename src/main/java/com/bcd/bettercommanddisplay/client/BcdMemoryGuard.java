package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;

// 内存红线：词库加载、搜索索引构建、图片解码等大内存操作前先检查剩余堆内存，
// 不足时直接放弃/降级，避免触发 Full GC 甚至 OOM 把游戏带崩。
// 判定用 max - total + free（已分配但未用的也算可回收），比单看 free 更准。
public final class BcdMemoryGuard {
    private BcdMemoryGuard() {
    }

    // 剩余可用内存低于这个阈值（MiB）就判定为紧张
    private static volatile long lowThresholdMb = 128;
    // 后台线程周期性采样，避免每次调用都跑 Runtime（虽然不贵，但逐帧查没必要）
    private static volatile long cachedFreeMb = 1024;
    private static volatile long lastSampleMs = 0;
    private static final long SAMPLE_INTERVAL_MS = 1000;

    public static void setLowThresholdMb(long mb) {
        lowThresholdMb = Math.max(32, mb);
    }

    // 当前剩余可用内存（MiB）
    public static long freeMb() {
        long now = System.currentTimeMillis();
        if (now - lastSampleMs < SAMPLE_INTERVAL_MS) {
            return cachedFreeMb;
        }
        lastSampleMs = now;
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        long free = rt.maxMemory() - used;
        cachedFreeMb = free / (1024 * 1024);
        return cachedFreeMb;
    }

    // 剩余内存是否足够执行一个需要 estimateMb 的操作
    public static boolean canAfford(long estimateMb) {
        return freeMb() - estimateMb > lowThresholdMb;
    }

    public static boolean isLow() {
        return freeMb() <= lowThresholdMb;
    }

    // 词库加载前调用：返回建议的单文件体积上限（字节）。
    // 内存越紧张上限越低，保证多文件加起来不会把堆撑爆。
    public static long lexiconFileCapBytes(long defaultCap) {
        long free = freeMb();
        if (free >= 512) {
            return defaultCap;
        }
        if (free >= 256) {
            return defaultCap / 2;
        }
        if (free >= 128) {
            return defaultCap / 4;
        }
        // 极紧张：只允许很小的文件
        return Math.min(defaultCap, 2L * 1024 * 1024);
    }

    // 搜索索引构建前调用：内存不足时返回 false，调用方应继续使用全表扫描兜底
    public static boolean allowSearchIndex(int entryCount) {
        // 每条词条索引大约占 0.5~2KB（Trie + 倒排），按上限估
        long estimateMb = (long) entryCount * 2 / 1024;
        return canAfford(estimateMb);
    }

    // 图片解码前调用：返回是否允许解码。图片解码位图占 宽*高*4 字节
    public static boolean allowImageDecode(int widthPx, int heightPx) {
        long estimateMb = (long) widthPx * heightPx * 4 / (1024 * 1024);
        return canAfford(estimateMb);
    }

    // 记录一次因内存不足而放弃的操作，便于排查
    public static void reportSkip(String operation, long estimateMb) {
        BetterCommandDisplay.LOGGER.warn("[BCD] 内存紧张，跳过 {}（需要约 {} MiB，剩余 {} MiB）",
                operation, estimateMb, freeMb());
    }
}
