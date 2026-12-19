package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.google.gson.Gson;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

// BCD-UI-xxxx 分享码只含界面参数，不含背景图文件
public final class BcdThemeShare {
    private static final String PREFIX = "BCD-UI-";
    private static final Gson GSON = new Gson();

    public record UiTheme(String themeColor, String colorValue, String availYes, String availNo,
                          int hudAlpha, int configBgAlpha, boolean anim, boolean barOriginal,
                          boolean backgroundImage, String bgColor, String bgColor2) {
    }

    private BcdThemeShare() {
    }

    public static UiTheme capture() {
        return new UiTheme(
                BcdConfig.THEME_COLOR.get(),
                BcdConfig.COLOR_VALUE.get(),
                BcdConfig.AVAIL_YES_COLOR.get(),
                BcdConfig.AVAIL_NO_COLOR.get(),
                BcdConfig.HUD_ALPHA.get(),
                BcdConfig.CONFIG_BG_ALPHA.get(),
                BcdConfig.PANEL_ANIMATION.get(),
                BcdConfig.BAR_SHOW_ORIGINAL.get(),
                BcdConfig.BACKGROUND_IMAGE.get(),
                BcdConfig.CONFIG_BG_COLOR.get(),
                BcdConfig.CONFIG_BG_COLOR2.get());
    }

    public static String encode() {
        String json = GSON.toJson(capture());
        String code = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
        return PREFIX + code;
    }

    public static boolean importCode(String raw) {
        if (raw == null) {
            return false;
        }
        // 聊天/剪贴板可能带换行与空格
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
            if (!BcdThemeStore.apply(t)) {
                return false;
            }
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
}
