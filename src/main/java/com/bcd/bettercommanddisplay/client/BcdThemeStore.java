package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

// 主题目录：bcd-pack 的 themes/*.json 装配到 config/bettercommanddisplay/themes/，
// 字段与 BCD-UI- 分享码一致，文件常驻，可随整合包分发
public final class BcdThemeStore {

    public record NamedTheme(String name, String file, BcdThemeShare.UiTheme theme, boolean builtin) {
    }

    private static final Gson GSON = new Gson();
    private static final Gson GSON_PRETTY = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
    private static final String DEFAULT_BG = "101014";
    private static final String DEFAULT_BG2 = "";

    private static BcdThemeShare.UiTheme theme(String t, String v, String yes, String no,
                                              int hudAlpha, int bgAlpha, String bg, String bg2) {
        return new BcdThemeShare.UiTheme(t, v, yes, no, hudAlpha, bgAlpha, true, true, false, bg, bg2);
    }

    private static final List<NamedTheme> BUILTIN = List.of(
            new NamedTheme("经典绿", "", theme("60E060", "60E060", "40E060", "E04040", 180, 220, "101014", ""), true),
            new NamedTheme("深海蓝", "", theme("4FA8FF", "7CC4FF", "40E0C0", "FF6B6B", 190, 225, "0A1220", "102036"), true),
            new NamedTheme("暗夜紫", "", theme("B388FF", "D1B3FF", "69F0AE", "FF5252", 190, 225, "120D1F", "1E1633"), true),
            new NamedTheme("樱花粉", "", theme("FF7EB6", "FFB3D1", "7CFFB2", "FF6B81", 190, 225, "1A1016", "2A1824"), true),
            new NamedTheme("琥珀橙", "", theme("FFA23F", "FFC46B", "7CFFB2", "FF5252", 185, 222, "1A120A", "281A0E"), true),
            new NamedTheme("赛博青", "", theme("00E5FF", "80F2FF", "00E676", "FF4081", 190, 230, "061419", "0A222C"), true),
            new NamedTheme("熔岩红", "", theme("FF5A4F", "FF8A80", "69F0AE", "FFD740", 190, 225, "1A0A0A", "2A1010"), true),
            new NamedTheme("抹茶", "", theme("A5D66F", "C8E6A0", "66BB6A", "E57373", 185, 220, "0E140C", "161F12"), true),
            new NamedTheme("星穹", "", theme("C06CFF", "E0A3FF", "5CE1E6", "FF5C8A", 200, 235, "0C0A1A", "1A1230"), true),
            new NamedTheme("极简灰", "", theme("C8C8D0", "E0E0E8", "80E080", "E08080", 180, 215, "0E0E12", "16161C"), true),
            new NamedTheme("冰川", "", theme("7FD8FF", "B3E9FF", "64FFDA", "FF6E6E", 190, 225, "0A1218", "101E28"), true),
            new NamedTheme("暖阳金", "", theme("FFD166", "FFE3A3", "9CCC65", "FF7043", 185, 220, "16100A", "241A10"), true),
            new NamedTheme("薄荷", "", theme("5CE6B8", "9FFFDA", "5CE6B8", "FF6B6B", 185, 220, "081614", "0E2420"), true),
            new NamedTheme("血月", "", theme("E5484D", "FF8A8A", "63E6BE", "FFB020", 195, 230, "150A0B", "221012"), true)
    );

    private BcdThemeStore() {
    }

    // 与 BcdPackLoader 的装配目标目录必须一致
    public static Path themeDir() {
        return FMLPaths.CONFIGDIR.get().resolve("bettercommanddisplay").resolve("themes");
    }

    // 内置主题 + 主题目录里的文件，内置排前面
    public static List<NamedTheme> all() {
        List<NamedTheme> out = new ArrayList<>(BUILTIN);
        out.addAll(list());
        return out;
    }

    public static NamedTheme defaultTheme() {
        return BUILTIN.get(0);
    }

