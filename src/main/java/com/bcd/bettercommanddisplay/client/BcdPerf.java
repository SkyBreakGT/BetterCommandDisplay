package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;

import java.util.Locale;

public final class BcdPerf {
    private static Boolean android = null;
    private static Boolean detected = null;
    private static int androidMode = Integer.MIN_VALUE;
    private static int cachedMode = Integer.MIN_VALUE;
    private static boolean cachedLowEnd = false;

    private BcdPerf() {
    }

    public static boolean isAndroid() {
        int mode = 0;
        try {
            mode = BcdConfig.PLATFORM_MODE.get();
        } catch (Exception ignored) {
        }
        if (mode == androidMode && android != null) {
            return android;
        }
        if (detected == null) {
            detected = detectAndroid();
        }
        boolean result = mode == 2 || (mode == 0 && detected);
        androidMode = mode;
        android = result;
        BetterCommandDisplay.LOGGER.info("[BCD] 平台模式：{}（配置 {}，自动识别 {}）",
                result ? "安卓/触摸" : "PC/键鼠",
                mode == 0 ? "自动" : mode == 1 ? "强制 PC" : "强制安卓", detected ? "安卓" : "PC");
        return result;
    }

    private static boolean detectAndroid() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String version = System.getProperty("os.version", "").toLowerCase(Locale.ROOT);
        String vendor = (System.getProperty("java.vendor", "") + " "
                + System.getProperty("java.vm.vendor", "")).toLowerCase(Locale.ROOT);
        if (os.contains("android") || version.contains("android") || vendor.contains("android")) {
            return true;
        }
        try {
            if (System.getenv("ANDROID_ROOT") != null || System.getenv("ANDROID_DATA") != null
                    || System.getenv("POJAV_HOME") != null || System.getenv("FCL_VERSION") != null) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return os.contains("linux") && (arch.startsWith("aarch64") || arch.startsWith("arm"));
    }

    public static boolean lowEnd() {
        int mode;
        try {
            mode = BcdConfig.PERF_MODE.get();
        } catch (Exception e) {
            return false;
        }
        if (mode == cachedMode) {
            return cachedLowEnd;
        }
        int cores = Runtime.getRuntime().availableProcessors();
        long maxMb = Runtime.getRuntime().maxMemory() / (1024 * 1024);
        boolean low = mode == 2 || (mode == 0 && (isAndroid() || cores <= 2 || maxMb < 1536));
        cachedMode = mode;
        cachedLowEnd = low;
        BetterCommandDisplay.LOGGER.info("[BCD] 性能模式：{}（模式 {}，安卓 {}，CPU {} 核，最大堆 {} MB）",
                low ? "开启" : "关闭", mode, isAndroid(), cores, maxMb);
        return low;
    }

    public static int searchLimit() {
        return lowEnd() ? 240 : 600;
    }
}
