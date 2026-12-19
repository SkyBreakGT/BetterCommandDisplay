package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;

public final class BcdMemoryGuard {
    private BcdMemoryGuard() {
    }

    private static volatile long lowThresholdMb = 128;
    private static volatile long cachedFreeMb = 1024;
    private static volatile long lastSampleMs = 0;
    private static final long SAMPLE_INTERVAL_MS = 1000;

    public static void setLowThresholdMb(long mb) {
        lowThresholdMb = Math.max(32, mb);
    }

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

    public static boolean canAfford(long estimateMb) {
        return freeMb() - estimateMb > lowThresholdMb;
    }

    public static boolean isLow() {
        return freeMb() <= lowThresholdMb;
    }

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
        return Math.min(defaultCap, 2L * 1024 * 1024);
    }

    public static boolean allowSearchIndex(int entryCount) {
        long estimateMb = (long) entryCount * 2 / 1024;
        return canAfford(estimateMb);
    }

    public static boolean allowImageDecode(int widthPx, int heightPx) {
        long estimateMb = (long) widthPx * heightPx * 4 / (1024 * 1024);
        return canAfford(estimateMb);
    }

    public static void reportSkip(String operation, long estimateMb) {
        BetterCommandDisplay.LOGGER.warn("[BCD] 内存紧张，跳过 {}（需要约 {} MiB，剩余 {} MiB）",
                operation, estimateMb, freeMb());
    }
}
