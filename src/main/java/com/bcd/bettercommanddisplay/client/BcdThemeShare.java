package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

// UI 主题分享码：把调色/透明度/布局开关编码成一段 BCD-UI-xxxx，复制给别人即可导入。
// 只包含界面参数，不含背景图文件本身
public final class BcdThemeShare {
    private static final String PREFIX = "BCD-UI-";
    private static final Gson GSON = new Gson();

    public record UiTheme(String themeColor, String colorValue, String availYes, String availNo,
                          int hudAlpha, int configBgAlpha, boolean anim, boolean barOriginal,
                          boolean backgroundImage) {
    }

    private BcdThemeShare() {
    }

    public static String encode() {
        UiTheme t = new UiTheme(
                BcdConfig.THEME_COLOR.get(),
                BcdConfig.COLOR_VALUE.get(),
                BcdConfig.AVAIL_YES_COLOR.get(),
                BcdConfig.AVAIL_NO_COLOR.get(),
                BcdConfig.HUD_ALPHA.get(),
                BcdConfig.CONFIG_BG_ALPHA.get(),
                BcdConfig.PANEL_ANIMATION.get(),
                BcdConfig.BAR_SHOW_ORIGINAL.get(),
                BcdConfig.BACKGROUND_IMAGE.get());
        String json = GSON.toJson(t);
        String code = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
        return PREFIX + code;
    }

    // 导入：校验颜色格式与数值范围后写回配置，返回是否成功
    public static boolean importCode(String raw) {
        if (raw == null) {
            return false;
        }
        // 允许从聊天/剪贴板带来换行与空格
        String code = raw.replaceAll("\\s+", "");
        if (!code.startsWith(PREFIX) || code.length() <= PREFIX.length()) {
            return false;
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(code.substring(PREFIX.length()));
            UiTheme t = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), UiTheme.class);
            if (t == null || !hex(t.themeColor) || !hex(t.colorValue) || !hex(t.availYes) || !hex(t.availNo)) {
                return false;
            }
            BcdConfig.THEME_COLOR.set(t.themeColor);
            BcdConfig.COLOR_VALUE.set(t.colorValue);
            BcdConfig.AVAIL_YES_COLOR.set(t.availYes);
            BcdConfig.AVAIL_NO_COLOR.set(t.availNo);
            BcdConfig.HUD_ALPHA.set(clamp(t.hudAlpha, 64, 255));
            BcdConfig.CONFIG_BG_ALPHA.set(clamp(t.configBgAlpha, 0, 255));
            BcdConfig.PANEL_ANIMATION.set(t.anim);
            BcdConfig.BAR_SHOW_ORIGINAL.set(t.barOriginal);
            BcdConfig.BACKGROUND_IMAGE.set(t.backgroundImage);
            BcdConfig.SPEC.save();
            BcdBackground.invalidate();
            BetterCommandDisplay.LOGGER.info("[BCD] 已导入主题分享码");
            return true;
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 主题分享码解析失败：{}", e.toString());
            return false;
        }
    }

    private static boolean hex(String s) {
        return s != null && s.matches("[0-9a-fA-F]{6}");
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
