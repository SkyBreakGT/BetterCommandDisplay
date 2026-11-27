package com.bcd.llmaddon.provider;

import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

// 对外统一入口：异步推理 + 主线程回调。
// 与 ONNX 语义检索分开线程，避免本地模型推理和网络请求互相排队。
public final class BcdChatApi {

    private static final Logger LOG = LoggerFactory.getLogger("BCD-LLM");
    // 同时在途的请求上限：超过直接拒绝，防止玩家狂点把请求堆成队列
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

    // 生成加密串供玩家填进 providers.json 的 apiKey 字段
    public static String encrypt(String plain) {
        try {
            return "enc:" + SecureStore.encrypt(plain);
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 加密失败：{}", t.toString());
            return "";
        }
    }

    /**
     * 异步推理。成功/失败回调都在主线程执行（可直接更新 UI）。
     * 没有可用节点、在途请求过多、线程池关闭时立即回调 fail，不会静默丢失。
     */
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
            // 游戏正在关闭时主线程队列会拒绝任务：此时直接丢弃回调，
            // 不能在后台线程执行 UI 回调
            LOG.debug("[BCD-LLM] 主线程回调丢弃：{}", t.toString());
        }
    }
}
