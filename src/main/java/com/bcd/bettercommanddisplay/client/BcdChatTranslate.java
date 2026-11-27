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

// 聊天翻译调度器：翻译本身由扩展包通过 BcdTranslateProvider 提供，这里只负责
// 「哪种消息要翻、翻了之后怎么显示、自己发言要不要替换后再发」。
// 设计红线：没有提供者 / 翻译失败 / 超时，一律保留原文，绝不让玩家看不到消息。
public final class BcdChatTranslate {
    private BcdChatTranslate() {
    }

    // 与配置项 chatTranslateMode 一一对应
    public static final int OFF = 0;
    public static final int OTHERS_KEEP = 1;    // 翻译他人消息，原文保留（追加一行译文）
    public static final int OTHERS_REPLACE = 2; // 翻译他人消息，不保留原文（替换显示）
    public static final int SELF_SEND = 3;      // 翻译自己的消息后再发出

    public static final int MODE_COUNT = 4;

    // 翻译超时：在线模型/代理可能较慢，给到 8 秒；超时按失败处理
    private static final long TIMEOUT_SEC = 8;
    // 译文缓存：聊天里重复句子很多（尤其表情/口令），缓存能省掉大量调用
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
    // 译文重发时的重入保护，否则发出去又会经过一次发送前过滤器
    private static volatile boolean sendingTranslated;

    // 在客户端初始化时调用一次
    public static void install() {
        if (installed) {
            return;
        }
        installed = true;
        BcdApi.addPreSendFilter(BcdChatTranslate::filterOutgoing);
    }

    // ── 他人消息 ──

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
                // 自动检测下同语言不翻；认不出语言也不翻，避免把未知文本送进模型
                return;
            }
            // 替换模式先撤掉原文，等译文回来再显示；事件不可取消时退回"保留原文"行为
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
                // 翻译失败：替换模式必须把原文放回去，保留模式本来就没动原文
                if (replace) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.gui != null) {
                        mc.gui.getChat().addMessage(original);
                    }
                }
            });
        } catch (Throwable ignored) {
            // 翻译是可选功能，任何异常都不能影响聊天本身
        }
    }

    // ── 自己发言 ──

    // 走 BcdApi 的发送前过滤器：返回 null 取消原发送，译文回来后由这里重新发出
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
                // 自动检测下同语言说明本来就无需翻译，直接放行（也不能算进彩蛋）
                if (!manual) {
                    return text;
                }
                // 手动指定同语言（如中译中）：允许，并计入彩蛋连续次数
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
            // 发送失败时至少不要卡死重入标志
        } finally {
            sendingTranslated = false;
        }
    }

    // ── 彩蛋成就「!？译!？」──
    // 作为纯客户端模组无法注册真正的进度，这里用「连续 10 次同语言翻译」触发一次提示并落盘，
    // 保证只触发一次（唯一成就）。未来服务端模式可换成真实 Advancement。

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
                // 读不到就当未解锁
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
                // 写盘失败只影响下次启动是否重复提示
            }
        });
    }

    // ── 内部工具 ──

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

    // from=auto 时对文本做本地检测；显式配置则原样使用（允许中译中）
    private static String resolveFrom(String text) {
        String cfg = BcdLangDetect.normalize(BcdConfig.CHAT_TRANSLATE_FROM.get());
        return BcdLangDetect.AUTO.equals(cfg) ? BcdLangDetect.detect(text) : cfg;
    }

    // 自己的发言不翻：兼容 <名字> xxx、名字» xxx、名字: xxx 三种常见聊天格式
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

    // 异步翻译 + 超时 + 主线程回调。成功走 onOk，失败/超时走 onFail（都在主线程）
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
                    // 译文与原文一致（模型判定无需翻译）：保留模式直接不显示，替换模式补回原文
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
                // 回调异常不能影响游戏
            }
        });
    }
}
