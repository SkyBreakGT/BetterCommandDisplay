package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import net.minecraftforge.fml.ModList;

// 第三方模组兼容检测：集中探测渲染管线替换、聊天/UI 改版、内存优化类模组，
// 给渲染与输入逻辑提供「是否该退回保守模式」的判据。
// 探测结果在首次访问时计算并缓存，运行期不再变（模组加载后不会动态增减）。
public final class BcdCompat {
    private BcdCompat() {
    }

    // —— 渲染管线替换类 ——
    // 这些模组会替换原版渲染引擎/着色器，BCD 的自定义混合与背景特效可能与之冲突
    public static volatile Boolean optifine;
    public static volatile Boolean embeddium;    // Forge 上的 Sodium 移植（1.20.1 主流选择）
    public static volatile Boolean sodium;       // Fabric 版 Sodium
    public static volatile Boolean rubidium;     // 旧版 Forge Sodium（已被 Embeddium 取代）
    public static volatile Boolean vulkanmod;    // Vulkan 渲染后端
    public static volatile Boolean oculus;       // Forge 上的 Iris 光影（1.20.1 主流选择）
    public static volatile Boolean iris;         // Fabric 版 Iris
    public static volatile Boolean optifabric;   // Fabric 上的 Optifine 桥接

    // —— GUI 批处理 / 渲染优化（不替换管线，但会影响逐帧绘制假设）——
    public static volatile Boolean immediatelyfast;
    public static volatile Boolean modernfix;

    // —— 聊天 / UI 改版类 ——
    public static volatile Boolean chatplus;
    public static volatile Boolean harmonize;
    // No Chat Reports 会改聊天签名与聊天界面控件，但不移动输入框
    public static volatile Boolean nochatreports;

    // —— 指令生态类（只记录，用于诊断 #/& 类前缀建议）——
    public static volatile Boolean baritone;
    public static volatile Boolean meteorclient;

    // —— 内存优化类 ——
    public static volatile Boolean ferritecore;  // 铁氧体磁芯

    // —— 字体引擎类 ——
    // Modern UI 会整体接管文字渲染（矢量/平滑字体），是最省事的中文观感方案；
    // 它接管后 BCD 不该再自己造 Font，否则会绕过它的平滑处理
    public static volatile Boolean modernui;

    // —— 输入法类 ——
    public static volatile Boolean imblocker;

    // —— 推理 / 原生库类 ——
    // 这些模组会把 onnxruntime.dll 加载进客户端，与语义检索扩展包内置的同名原生库冲突，
    // 扩展包会自行停用；主模组这里只记录，便于日志诊断
    public static volatile Boolean onnxHost;

    private static volatile boolean inited = false;

    // 由 ClientSetup 在 FMLClientSetupEvent 中调用一次，提前算好所有标志位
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

    // 渲染管线是否被替换：命中任意一个就视为「非原版渲染环境」
    public static boolean isRenderPipelineReplaced() {
        ensureInited();
        return truthy(optifine) || truthy(embeddium) || truthy(sodium) || truthy(rubidium)
                || truthy(vulkanmod) || truthy(oculus) || truthy(iris);
    }

    // 是否该启用渲染兼容模式：用户开关开着 且 检测到渲染管线被替换
    public static boolean useRenderSafeMode() {
        return BcdConfig.COMPAT_RENDER_SAFE.get() && isRenderPipelineReplaced();
    }

    // 聊天界面是否被第三方模组接管（ChatPlus/Harmonize 可能替换 ChatScreen 或输入框）
    public static boolean isChatUiReplaced() {
        ensureInited();
        return truthy(chatplus) || truthy(harmonize);
    }

    public static boolean hasImeFocusMod() {
        ensureInited();
        return truthy(imblocker);
    }

    // Modern UI 已整体接管文字渲染（含中文平滑），此时 BCD 直接用原版 Font 就能享受它的效果，
    // 不该再自建 Font 绕过它
    public static boolean hasModernUi() {
        ensureInited();
        return truthy(modernui);
    }

    // 同进程是否已有其它模组加载 ONNX Runtime（语义检索扩展需要据此停用）
    public static boolean hasOnnxHost() {
        ensureInited();
        return truthy(onnxHost);
    }

    // —— 内部工具 ——

    private static boolean truthy(Boolean v) {
        return v != null && v;
    }

    private static void ensureInited() {
        if (!inited) {
            // 极端情况：ClientSetup 还没跑完就被调用，按需懒加载一次
            init();
        }
    }

    private static boolean isLoaded(String modId) {
        try {
            return ModList.get().isLoaded(modId);
        } catch (Throwable t) {
            // 非 Forge 环境或模组列表未就绪
            return false;
        }
    }

    // Optifine 不一定通过 ModList 注册，用类探测兜底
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
