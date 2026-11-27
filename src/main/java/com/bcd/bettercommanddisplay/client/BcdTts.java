package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// 全局 TTS 播报（v7.0 §5.3）。
// 走系统语音引擎：Windows 用 PowerShell 调 System.Speech（SAPI），其它平台静默跳过。
// 设计要点：
//  1. 单线程队列 + 上限，刷屏时直接丢弃新请求，绝不堆积进程；
//  2. 文本用 Base64 传入 PowerShell，避免引号/中文/特殊字符造成命令注入；
//  3. 每条朗读有超时，超时强制结束子进程；
//  4. 配置未加载或关闭时完全不产生线程与进程。
public final class BcdTts {

    private static final boolean WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    // 同一时间最多排队的朗读请求数：超过直接丢弃（语音本来就是可选提示，宁可少读不可卡）
    private static final int MAX_QUEUED = 3;
    private static final AtomicInteger QUEUED = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "BCD-TTS");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    // 重复文本抑制窗口：刷屏时同一条消息只读一次
    private static volatile String lastText = "";
    private static volatile long lastAt;
    // 系统没有可用的 PowerShell / 语音引擎时置一个冷却截止时间，
    // 冷却期内直接返回不刷日志；到期后自动重试一次，给临时故障留恢复机会
    private static volatile long brokenUntil;
    private static final long BROKEN_COOLDOWN_MS = 60_000L;

    private BcdTts() {
    }

    // 播报入口：内部自行判断开关、长度、关键词与 @我，调用方无需预处理
    public static void speakChat(String plainText, String selfName) {
        if (!WINDOWS || System.currentTimeMillis() < brokenUntil || plainText == null) {
            return;
        }
        String text = plainText.trim();
        if (text.isEmpty() || !enabled()) {
            return;
        }
        if (!matches(text, selfName)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (text.equals(lastText) && now - lastAt < 5000L) {
            return;
        }
        lastText = text;
        lastAt = now;
        if (QUEUED.incrementAndGet() > MAX_QUEUED) {
            QUEUED.decrementAndGet();
            return;
        }
        try {
            POOL.execute(() -> {
                try {
                    run(text);
                } catch (Throwable t) {
                    // 进入冷却而不是永久关闭：临时故障（进程数上限、系统繁忙）过一会儿能自愈
                    brokenUntil = System.currentTimeMillis() + BROKEN_COOLDOWN_MS;
                    BetterCommandDisplay.LOGGER.warn("[BCD] 语音播报失败，{} 秒内不再尝试：{}",
                            BROKEN_COOLDOWN_MS / 1000, t.toString());
                } finally {
                    QUEUED.decrementAndGet();
                }
            });
        } catch (Throwable t) {
            QUEUED.decrementAndGet();
        }
    }

    // 系统语音是否可用（供设置界面显示状态）
    public static boolean available() {
        return WINDOWS;
    }

    private static boolean enabled() {
        try {
            return BcdConfig.TTS_ENABLED.get();
        } catch (Throwable t) {
            // 配置尚未加载（例如极早期调用）时按关闭处理
            return false;
        }
    }

    // 过滤策略：长度上限 → 关键词 → @我，顺序从便宜到贵
    private static boolean matches(String text, String selfName) {
        int max;
        List<? extends String> keywords;
        boolean mentionOnly;
        try {
            max = BcdConfig.TTS_MAX_LENGTH.get();
            keywords = BcdConfig.TTS_KEYWORDS.get();
            mentionOnly = BcdConfig.TTS_MENTION_ONLY.get();
        } catch (Throwable t) {
            return false;
        }
        if (text.length() > max) {
            return false;
        }
        if (mentionOnly) {
            if (selfName == null || selfName.isBlank()) {
                return false;
            }
            if (!text.toLowerCase(Locale.ROOT).contains(selfName.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        if (keywords == null || keywords.isEmpty()) {
            return true;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String k : keywords) {
            if (k != null && !k.isBlank() && lower.contains(k.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static void run(String text) throws Exception {
        int rate;
        try {
            rate = BcdConfig.TTS_RATE.get();
        } catch (Throwable t) {
            rate = 0;
        }
        String b64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        // Base64 字符集只有 A-Za-z0-9+/=，不存在引号转义问题
        String script = "Add-Type -AssemblyName System.Speech;"
                + "$s=New-Object System.Speech.Synthesis.SpeechSynthesizer;"
                + "$s.Rate=" + Math.max(-10, Math.min(10, rate)) + ";"
                + "$t=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('" + b64 + "'));"
                + "$s.Speak($t);$s.Dispose()";
        ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-Command", script);
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        Process p = pb.start();
        if (!p.waitFor(30, TimeUnit.SECONDS)) {
            p.destroyForcibly();
        }
    }
}
