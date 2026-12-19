package com.bcd.llmaddon.provider;

import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class BcdChatApi {

    private static final Logger LOG = LoggerFactory.getLogger("BCD-LLM");
    private static final int MAX_INFLIGHT = 2;
    private static final AtomicInteger INFLIGHT = new AtomicInteger();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "BCD-LLM-Chat");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private BcdChatApi() {
    }

    public static boolean available() {
        try {
            return ProviderRegistry.router().available();
        } catch (Throwable t) {
            return false;
        }
    }

    public static String describeRoutes() {
        try {
            return ProviderRegistry.router().describe();
        } catch (Throwable t) {
            return "";
        }
    }

    public static void reload() {
        ProviderRegistry.reload();
    }

    public static String encrypt(String plain) {
        try {
            return "enc:" + SecureStore.encrypt(plain);
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 加密失败：{}", t.toString());
            return "";
        }
    }

    public static void chatAsync(List<ChatProvider.Message> messages,
                                 ChatProvider.Options options,
                                 Consumer<ChatProvider.Response> onSuccess,
                                 Consumer<String> onFailure) {
        if (messages == null || messages.isEmpty() || onSuccess == null || onFailure == null) {
            if (onFailure != null) {
                onFailure.accept("请求为空");
            }
            return;
        }
        if (INFLIGHT.incrementAndGet() > MAX_INFLIGHT) {
            INFLIGHT.decrementAndGet();
            onFailure.accept("还有请求在进行中，请稍候");
            return;
        }
        try {
            POOL.execute(() -> {
                try {
                    ChatProvider.Response r = ProviderRegistry.router()
                            .chat(messages, options == null ? ChatProvider.Options.DEFAULT : options);
                    toMain(() -> onSuccess.accept(r));
                } catch (ProviderException e) {
                    LOG.warn("[BCD-LLM] 推理失败（{}）：{}", e.statusCode(), e.getMessage());
                    toMain(() -> onFailure.accept(e.getMessage()));
                } catch (Throwable t) {
                    LOG.warn("[BCD-LLM] 推理异常：{}", t.toString());
                    toMain(() -> onFailure.accept(t.getClass().getSimpleName()));
                } finally {
                    INFLIGHT.decrementAndGet();
                }
            });
        } catch (Throwable t) {
            INFLIGHT.decrementAndGet();
            onFailure.accept("线程池不可用：" + t.getClass().getSimpleName());
        }
    }

    private static void toMain(Runnable r) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(r);
            }
        } catch (Throwable t) {
            LOG.debug("[BCD-LLM] 主线程回调丢弃：{}", t.toString());
        }
    }
}
