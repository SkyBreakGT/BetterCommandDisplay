package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;

import java.util.Locale;

// 性能模式：安卓（FCL 等启动器）与超低配机器自动降开销。
// 只影响"怎么画、什么时候算"，不删任何功能；设置里可强制开/关
public final class BcdPerf {
    private static Boolean android = null;
    // 自动识别的原始结果单独缓存：强制 PC/安卓 只是覆盖它，不能把识别结果本身改掉
    private static Boolean detected = null;
    private static int androidMode = Integer.MIN_VALUE;
    private static int cachedMode = Integer.MIN_VALUE;
    private static boolean cachedLowEnd = false;

    private BcdPerf() {
    }

    // 平台判定：配置里可手动强制 PC / 安卓，覆盖自动识别（模组误判时玩家能自己纠正）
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

    // 安卓的 JVM 里没有 android.os.Build，按系统属性判断：os.name 含 android，
    // 或 Linux + ARM（桌面 ARM 极少，按安卓处理）。
    // FCL/Pojav 的部分版本会伪装成普通 Linux，再补环境变量与 os.version 判定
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
            // FCL / PojavLauncher 的运行环境通常带 ANDROID_ROOT / ANDROID_DATA
            if (System.getenv("ANDROID_ROOT") != null || System.getenv("ANDROID_DATA") != null
                    || System.getenv("POJAV_HOME") != null || System.getenv("FCL_VERSION") != null) {
                return true;
            }
        } catch (Throwable ignored) {
            // 安全沙箱里 getenv 可能被拒，退回系统属性判断
        }
        return os.contains("linux") && (arch.startsWith("aarch64") || arch.startsWith("arm"));
    }

    // 0=自动 1=关闭 2=强制开启；自动判定：安卓 / 双核以内 / 堆内存不足 1.5G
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

    // 搜索候选上限：语义排序是纯 CPU 计算，低配机器上缩小候选集明显更顺
    public static int searchLimit() {
        return lowEnd() ? 240 : 600;
    }
}
