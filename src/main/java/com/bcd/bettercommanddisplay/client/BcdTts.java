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

public final class BcdTts {

    private static final boolean WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    private static final int MAX_QUEUED = 3;
    private static final AtomicInteger QUEUED = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "BCD-TTS");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static volatile String lastText = "";
    private static volatile long lastAt;
    private static volatile long brokenUntil;
    private static final long BROKEN_COOLDOWN_MS = 60_000L;

    private BcdTts() {
    }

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

    public static boolean available() {
        return WINDOWS;
    }

    private static boolean enabled() {
        try {
            return BcdConfig.TTS_ENABLED.get();
        } catch (Throwable t) {
            return false;
        }
    }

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
