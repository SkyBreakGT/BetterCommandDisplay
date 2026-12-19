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

public final class BcdFont {
    private BcdFont() {
    }

    private static volatile String cachedKey = null;
    private static volatile Font cachedFont = null;

    private static volatile Field fontManagerField = null;
    private static volatile Method fontSetLookupMethod = null;
    private static volatile boolean reflectionResolved = false;

    public static Font get() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return null;
        }
        Font def = mc.font;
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
        Function<ResourceLocation, FontSet> lookup = loc -> fontSet;
        return new Font(lookup, false);
    }

    private static void resolveReflection(Minecraft mc) throws Exception {
        if (reflectionResolved) {
            return;
        }
        Field fm = Minecraft.class.getDeclaredField("fontManager");
        fm.setAccessible(true);
        fontManagerField = fm;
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
                }
            }
        }
        if (fontSetLookupMethod == null) {
            fontSetLookupMethod = first;
        }
        reflectionResolved = true;
    }

    public static void invalidate() {
        cachedKey = null;
        cachedFont = null;
    }

    public static java.util.List<String> listFonts() {
        Minecraft mc = Minecraft.getInstance();
        java.util.List<String> out = new java.util.ArrayList<>();
        if (mc == null) {
            out.add("default");
            return out;
        }
        out.add("default");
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
        }
        return out;
    }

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
