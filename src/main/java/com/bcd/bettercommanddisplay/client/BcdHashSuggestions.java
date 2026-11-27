package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import com.bcd.bettercommanddisplay.suggest.BcdSuggestionEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

import java.util.List;

// # 前缀（Baritone 等未注册指令）的自定义建议列表。
// 原版 CommandSuggestions 只对 / 生效，# 指令需要自己渲染。
// 设计目标：视觉上紧贴输入框，与原版建议列表风格一致，支持点击/TAB/方向键/滚轮。
public final class BcdHashSuggestions {
    private BcdHashSuggestions() {
    }

    private static List<BcdSuggestionEngine.Match> items = List.of();
    private static String lastQuery = "";
    private static int selected = 0;
    private static double scrollOffset = 0;

    private static final int ROW_H = 12;
    private static final int MAX_ROWS = 8;

    public static void refresh(String input) {
        if (input == null || (!input.startsWith("#") && !input.startsWith("//"))) {
            items = List.of();
            lastQuery = "";
            return;
        }
        if (input.equals(lastQuery)) {
            return;
        }
        lastQuery = input;
        items = BcdSuggestionEngine.suggest(input);
        if (!items.isEmpty()) {
            BcdMetrics.recordHashSuggestHit();
        }
        selected = 0;
        scrollOffset = 0;
    }

    public static boolean isOpen() {
        return !items.isEmpty();
    }

    public static int selectedIndex() {
        return selected;
    }

    public static List<BcdSuggestionEngine.Match> items() {
        return items;
    }

    public static void moveSelection(int delta) {
        if (items.isEmpty()) {
            return;
        }
        selected = (selected + delta + items.size()) % items.size();
        int visible = Math.min(MAX_ROWS, items.size());
        if (selected < scrollOffset) {
            scrollOffset = selected;
        } else if (selected >= scrollOffset + visible) {
            scrollOffset = selected - visible + 1;
        }
    }

    public static boolean scroll(double delta) {
        if (items.isEmpty()) {
            return false;
        }
        int visible = Math.min(MAX_ROWS, items.size());
        scrollOffset = Math.max(0, Math.min(items.size() - visible, scrollOffset - delta));
        return true;
    }

    public static String accept(int index) {
        if (index < 0 || index >= items.size()) {
            return null;
        }
        return items.get(index).key();
    }

    public static String acceptSelected() {
        return accept(selected);
    }

    // 从 ChatScreen 的真实输入框取坐标，不再硬编码 screen.height-32。
    // 输入框可能被其他模组/缩放改变位置，必须信 EditBox 本身。
    // 返回 [listX, listY, listW, listH]；拿不到输入框时退回屏幕底部居中
    private static int[] listBounds(ChatScreen screen) {
        EditBox input = null;
        try {
            if (screen instanceof ChatScreenAccessor a) {
                input = a.bcd$input();
            }
        } catch (Throwable ignored) {
            // 极端情况：Accessor 失效（热重载/换 jar），退回硬编码
        }
        int inputX, inputY, inputW;
        if (input != null) {
            inputX = input.getX();
            inputY = input.getY();
            inputW = input.getWidth();
        } else {
            inputX = screen.width / 2 - 180;
            inputY = screen.height - 32;
            inputW = 360;
        }
        // 内边距修正：X 轴 +4，宽度 -8（与原版建议列表一致）
        int listW = Math.max(60, Math.min(Math.max(200, inputW), screen.width - 4));
        int listX = Math.max(2, Math.min(inputX + 4, screen.width - listW - 2));
        int visible = Math.min(MAX_ROWS, items.size());
        int listH = visible * ROW_H + 4;
        // 优先放输入框上方，放不下则翻转到下方，下方也放不下就贴屏幕顶
        int listY = inputY - listH - 2;
        if (listY < 2) {
            listY = inputY + 14;
            if (listY + listH > screen.height - 2) {
                listY = Math.max(2, screen.height - listH - 2);
            }
        }
        return new int[]{listX, listY, listW, listH};
    }

    public static void render(GuiGraphics g, ChatScreen screen) {
        if (items.isEmpty()) {
            return;
        }
        Font font = BcdFont.get();
        if (font == null || screen == null) {
            return;
        }
        int[] b = listBounds(screen);
        int listX = b[0], listY = b[1], listW = b[2], listH = b[3];
        int visible = Math.min(MAX_ROWS, items.size());

        // 背景：半透明黑 + 边框
        g.fill(listX, listY, listX + listW, listY + listH, 0xF0101010);
        g.fill(listX, listY, listX + 1, listY + listH, 0xFF555555);
        g.fill(listX + listW - 1, listY, listX + listW, listY + listH, 0xFF555555);
        g.fill(listX, listY, listX + listW, listY + 1, 0xFF555555);
        g.fill(listX, listY + listH - 1, listX + listW, listY + listH, 0xFF555555);

        for (int i = 0; i < visible; i++) {
            int idx = (int) scrollOffset + i;
            if (idx >= items.size()) {
                break;
            }
            BcdSuggestionEngine.Match m = items.get(idx);
            int rowY = listY + 2 + i * ROW_H;
            if (idx == selected) {
                g.fill(listX + 1, rowY - 1, listX + listW - 1, rowY + ROW_H - 1, 0xFF335588);
            }
            String key = m.key();
            String value = m.value();
            int valueX = listX + 8 + font.width(key) + 8;
            g.drawString(font, key, listX + 8, rowY + 2, 0xFFFFFF);
            if (value != null && !value.isEmpty() && valueX + font.width(value) < listX + listW - 4) {
                g.drawString(font, value, valueX, rowY + 2, 0xAAAAAA);
            }
        }

        // 滚动条
        if (items.size() > visible) {
            int barH = Math.max(8, (int) ((double) visible / items.size() * (listH - 4)));
            int barY = listY + 2 + (int) (scrollOffset / items.size() * (listH - 4));
            g.fill(listX + listW - 3, barY, listX + listW - 1, barY + barH, 0x80FFFFFF);
        }
    }

    // 点击命中检测：返回选中的索引，未命中返回 -1
    public static int hitTest(ChatScreen screen, double mouseX, double mouseY) {
        if (items.isEmpty()) {
            return -1;
        }
        int[] b = listBounds(screen);
        int listX = b[0], listY = b[1], listW = b[2], listH = b[3];
        int visible = Math.min(MAX_ROWS, items.size());
        if (mouseX < listX || mouseX > listX + listW || mouseY < listY || mouseY > listY + listH) {
            return -1;
        }
        int row = (int) ((mouseY - listY - 2) / ROW_H);
        if (row < 0 || row >= visible) {
            return -1;
        }
        return (int) scrollOffset + row;
    }
}
