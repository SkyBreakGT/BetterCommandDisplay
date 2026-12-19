package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.api.BcdTranslateProvider;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.event.ClientChatReceivedEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class BcdChatTranslate {
    private BcdChatTranslate() {
    }

    public static final int OFF = 0;
    public static final int OTHERS_KEEP = 1;
    public static final int OTHERS_REPLACE = 2;
    public static final int SELF_SEND = 3;

    public static final int MODE_COUNT = 4;

    private static final long TIMEOUT_SEC = 8;
    private static final int CACHE_MAX = 256;
    private static final Map<String, String> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_MAX;
                }
            });

    private static final AtomicInteger SAME_LANG_STREAK = new AtomicInteger();
    private static final AtomicBoolean EGG_UNLOCKED = new AtomicBoolean();
    private static volatile boolean eggChecked;
    private static volatile boolean installed;
    private static volatile boolean sendingTranslated;

    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        BcdApi.addPreSendFilter(BcdChatTranslate::filterOutgoing);
    }

    public static void onIncoming(ClientChatReceivedEvent event) {
        try {
            int mode = mode();
            if (mode != OTHERS_KEEP && mode != OTHERS_REPLACE) {
                return;
            }
            if (event instanceof ClientChatReceivedEvent.System sys && sys.isOverlay()) {
                return;
            }
            BcdTranslateProvider provider = BcdApi.translateProvider();
            if (provider == null) {
                return;
            }
            Component original = event.getMessage();
            String raw = original.getString();
            if (raw == null || raw.isBlank() || isSelfMessage(raw)) {
                return;
            }
            String from = resolveFrom(raw);
            String to = target();
            if (from.equals(to) || BcdLangDetect.OTHER.equals(from)) {
                return;
            }
            boolean canReplace = mode == OTHERS_REPLACE;
            if (canReplace) {
                try {
                    event.setCanceled(true);
                } catch (Throwable t) {
                    canReplace = false;
                }
            }
            final boolean replace = canReplace;
            translateAsync(provider, raw, from, to, translated -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.gui == null) {
                    return;
                }
                if (replace) {
                    mc.gui.getChat().addMessage(Component.literal(translated));
                } else {
                    mc.gui.getChat().addMessage(Component.literal("[译] ").withStyle(ChatFormatting.GRAY)
                            .append(Component.literal(translated).withStyle(ChatFormatting.WHITE)));
                }
            }, () -> {
                if (replace) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.gui != null) {
                        mc.gui.getChat().addMessage(original);
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static String filterOutgoing(String text, boolean command) {
        try {
            if (command || sendingTranslated || text == null || text.isBlank()) {
                return text;
            }
            if (mode() != SELF_SEND) {
                return text;
            }
            BcdTranslateProvider provider = BcdApi.translateProvider();
            if (provider == null) {
                return text;
            }
            String from = resolveFrom(text);
            String to = target();
            boolean manual = !BcdLangDetect.AUTO.equals(BcdLangDetect.normalize(BcdConfig.CHAT_TRANSLATE_FROM.get()));
            if (BcdLangDetect.OTHER.equals(from)) {
                return text;
            }
            if (from.equals(to)) {
                if (!manual) {
                    return text;
                }
                countSameLang();
                sendingTranslated = true;
                translateAsync(provider, text, from, to, translated -> resend(translated), () -> resend(text));
                return null;
            }
            sendingTranslated = true;
            translateAsync(provider, text, from, to, translated -> resend(translated), () -> resend(text));
            return null;
        } catch (Throwable t) {
            sendingTranslated = false;
            return text;
        }
    }

    private static void resend(String text) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                mc.player.connection.sendChat(text);
            }
        } catch (Throwable ignored) {
        } finally {
            sendingTranslated = false;
        }
    }

    private static void countSameLang() {
        if (eggUnlocked()) {
            return;
        }
        int n = SAME_LANG_STREAK.incrementAndGet();
        if (n < 10) {
            return;
        }
        SAME_LANG_STREAK.set(0);
        EGG_UNLOCKED.set(true);
        writeEggMarker();
        Minecraft mc = Minecraft.getInstance();
        if (mc.getToasts() != null) {
            mc.getToasts().addToast(new SystemToast(SystemToast.SystemToastIds.TUTORIAL_HINT,
                    Component.literal("!？译!？"),
                    Component.literal("连续 10 次用同一种语言翻译").withStyle(ChatFormatting.GRAY)));
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 彩蛋成就已解锁：!？译!？");
    }

    private static boolean eggUnlocked() {
        if (!eggChecked) {
            eggChecked = true;
            try {
                EGG_UNLOCKED.set(Files.exists(eggPath()));
            } catch (Throwable ignored) {
            }
        }
        return EGG_UNLOCKED.get();
    }

    private static Path eggPath() {
        return Paths.get("config", "bettercommanddisplay", "translate_egg.done");
    }

    private static void writeEggMarker() {
        BcdExecutors.runIo(() -> {
            try {
                Path p = eggPath();
                Files.createDirectories(p.getParent());
                Files.writeString(p, "!?\u8bd1!?");
            } catch (Throwable ignored) {
            }
        });
    }

    private static int mode() {
        try {
            int m = BcdConfig.CHAT_TRANSLATE_MODE.get();
            return (m < 0 || m >= MODE_COUNT) ? OFF : m;
        } catch (Throwable t) {
            return OFF;
        }
    }

    private static String target() {
        String to = BcdLangDetect.normalize(BcdConfig.CHAT_TRANSLATE_TO.get());
        return BcdLangDetect.AUTO.equals(to) ? "zh" : to;
    }

    private static String resolveFrom(String text) {
        String cfg = BcdLangDetect.normalize(BcdConfig.CHAT_TRANSLATE_FROM.get());
        return BcdLangDetect.AUTO.equals(cfg) ? BcdLangDetect.detect(text) : cfg;
    }

    private static boolean isSelfMessage(String raw) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        String self = mc.player.getGameProfile().getName();
        if (self == null || self.isEmpty()) {
            return false;
        }
        return raw.startsWith("<" + self + ">")
                || raw.startsWith(self + "\u00bb")
                || raw.startsWith(self + ": ")
                || raw.startsWith(self + "\uff1a");
    }

    private static void translateAsync(BcdTranslateProvider provider, String text, String from, String to,
                                       java.util.function.Consumer<String> onOk, Runnable onFail) {
        String key = from + "|" + to + "|" + text;
        String cached = CACHE.get(key);
        if (cached != null) {
            dispatch(() -> onOk.accept(cached));
            return;
        }
        CompletableFuture<String> future;
        try {
            future = provider.translate(text, from, to);
        } catch (Throwable t) {
            dispatch(onFail);
            return;
        }
        if (future == null) {
            dispatch(onFail);
            return;
        }
        final CompletableFuture<String> f = future;
        BcdExecutors.runCompute(() -> {
            try {
                String out = f.get(TIMEOUT_SEC, TimeUnit.SECONDS);
                if (out == null || out.isBlank() || out.equals(text)) {
                    dispatch(onFail);
                    return;
                }
                CACHE.put(key, out);
                dispatch(() -> onOk.accept(out));
            } catch (Throwable t) {
                dispatch(onFail);
            }
        });
    }

    private static void dispatch(Runnable r) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        mc.execute(() -> {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        });
    }
}
