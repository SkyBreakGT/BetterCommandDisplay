package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

// 宏录制：记录玩家实际发送的指令与间隔，停止时自动生成带 #wait 的宏。
// 只记录以 / 开头的指令，普通聊天不写进宏
public final class BcdMacroRecorder {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("HHmmss");
    private static boolean recording = false;
    private static long lastAt = 0;
    private static final List<String> STEPS = new ArrayList<>();

    private BcdMacroRecorder() {
    }

    public static boolean isRecording() {
        return recording;
    }

    public static void start() {
        recording = true;
        lastAt = 0;
        STEPS.clear();
        BetterCommandDisplay.LOGGER.info("[BCD] 宏录制开始");
        notify("message.bcd.record_started");
    }

    // 停止并保存为 "#录制-时分秒"：与已有宏并列写进 macros.json
    public static String stopAndSave() {
        if (!recording) {
            return null;
        }
        recording = false;
        if (STEPS.isEmpty()) {
            notify("message.bcd.record_empty");
            return null;
        }
        String name = "#录制-" + LocalTime.now().format(STAMP);
        String content = String.join(" ||| ", STEPS);
        boolean ok = BcdMacroExecutor.bind(name, content);
        if (ok) {
            notify(Component.translatable("message.bcd.record_saved", name));
        } else {
            notify("message.bcd.record_failed");
        }
        return ok ? name : null;
    }

    // 由聊天发送入口调用：只收指令，间隔 >=50ms 才插入 #wait，避免每段都塞一个零延时
    public static void record(String message) {
        if (!recording || message == null) {
            return;
        }
        String s = message.trim();
        if (!s.startsWith("/")) {
            return;
        }
        long now = System.currentTimeMillis();
        if (lastAt > 0) {
            long delta = Math.max(50, Math.min(60000, now - lastAt));
            STEPS.add("#wait: " + delta);
        }
        STEPS.add(s);
        lastAt = now;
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
