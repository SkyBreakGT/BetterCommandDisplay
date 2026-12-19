package com.bcd.llmaddon;

import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.api.BcdSemanticProvider;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
    private static int generation = 0;
    private static volatile boolean reloadListenerBound = false;
    private static boolean refreshing = false;
    private static volatile boolean blocked = false;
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

    private static boolean loadBlocking(int gen) {
        if (!isReady()) {
            return false;
        }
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

    static Path dir() {
        return LLM_DIR;
    }

    static Path modelFile() {
        return MODEL_FILE;
    }

    static Path vocabFile() {
        return VOCAB_FILE;
    }

    public static boolean isReady() {
        return Files.isRegularFile(MODEL_FILE) && Files.isRegularFile(VOCAB_FILE);
    }

    public static float[] encode(String text) {
        EmbeddingStore s = store;
        return s == null ? null : s.embed(text);
    }

    public static int embeddingDimension() {
        EmbeddingStore s = store;
        return s == null ? 0 : s.dimension();
    }

    public static boolean active() {
        return available;
    }

    public static boolean isLoading() {
        return loading;
    }

    public static String lastError() {
        return lastError;
    }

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
