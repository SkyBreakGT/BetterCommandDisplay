package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class BcdMacroRecorder {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("HHmmss");
    private static final int MIN_DELAY_MS = 50;
    private static final int MAX_DELAY_MS = 60000;

    private static boolean recording = false;
    private static boolean paused = false;
    private static boolean recordChat = true;
    private static long startAt = 0;
    private static long pausedAccum = 0;
    private static long pausedAt = 0;
    private static long lastAt = 0;
    private static final List<BcdMacroStore.Step> STEPS = new ArrayList<>();
    private static int coordSeq = 0;

    private BcdMacroRecorder() {
    }

    public static boolean isRecording() {
        return recording;
    }

    public static boolean isPaused() {
        return paused;
    }

    public static boolean recordChatEnabled() {
        return recordChat;
    }

    public static void setRecordChat(boolean v) {
        recordChat = v;
    }

    public static int stepCount() {
        return STEPS.size();
    }

    public static long elapsedMs() {
        if (!recording) {
            return 0;
        }
        long now = System.currentTimeMillis();
        long base = paused ? pausedAt : now;
        return Math.max(0, base - startAt - pausedAccum);
    }

    public static void start() {
        recording = true;
        paused = false;
        recordChat = true;
        startAt = System.currentTimeMillis();
        pausedAccum = 0;
        lastAt = 0;
        coordSeq = 0;
        STEPS.clear();
        BetterCommandDisplay.LOGGER.info("[BCD] 宏录制开始");
        notify("message.bcd.record_started");
    }

    public static void pause() {
        if (!recording || paused) {
            return;
        }
        paused = true;
        pausedAt = System.currentTimeMillis();
    }

    public static void resume() {
        if (!recording || !paused) {
            return;
        }
        paused = false;
        pausedAccum += System.currentTimeMillis() - pausedAt;
    }

    public static void cancel() {
        if (!recording) {
            return;
        }
        recording = false;
        paused = false;
        STEPS.clear();
        BetterCommandDisplay.LOGGER.info("[BCD] 宏录制已取消");
        notify("message.bcd.record_canceled");
    }

    public static List<BcdMacroStore.Step> stop() {
        if (!recording) {
            return List.of();
        }
        recording = false;
        paused = false;
        BetterCommandDisplay.LOGGER.info("[BCD] 宏录制停止：{} 步", STEPS.size());
        return new ArrayList<>(STEPS);
    }

    public static void insertStep(String step) {
        if (!recording || step == null || step.isBlank()) {
            return;
        }
        STEPS.add(new BcdMacroStore.Step(step.trim(), 0));
        lastAt = System.currentTimeMillis();
    }

    public static void insertCoord() {
        if (!recording) {
            return;
        }
        coordSeq++;
        insertStep("#set: 坐标" + coordSeq + " ~ ~ ~");
        notify(Component.literal("已记录当前位置为 $坐标" + coordSeq));
    }

    public static void record(String message) {
        if (!recording || paused || message == null) {
            return;
        }
        String s = message.trim();
        if (s.isEmpty()) {
            return;
        }
        boolean cmd = s.startsWith("/");
        if (!cmd && !recordChat) {
            return;
        }
        String step = cmd ? s : "#chat: " + s;
        long now = System.currentTimeMillis();
        int delay = lastAt > 0
                ? (int) Math.max(MIN_DELAY_MS, Math.min(MAX_DELAY_MS, now - lastAt)) : 0;
        STEPS.add(new BcdMacroStore.Step(step, delay));
        lastAt = now;
    }

    public static String suggestedName() {
        return "#录制-" + LocalTime.now().format(STAMP);
    }

    public static void renderHud(GuiGraphics g) {
        if (!recording) {
            return;
        }
        long s = elapsedMs() / 1000;
        String text = paused
                ? "❚❚ 录制已暂停 · " + STEPS.size() + " 步"
                : "● 录制中 " + String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60)
                        + " · " + STEPS.size() + " 步";
        Font f = BcdFont.get();
        int w = f.width(text);
        int bx = 4;
        int by = 22;
        g.fill(bx, by, bx + w + 8, by + 14, 0xAA1E1E1E);
        g.drawString(f, text, bx + 4, by + 4, paused ? 0xFFD060 : 0xFF8080, false);
    }

    private static void notify(String key) {
        notify(Component.translatable(key));
    }

    private static void notify(Component msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(msg, false);
        }
    }
}