    // 坏文件跳过而非整批失败，避免手改错的 json 让全部主题消失
    public static List<NamedTheme> list() {
        List<NamedTheme> out = new ArrayList<>();
        Path dir = themeDir();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json"))
                    .forEach(files::add);
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 主题目录读取失败：{}", e.toString());
            return out;
        }
        files.sort((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()));
        for (Path p : files) {
            try {
                String text = Files.readString(p, StandardCharsets.UTF_8);
                JsonObject o = GSON.fromJson(text, JsonObject.class);
                if (o == null) {
                    continue;
                }
                BcdThemeShare.UiTheme t = GSON.fromJson(o, BcdThemeShare.UiTheme.class);
                if (!valid(t)) {
                    continue;
                }
                String name = o.has("name") && !o.get("name").isJsonNull()
                        ? o.get("name").getAsString() : p.getFileName().toString();
                out.add(new NamedTheme(name, p.getFileName().toString(), t, false));
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 主题文件 {} 解析失败：{}", p.getFileName(), e.toString());
            }
        }
        return out;
    }

    // 透明度越界时夹紧，不拒绝整个主题
    public static boolean apply(BcdThemeShare.UiTheme t) {
        if (!valid(t)) {
            return false;
        }
        BcdConfig.THEME_COLOR.set(t.themeColor());
        BcdConfig.COLOR_VALUE.set(t.colorValue());
        BcdConfig.AVAIL_YES_COLOR.set(t.availYes());
        BcdConfig.AVAIL_NO_COLOR.set(t.availNo());
        BcdConfig.HUD_ALPHA.set(clamp(t.hudAlpha(), 64, 255));
        BcdConfig.CONFIG_BG_ALPHA.set(clamp(t.configBgAlpha(), 0, 255));
        BcdConfig.PANEL_ANIMATION.set(t.anim());
        BcdConfig.BAR_SHOW_ORIGINAL.set(t.barOriginal());
        BcdConfig.BACKGROUND_IMAGE.set(t.backgroundImage());
        BcdConfig.CONFIG_BG_COLOR.set(hex(t.bgColor()) ? t.bgColor().toUpperCase(Locale.ROOT) : DEFAULT_BG);
        BcdConfig.CONFIG_BG_COLOR2.set(hex(t.bgColor2()) ? t.bgColor2().toUpperCase(Locale.ROOT) : DEFAULT_BG2);
        BcdConfig.SPEC.save();
        BcdBackground.invalidate();
        return true;
    }

    // 内置主题不覆盖玩家的背景图开关，主题包仍按文件里的 backgroundImage 执行
    public static boolean apply(NamedTheme nt) {
        if (!nt.builtin()) {
            return apply(nt.theme());
        }
        boolean keepImage = BcdConfig.BACKGROUND_IMAGE.get();
        BcdThemeShare.UiTheme t = nt.theme();
        if (keepImage && !t.backgroundImage()) {
            t = new BcdThemeShare.UiTheme(t.themeColor(), t.colorValue(), t.availYes(), t.availNo(),
                    t.hudAlpha(), t.configBgAlpha(), t.anim(), t.barOriginal(), true, t.bgColor(), t.bgColor2());
        }
        return apply(t);
    }

    // 把当前配置存成主题文件，重名自动加序号，返回落盘路径（失败返回 null）
    public static Path saveCurrent(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            name = "我的主题";
        }
        String base = name.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (base.isEmpty()) {
            base = "theme";
        } else if (base.length() > 24) {
            base = base.substring(0, 24);
        }
        Path dir = themeDir();
        try {
            Files.createDirectories(dir);
            Path p = dir.resolve(base + ".json");
            int i = 2;
            while (Files.exists(p)) {
                p = dir.resolve(base + "-" + (i++) + ".json");
            }
            JsonObject o = GSON.toJsonTree(BcdThemeShare.capture()).getAsJsonObject();
            o.addProperty("name", name);
            Files.writeString(p, GSON_PRETTY.toJson(o), StandardCharsets.UTF_8);
            return p;
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 主题保存失败：{}", e.toString());
            return null;
        }
    }

    public static boolean isCurrent(BcdThemeShare.UiTheme t) {
        if (t == null) {
            return false;
        }
        String bg2 = t.bgColor2() == null ? "" : t.bgColor2();
        String cur2 = BcdConfig.CONFIG_BG_COLOR2.get();
        return eq(t.themeColor(), BcdConfig.THEME_COLOR.get())
                && eq(t.colorValue(), BcdConfig.COLOR_VALUE.get())
                && eq(t.availYes(), BcdConfig.AVAIL_YES_COLOR.get())
                && eq(t.availNo(), BcdConfig.AVAIL_NO_COLOR.get())
                && clamp(t.hudAlpha(), 64, 255) == BcdConfig.HUD_ALPHA.get()
                && clamp(t.configBgAlpha(), 0, 255) == BcdConfig.CONFIG_BG_ALPHA.get()
                && t.anim() == BcdConfig.PANEL_ANIMATION.get()
                && t.barOriginal() == BcdConfig.BAR_SHOW_ORIGINAL.get()
                && eq(hex(t.bgColor()) ? t.bgColor() : DEFAULT_BG, BcdConfig.CONFIG_BG_COLOR.get())
                && eq(hex(t.bgColor2()) ? t.bgColor2() : DEFAULT_BG2, cur2 == null ? "" : cur2);
    }

    // 配置界面与主题选择页共用的背景绘制：图 → 渐变/纯色遮罩
    public static void paintScreenBackground(GuiGraphics g, int width, int height) {
        if (BcdConfig.CONFIG_BG_IMAGE.get()) {
            var tex = BcdBackground.forceTexture();
            if (tex != null) {
                g.blit(tex, 0, 0, 0f, 0f, width, height, width, height);
            }
        }
        int alpha = BcdConfig.CONFIG_BG_ALPHA.get() & 0xFF;
        int top = BcdHudOverlay.parseHex(BcdConfig.CONFIG_BG_COLOR.get(), 0x101014);
        String bottomHex = BcdConfig.CONFIG_BG_COLOR2.get();
        int bottom = hex(bottomHex) ? BcdHudOverlay.parseHex(bottomHex, top) : top;
        if (top == bottom) {
            g.fill(0, 0, width, height, (alpha << 24) | top);
        } else {
            g.fillGradient(0, 0, width, height, (alpha << 24) | top, (alpha << 24) | bottom);
        }
    }

    private static boolean eq(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    private static boolean valid(BcdThemeShare.UiTheme t) {
        return t != null && hex(t.themeColor()) && hex(t.colorValue())
                && hex(t.availYes()) && hex(t.availNo());
    }

    private static boolean hex(String s) {
        return s != null && s.matches("[0-9a-fA-F]{6}");
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
