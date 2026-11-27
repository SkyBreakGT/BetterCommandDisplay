package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.api.BcdSemanticProvider;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

// BGE-small-zh-v1.5 语义检索提供者：实现 BCD 的 BcdSemanticProvider SPI。
// 模型与词表从 config/bettercommanddisplay/llm/ 加载，缺失则 available() 返回 false，
// 主分支不会调用 suggest()，零开销。词库重载后自动重建向量缓存。
// 模型/词表/缓存为静态共享：warmUp 预热实例与 ServiceLoader 返回的实例共用同一份。
//
// 线程约束：available() / suggest() 会被主模组在渲染线程（打字时）调用，
// 因此这里只读 volatile 状态，模型加载与向量重建一律丢到后台线程，绝不阻塞渲染。
public final class BgeSemanticProvider implements BcdSemanticProvider {
    private static final Path LLM_DIR = FMLPaths.CONFIGDIR.get()
            .resolve("bettercommanddisplay").resolve("llm");
    private static final Path MODEL_FILE = LLM_DIR.resolve("model.onnx");
    private static final Path VOCAB_FILE = LLM_DIR.resolve("vocab.txt");

    private static final Object LOAD_LOCK = new Object();
    private static final Object REFRESH_LOCK = new Object();
    private static volatile boolean loading = false;
    private static volatile boolean available = false;
    private static volatile EmbeddingStore store;
    // 每次 reload 自增：正在加载的线程发现代数变了就把结果丢掉重来
    private static int generation = 0;
    private static volatile boolean reloadListenerBound = false;
    private static boolean refreshing = false;
    // 原生库冲突导致停用：置位后不再反复重试，避免每次打字都新建加载线程
    private static volatile boolean blocked = false;
    // 最近一次加载失败原因：/bcdllm status 直接展示，避免「装了没反应」的黑盒
    private static volatile String lastError = "";
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("BCD-LLM");

    @Override
    public boolean available() {
        if (available) {
            return true;
        }
        if (blocked) {
            return false;
        }
        // 只有模型文件存在时才值得异步入队加载；这里不等待，立即返回
        if (isReady()) {
            warmUp();
        }
        return available;
    }

    @Override
    public List<String> suggest(String query, int limit) {
        if (!available || store == null) {
            if (!blocked && isReady()) {
                warmUp();
            }
            return List.of();
        }
        if (query == null || query.length() < 2) {
            return List.of();
        }
        try {
            return store.search(query, limit);
        } catch (Throwable t) {
            return List.of();
        }
    }

    // 后台预热：模型加载 + 全词库向量化都在这里，主线程只用到结果
    public static void warmUp() {
        int gen;
        synchronized (LOAD_LOCK) {
            if (loading || available || blocked) {
                return;
            }
            loading = true;
            gen = generation;
        }
        Thread t = new Thread(() -> {
            boolean retry = false;
            try {
                retry = loadBlocking(gen);
            } catch (Throwable ignored) {
                available = false;
            } finally {
                synchronized (LOAD_LOCK) {
                    loading = false;
                }
            }
            if (retry) {
                warmUp();
            }
        }, "BCD-LLM-Load");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /**
     * 真正加载模型并重建向量缓存，只允许后台线程调用。
     *
     * @return true 表示加载期间模型被替换（reload），需要重新来一遍
     */
    private static boolean loadBlocking(int gen) {
        if (!isReady()) {
            return false;
        }
        // 同进程已有别的模组加载了 onnxruntime.dll 时，Windows 会按文件名复用那份旧库，
        // 我们的 onnxruntime4j_jni 与之版本不匹配会直接崩客户端；此处宁可停用
        String host = OrtConflict.detect();
        if (host != null) {
            available = false;
            blocked = true;
            lastError = "检测到 " + host + " 已占用 ONNX Runtime，为避免原生库冲突已停用";
            LOG.warn("[BCD] 语义检索扩展已停用：{} 同进程加载了 onnxruntime.dll（与内置的 1.18.0 同名冲突）。"
                    + "确需强制启用请加 JVM 参数 -Dbcd.llm.ignoreOrtConflict=true（有崩溃风险）", host);
            return false;
        }
        EmbeddingStore fresh = null;
        try {
            BertTokenizer tokenizer = new BertTokenizer(VOCAB_FILE, 512);
            BgeModel model = new BgeModel(MODEL_FILE.toString());
            fresh = new EmbeddingStore(model, tokenizer);
            fresh.refresh();
        } catch (Throwable t) {
            if (fresh != null) {
                fresh.dispose();
            }
            available = false;
            lastError = t.toString();
            LOG.warn("[BCD] 语义模型加载失败：{}", t.toString());
            return false;
        }
        synchronized (LOAD_LOCK) {
            if (gen != generation) {
                // 加载期间模型文件被换掉了，丢弃这批向量重新加载
                fresh.dispose();
                return true;
            }
            store = fresh;
            available = true;
            lastError = "";
        }
        bindReloadListener();
        return false;
    }

    // 模型 / 词表路径：一键下载与手动放置共用同一位置
    static Path dir() {
        return LLM_DIR;
    }

    static Path modelFile() {
        return MODEL_FILE;
    }

    static Path vocabFile() {
        return VOCAB_FILE;
    }

    // 模型与词表都在才认为有可加载的模型（不等价于加载成功）
    public static boolean isReady() {
        return Files.isRegularFile(MODEL_FILE) && Files.isRegularFile(VOCAB_FILE);
    }

    // 单条文本向量化，供主分支语料检索（RAG）重排使用。
    // store 未加载时返回 null，调用方退回关键词检索
    public static float[] encode(String text) {
        EmbeddingStore s = store;
        return s == null ? null : s.embed(text);
    }

    public static int embeddingDimension() {
        EmbeddingStore s = store;
        return s == null ? 0 : s.dimension();
    }

    // 诊断用：是否已加载成功 / 是否正在加载 / 上次失败原因
    public static boolean active() {
        return available;
    }

    public static boolean isLoading() {
        return loading;
    }

    public static String lastError() {
        return lastError;
    }

    // 模型文件被替换后重新加载：丢弃旧会话与向量缓存，再后台重建
    public static void reload() {
        EmbeddingStore old;
        synchronized (LOAD_LOCK) {
            generation++;
            old = store;
            store = null;
            available = false;
            blocked = false;
        }
        OrtConflict.reset();
        if (old != null) {
            old.dispose();
        }
        warmUp();
    }

    // 词库重载：向量缓存要跟着重建。回调可能来自渲染线程（Alt+R），一律转后台
    private static void bindReloadListener() {
        if (reloadListenerBound) {
            return;
        }
        synchronized (LOAD_LOCK) {
            if (reloadListenerBound) {
                return;
            }
            reloadListenerBound = true;
        }
        BcdApi.addReloadListener(BgeSemanticProvider::refreshAsync);
    }

    private static void refreshAsync() {
        synchronized (REFRESH_LOCK) {
            if (refreshing) {
                return;
            }
            refreshing = true;
        }
        Thread t = new Thread(() -> {
            try {
                EmbeddingStore s = store;
                if (s != null) {
                    s.refresh();
                }
            } catch (Throwable ignored) {
            } finally {
                synchronized (REFRESH_LOCK) {
                    refreshing = false;
                }
            }
        }, "BCD-LLM-Index");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }
}
