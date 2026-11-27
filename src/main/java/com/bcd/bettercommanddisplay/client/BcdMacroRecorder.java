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

// 宏录制：记录玩家实际发送的指令/聊天与间隔，生成有序步骤（每条带前置延时）。
// 支持暂停/继续/取消；停止后返回步骤交给编辑界面（BcdMacroScreen）做可视化编辑再保存。
// 普通聊天按「#chat: 文本」记录，执行时原样重发为聊天，不会与指令混淆。
public final class BcdMacroRecorder {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("HHmmss");
    // 单步延时的夹取区间（毫秒）：过短合并、过长封顶，避免宏里塞满零延时或几十秒空等
    private static final int MIN_DELAY_MS = 50;
    private static final int MAX_DELAY_MS = 60000;

    private static boolean recording = false;
    private static boolean paused = false;
    private static boolean recordChat = true;   // 是否把普通聊天也录进宏
    private static long startAt = 0;            // 本次录制开始时刻
    private static long pausedAccum = 0;        // 累计暂停时长
    private static long pausedAt = 0;
    private static long lastAt = 0;             // 上一步的时刻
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

    // 已录制时长（毫秒），暂停时间不计入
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

    // 取消并丢弃本次录制的所有步骤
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

    // 停止录制并返回步骤（不再自动落盘）；界面接管做可视化编辑
    public static List<BcdMacroStore.Step> stop() {
        if (!recording) {
            return List.of();
        }
        recording = false;
        paused = false;
        BetterCommandDisplay.LOGGER.info("[BCD] 宏录制停止：{} 步", STEPS.size());
        return new ArrayList<>(STEPS);
    }

    // 手动插入一步（#wait / #set 等控制步），不参与延时计算
    public static void insertStep(String step) {
        if (!recording || step == null || step.isBlank()) {
            return;
        }
        STEPS.add(new BcdMacroStore.Step(step.trim(), 0));
        lastAt = System.currentTimeMillis();
    }

    // 插入一条「记录当前位置」的 #set 步骤，执行时固化为绝对坐标
    public static void insertCoord() {
        if (!recording) {
            return;
        }
        coordSeq++;
        insertStep("#set: 坐标" + coordSeq + " ~ ~ ~");
        notify(Component.literal("已记录当前位置为 $坐标" + coordSeq));
    }

    // 录制一条发送内容：/ 指令或普通聊天（由 recordChat 开关控制）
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

    // 录制结果建议名（#录制-时分秒）；界面会再查重生成唯一名
    public static String suggestedName() {
        return "#录制-" + LocalTime.now().format(STAMP);
    }

    // 聊天界面左上角的录制状态指示（叠在「宏/收藏」按钮下方）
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
        int by = 22; // 宏/收藏按钮（4,4,60,20）下方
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
