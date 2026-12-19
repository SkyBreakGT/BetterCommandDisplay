package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import net.minecraftforge.fml.ModList;

public final class BcdCompat {
    private BcdCompat() {
    }

    public static volatile Boolean optifine;
    public static volatile Boolean embeddium;
    public static volatile Boolean sodium;
    public static volatile Boolean rubidium;
    public static volatile Boolean vulkanmod;
    public static volatile Boolean oculus;
    public static volatile Boolean iris;
    public static volatile Boolean optifabric;

    public static volatile Boolean immediatelyfast;
    public static volatile Boolean modernfix;

    public static volatile Boolean chatplus;
    public static volatile Boolean harmonize;
    public static volatile Boolean nochatreports;

    public static volatile Boolean baritone;
    public static volatile Boolean meteorclient;

    public static volatile Boolean ferritecore;

    public static volatile Boolean modernui;

    public static volatile Boolean imblocker;

    public static volatile Boolean onnxHost;

    private static volatile boolean inited = false;

    public static void init() {
        if (inited) {
            return;
        }
        optifine = detectOptifine();
        embeddium = isLoaded("embeddium");
        sodium = isLoaded("sodium");
        rubidium = isLoaded("rubidium");
        vulkanmod = isLoaded("vulkanmod");
        oculus = isLoaded("oculus");
        iris = isLoaded("irisshaders") || isLoaded("iris");
        optifabric = isLoaded("optifabric");
        immediatelyfast = isLoaded("immediatelyfast");
        modernfix = isLoaded("modernfix");
        chatplus = isLoaded("chatplus");
        harmonize = isLoaded("harmonize");
        nochatreports = isLoaded("nochatreports");
        baritone = isLoaded("baritone") || isLoaded("baritoe");
        meteorclient = isLoaded("meteorclient");
        ferritecore = isLoaded("ferritecore");
        modernui = isLoaded("modernui");
        imblocker = isLoaded("imblocker") || isLoaded("im_blocker");
        onnxHost = isLoaded("verity") || isLoaded("sherpa_onnx") || isLoaded("sherpaonnx");
        inited = true;
        BetterCommandDisplay.LOGGER.info("[BCD] 兼容检测完成：Optifine={} Embeddium={} Sodium={} Rubidium={} "
                        + "Vulkan={} Oculus={} Iris={} ImmediatelyFast={} ModernFix={} "
                        + "ChatPlus={} Harmonize={} NoChatReports={} Baritone={} Meteor={} "
                        + "FerriteCore={} ModernUI={} IMBlocker={} OnnxHost={}",
                optifine, embeddium, sodium, rubidium, vulkanmod, oculus, iris, immediatelyfast, modernfix,
                chatplus, harmonize, nochatreports, baritone, meteorclient, ferritecore, modernui, imblocker,
                onnxHost);
    }

    public static boolean isRenderPipelineReplaced() {
        ensureInited();
        return truthy(optifine) || truthy(embeddium) || truthy(sodium) || truthy(rubidium)
                || truthy(vulkanmod) || truthy(oculus) || truthy(iris);
    }

    public static boolean useRenderSafeMode() {
        return BcdConfig.COMPAT_RENDER_SAFE.get() && isRenderPipelineReplaced();
    }

    public static boolean isChatUiReplaced() {
        ensureInited();
        return truthy(chatplus) || truthy(harmonize);
    }

    public static boolean hasImeFocusMod() {
        ensureInited();
        return truthy(imblocker);
    }

    public static boolean hasModernUi() {
        ensureInited();
        return truthy(modernui);
    }

    public static boolean hasOnnxHost() {
        ensureInited();
        return truthy(onnxHost);
    }

    private static boolean truthy(Boolean v) {
        return v != null && v;
    }

    private static void ensureInited() {
        if (!inited) {
            init();
        }
    }

    private static boolean isLoaded(String modId) {
        try {
            return ModList.get().isLoaded(modId);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean detectOptifine() {
        if (isLoaded("optifine")) {
            return true;
        }
        try {
            Class.forName("optifine.OptiFineForgeTweaker");
            return true;
        } catch (Throwable ignored) {
        }
        try {
            Class.forName("optifine.OptiFineClassTransformer");
            return true;
        } catch (Throwable ignored) {
        }
        return false;
    }
}
