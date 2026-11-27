package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Function;

// 统一字体入口：根据配置返回指定字体，失败时回退到原版默认字体。
// 为什么单独抽一层：全模组有 19 个文件、上百处直接取 mc.font，
// 抽成 BcdFont.get() 后，改字体只需改配置，不必逐文件替换。
// 字体实例按配置字符串缓存，配置热重载时 invalidate() 清缓存。
//
// Minecraft 1.20.1 的 FontManager 字段是 private，且没有公开的 getFont(ResourceLocation) 方法，
// 所以取自定义字体需要反射：拿到 fontManager → 找一个 ResourceLocation→FontSet 的方法 →
// 用该 FontSet 构造一个新的 Font（其查找函数固定返回这个 FontSet，让 drawString 用它画所有字符）。
public final class BcdFont {
    private BcdFont() {
    }

    private static volatile String cachedKey = null;
    private static volatile Font cachedFont = null;

    // 反射缓存：只解析一次，后续复用
    private static volatile Field fontManagerField = null;
    private static volatile Method fontSetLookupMethod = null;
    private static volatile boolean reflectionResolved = false;

    // 获取当前配置指定的字体；拿不到时永远回退 mc.font，不会返回 null
    public static Font get() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return null;
        }
        Font def = mc.font;
        // Modern UI 已接管文字渲染：此时自建 Font 反而绕过它的平滑处理，直接用原版 Font
        if (BcdCompat.hasModernUi()) {
            return def;
        }
        String key = BcdConfig.FONT_LOCATION.get();
        if (key == null || key.isEmpty() || "default".equalsIgnoreCase(key.trim())) {
            return def;
        }
        key = key.trim().toLowerCase(java.util.Locale.ROOT);
        Font f = cachedFont;
        if (f != null && key.equals(cachedKey)) {
            return f;
        }
        Font resolved = resolve(mc, key, def);
        cachedKey = key;
        cachedFont = resolved;
        return resolved;
    }

    // 解析字体资源地址：支持简写（default/uniform/alt）和完整 namespace:path
    private static Font resolve(Minecraft mc, String key, Font fallback) {
        ResourceLocation rl;
        switch (key) {
            case "default":
            case "minecraft:default":
                return fallback;
            case "uniform":
                rl = new ResourceLocation("minecraft", "uniform");
                break;
            case "alt":
                rl = new ResourceLocation("minecraft", "alt");
                break;
            default:
                try {
                    rl = new ResourceLocation(key);
                } catch (Exception e) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 字体配置 '{}' 不是合法资源地址，回退默认字体", key);
                    return fallback;
                }
                break;
        }
        try {
            Font f = createFontFor(mc, rl);
            if (f != null && f.width(" ") > 0) {
                BetterCommandDisplay.LOGGER.info("[BCD] 已切换字体：{}", rl);
                return f;
            }
            BetterCommandDisplay.LOGGER.warn("[BCD] 字体 {} 未加载到字形（资源包未安装？），回退默认字体", rl);
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 加载字体 {} 失败：{}", rl, t.toString());
        }
        return fallback;
    }

    // 用反射构造一个绑定到指定字体的 Font 实例
    private static Font createFontFor(Minecraft mc, ResourceLocation rl) throws Exception {
        resolveReflection(mc);
        Object fontManager = fontManagerField.get(mc);
        if (fontManager == null || fontSetLookupMethod == null) {
            return null;
        }
        FontSet fontSet = (FontSet) fontSetLookupMethod.invoke(fontManager, rl);
        if (fontSet == null) {
            return null;
        }
        // 构造一个 Font，其 ResourceLocation→FontSet 查找函数固定返回我们要的字体，
        // 这样 drawString 画任何字符都会用这个字体的字形
        Function<ResourceLocation, FontSet> lookup = loc -> fontSet;
        return new Font(lookup, false);
    }

    // 解析反射需要的 Field 和 Method，只做一次
    private static void resolveReflection(Minecraft mc) throws Exception {
        if (reflectionResolved) {
            return;
        }
        // Minecraft.fontManager 是 private final
        Field fm = Minecraft.class.getDeclaredField("fontManager");
        fm.setAccessible(true);
        fontManagerField = fm;
        // FontManager 里有两个 (ResourceLocation)→FontSet 方法：一个找不到时回退默认字体，一个直接返回 null。
        // 用「不存在的字体 ID」探测，选返回 null 的那个，这样字体真缺失时能被发现并告警，
        // 而不是悄悄拿默认字体冒充
        ResourceLocation probe = new ResourceLocation("bettercommanddisplay", "__missing_font_probe__");
        Object fontManager = fm.get(mc);
        Method first = null;
        for (Method m : Class.forName("net.minecraft.client.gui.font.FontManager").getDeclaredMethods()) {
            if (m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == ResourceLocation.class
                    && m.getReturnType() == FontSet.class) {
                m.setAccessible(true);
                if (first == null) {
                    first = m;
                }
                try {
                    if (m.invoke(fontManager, probe) == null) {
                        fontSetLookupMethod = m;
                        break;
                    }
                } catch (Throwable ignored) {
                    // 该方法不接受探测参数时跳过，用下一个
                }
            }
        }
        if (fontSetLookupMethod == null) {
            fontSetLookupMethod = first;
        }
        reflectionResolved = true;
    }

    // 配置热重载后清缓存，下次 get() 重新解析字体
    public static void invalidate() {
        cachedKey = null;
        cachedFont = null;
    }

    // 列出当前已加载的全部字体 ID（含资源包提供的平滑字体），供设置界面循环切换。
    // 过滤掉只会显示方块的纯 ASCII 字体 minecraft:alt
    public static java.util.List<String> listFonts() {
        Minecraft mc = Minecraft.getInstance();
        java.util.List<String> out = new java.util.ArrayList<>();
        if (mc == null) {
            out.add("default");
            return out;
        }
        out.add("default");
        // Modern UI 接管时字体由它统一处理，没有别的可选项
        if (BcdCompat.hasModernUi()) {
            return out;
        }
        try {
            resolveReflection(mc);
            Object mgr = fontManagerField.get(mc);
            for (java.lang.reflect.Field fld : mgr.getClass().getDeclaredFields()) {
                if (!java.util.Map.class.isAssignableFrom(fld.getType())) {
                    continue;
                }
                fld.setAccessible(true);
                if (!(fld.get(mgr) instanceof java.util.Map<?, ?> map) || map.isEmpty()) {
                    continue;
                }
                // 值为 FontSet 的那个 Map 才是字体表
                java.util.List<String> ids = new java.util.ArrayList<>();
                boolean isFontTable = true;
                for (java.util.Map.Entry<?, ?> e : map.entrySet()) {
                    if (!(e.getValue() instanceof FontSet)) {
                        isFontTable = false;
                        break;
                    }
                    ids.add(String.valueOf(e.getKey()));
                }
                if (isFontTable && !ids.isEmpty()) {
                    ids.sort(String::compareTo);
                    for (String id : ids) {
                        if (!"default".equals(id) && !"minecraft:default".equals(id) && !"minecraft:alt".equals(id)) {
                            out.add(id);
                        }
                    }
                    break;
                }
            }
        } catch (Throwable ignored) {
            // 反射失败时至少还能用默认字体
        }
        return out;
    }

    // 资源重载（F3+T、换资源包）后 FontManager 会重建 FontSet 并释放旧字形贴图，
    // 缓存的 Font 指向已释放的贴图会画出错乱字形，必须跟着清缓存
    public static final class ReloadHook extends net.minecraft.server.packs.resources.SimplePreparableReloadListener<Void> {
        @Override
        protected Void prepare(net.minecraft.server.packs.resources.ResourceManager rm,
                               net.minecraft.util.profiling.ProfilerFiller profiler) {
            return null;
        }

        @Override
        protected void apply(Void unused, net.minecraft.server.packs.resources.ResourceManager rm,
                             net.minecraft.util.profiling.ProfilerFiller profiler) {
            invalidate();
        }
    }
}
