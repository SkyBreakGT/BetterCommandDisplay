package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import com.bcd.bettercommanddisplay.suggest.BcdSuggestionEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

// token 输入到 { 时弹出 NBT 结构标注面板：紫色标签名 + 绿色层级提示，点击标签插入输入框
public final class BcdNbtPanel {
    private static final int HEAD = 12;
    private static final int ROW = 10;
    private static final int VISIBLE = 8;

    private static boolean visible;
    private static int px, py, pw, rows;
    private static List<String> tags = List.of();

    private BcdNbtPanel() {
    }

    public static void render(GuiGraphics g, int screenWidth, int screenHeight) {
        visible = false;
        String input = "";
        if (Minecraft.getInstance().screen instanceof ChatScreenAccessor a) {
            var box = a.bcd$input();
            if (box != null) {
                input = box.getValue();
            }
        }
        if (!BcdConfig.ENABLE_HINTS.get() || !input.trim().startsWith("/")) {
            return;
        }
        String token = BcdSuggestionEngine.currentToken(input);
        if (!token.contains("{")) {
            return;
        }
        int[] b = BcdHudOverlay.STATE.bounds;
        if (b == null) {
            return;
        }
        LexiconEntry entry = schemaEntry(BcdSuggestionEngine.rootOf(input.trim()));
        if (entry == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Font font = BcdFont.get();
        tags = entry.nbtSchema();
        boolean empty = tags.isEmpty();
        // 按住 Shift 展开全部标签；面板高度受翻译条上方空间限制，放不下时按可用行数收缩
        int maxRows = net.minecraft.client.gui.screens.Screen.hasShiftDown() ? 24 : VISIBLE;
        int allowed = Math.max(1, (b[1] - 6) / ROW);
        rows = empty ? 1 : Math.min(Math.min(maxRows, tags.size()), allowed);
        pw = Math.max(120, Math.min(360, b[2] - b[0]));
        int h = HEAD + rows * ROW + 3;
        px = b[0];
        // NBT 面板画在翻译条上方（翻译条矩形由渲染层每帧更新）
        py = Math.max(2, b[1] - h - 4);
        visible = true;

        g.fill(px, py, px + pw, py + h, 0xB0000000);
        g.fill(px, py, px + pw, py + HEAD, 0x40405070);
        g.drawString(font, BcdTextCache.get("hud.bcd.nbt.title"), px + 5, py + 2, 0xFFFFFF, false);
        if (empty) {
            g.drawString(font, BcdTextCache.get("hud.bcd.nbt.none"), px + 6, py + HEAD + 2, 0x808080, false);
            return;
        }
        for (int i = 0; i < rows; i++) {
            String tag = tags.get(i);
            int depth = depthOf(tag);
            int y = py + HEAD + i * ROW;
            g.drawString(font, lastSegment(tag), px + 6 + depth * 8, y + 1, 0xFF55FF, false);
            if (depth > 0) {
                String parent = parentPath(tag);
                g.drawString(font, parent, px + pw - 6 - font.width(parent), y + 1, 0x50A050, false);
            }
        }
    }

    // 命中标签行返回应插入的标签名（末段），否则 null
    public static String hitTag(double mx, double my) {
        if (!visible || tags.isEmpty() || mx < px || mx > px + pw) {
            return null;
        }
        if (my < py + HEAD || my >= py + HEAD + rows * ROW) {
            return null;
        }
        int row = (int) (my - py - HEAD) / ROW;
        if (row < 0 || row >= rows) {
            return null;
        }
        return lastSegment(tags.get(row));
    }

    // 根指令 → NBT 条目的反查结果缓存：输入 NBT 时每帧都会调用，词库不变时不再全表扫描
    private static String schemaRoot = null;
    private static int schemaRev = -1;
    private static LexiconEntry schemaHit = null;

    // 根指令精确匹配优先（schema 空也返回，用于显示无标注提示），否则取前缀匹配中首个带 schema 的条目
    private static LexiconEntry schemaEntry(String root) {
        if (root.isEmpty()) {
            return null;
        }
        int rev = LexiconManager.version();
        if (root.equals(schemaRoot) && rev == schemaRev) {
            return schemaHit;
        }
        LexiconEntry exact = null;
        LexiconEntry withSchema = null;
        for (LexiconEntry e : LexiconManager.snapshot()) {
            String k = bare(e.key());
            if (k.isEmpty() || k.contains(":") || k.startsWith("#")) {
                continue;
            }
            if (k.equals(root)) {
                exact = e;
                break;
            }
            if (withSchema == null && k.startsWith(root) && !e.nbtSchema().isEmpty()) {
                withSchema = e;
            }
        }
        schemaRoot = root;
        schemaRev = rev;
        schemaHit = exact != null ? exact : withSchema;
        return schemaHit;
    }

    private static int depthOf(String tag) {
        int d = 0;
        for (int i = tag.indexOf('.'); i >= 0; i = tag.indexOf('.', i + 1)) {
            d++;
        }
        return d;
    }

    private static String lastSegment(String tag) {
        int i = tag.lastIndexOf('.');
        return i < 0 ? tag : tag.substring(i + 1);
    }

    private static String parentPath(String tag) {
        int i = tag.lastIndexOf('.');
        return i < 0 ? "" : tag.substring(0, i);
    }

    private static String bare(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        return k.startsWith("/") ? k.substring(1) : k;
    }
}
