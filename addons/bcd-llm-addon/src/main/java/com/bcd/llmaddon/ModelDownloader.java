package com.bcd.llmaddon;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class ModelDownloader {
    private static final String[] BASES = {
            "https://hf-mirror.com/Xenova/bge-small-zh-v1.5/resolve/main/",
            "https://huggingface.co/Xenova/bge-small-zh-v1.5/resolve/main/"
    };
    private static final String MODEL_REMOTE = "onnx/model_int8.onnx";
    private static final String VOCAB_REMOTE = "vocab.txt";
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    private ModelDownloader() {
    }

    public static boolean isRunning() {
        return RUNNING.get();
    }

    public static void startAsync(Consumer<String> progress, Consumer<Boolean> onDone) {
        if (!RUNNING.compareAndSet(false, true)) {
            progress.accept("模型正在下载中，请稍候");
            return;
        }
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                ok = download(progress);
            } catch (Throwable e) {
                progress.accept("下载失败：" + e);
            } finally {
                RUNNING.set(false);
                if (ok) {
                    BgeSemanticProvider.reload();
                }
                onDone.accept(ok);
            }
        }, "BCD-LLM-Download");
        t.setDaemon(true);
        t.start();
    }

    private static boolean download(Consumer<String> progress) {
        Path dir = BgeSemanticProvider.dir();
        Path model = BgeSemanticProvider.modelFile();
        Path vocab = BgeSemanticProvider.vocabFile();
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            progress.accept("无法创建目录：" + dir);
            return false;
        }

        for (String base : BASES) {
            String host = hostOf(base);
            try {
                progress.accept("正在从 " + host + " 下载词表…");
                if (!fetch(base + VOCAB_REMOTE, vocab, progress)) {
                    continue;
                }
                progress.accept("正在从 " + host + " 下载模型（约 24 MB）…");
                if (!fetch(base + MODEL_REMOTE, model, progress)) {
                    continue;
                }
                if (Files.size(model) <= 0 || Files.size(vocab) <= 0) {
                    progress.accept("下载到的文件为空，换下一个镜像");
                    continue;
                }
                progress.accept("模型下载完成");
                return true;
            } catch (Throwable e) {
                progress.accept(host + " 下载失败：" + e);
            }
        }
        progress.accept("所有镜像都失败了，请检查网络后重试，或手动把 model.onnx / vocab.txt 放进 " + dir);
        return false;
    }

    private static boolean fetch(String url, Path target, Consumer<String> progress) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "BCD-LLM-Addon/0.1.1");
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return false;
            }
            long total = conn.getContentLengthLong();
            if (total > MAX_BYTES) {
                progress.accept("文件过大（" + (total / 1024 / 1024) + " MB），已中止");
                return false;
            }
            Path tmp = target.resolveSibling(target.getFileName() + ".part");
            long done = 0;
            long lastReport = 0;
            try (InputStream in = conn.getInputStream();
                 OutputStream out = Files.newOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (done > MAX_BYTES) {
                        throw new IOException("超过大小上限");
                    }
                    if (done - lastReport >= 2L * 1024 * 1024) {
                        lastReport = done;
                        int pct = total > 0 ? (int) (done * 100 / total) : -1;
                        progress.accept(pct >= 0
                                ? "下载中 " + pct + "%（" + (done / 1024 / 1024) + " MB）"
                                : "下载中 " + (done / 1024 / 1024) + " MB");
                    }
                }
            }
            moveAtomically(tmp, target);
            return true;
        } finally {
            conn.disconnect();
        }
    }

    private static void moveAtomically(Path tmp, Path target) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String hostOf(String url) {
        try {
            return new URL(url).getHost();
        } catch (Exception e) {
            return url;
        }
    }
}
