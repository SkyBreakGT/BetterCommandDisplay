package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

// 词库更新：拉清单对比本地版本，下载后校验 SHA-256 并重载
// 只在玩家点「检查更新」时联网，不后台轮询
// 清单格式见 docs/词库站API对接.md
public final class BcdLexiconUpdater {
    // 与 LexiconLoader 一致，单文件上限 32 MiB
    private static final long MAX_FILE_BYTES = 32L * 1024 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    // 每次 new 会泄漏线程池，HttpClient 不自动 close
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
    // 304 时复用上次清单正文
    private static volatile String manifestUrl;
    private static volatile String manifestEtag;
    private static volatile String manifestBody;

    public record UpdateItem(String modId, String style, String remoteVersion, String localVersion,
                             String url, String sha256, String description) {
        public boolean hasUpdate() {
            return localVersion == null || !localVersion.equals(remoteVersion);
        }

        // 多风格带上 /style，避免两条同名提示分不清
        public String label() {
            return style == null || style.isBlank() ? modId : modId + "/" + style;
        }
    }

    public record UpdateResult(int updated, int failed, List<String> messages) {
    }

    private BcdLexiconUpdater() {
    }

    // 网络异常抛给调用方处理
    public static List<UpdateItem> checkForUpdates() throws Exception {
        String url = BcdConfig.LEXICON_UPDATE_URL.get();
        if (url == null || url.isBlank()) {
            return List.of();
        }
        JsonObject root = JsonParser.parseString(fetchManifest(url.trim())).getAsJsonObject();
        JsonArray arr = root.has("lexicons") ? root.getAsJsonArray("lexicons") : new JsonArray();
        Map<String, String> local = localVersions();
        List<UpdateItem> out = new ArrayList<>();
        for (JsonElement e : arr) {
            if (!e.isJsonObject()) {
                continue;
            }
            JsonObject o = e.getAsJsonObject();
            String modId = str(o, "modId");
            String style = str(o, "style");
            String version = str(o, "version");
            String dlUrl = str(o, "url");
            if (modId.isEmpty() || dlUrl.isEmpty()) {
                continue;
            }
            String localVer = local.get(fileKey(modId, style));
            if (localVer == null || !localVer.equals(version)) {
                out.add(new UpdateItem(modId, style, version, localVer, dlUrl,
                        str(o, "sha256"), str(o, "description")));
            }
        }
        return out;
    }

    public static UpdateResult performUpdate(List<UpdateItem> items) {
        int updated = 0, failed = 0;
        List<String> messages = new ArrayList<>();
        Path lexDir = LexiconManager.lexiconDir();
        try {
            Files.createDirectories(lexDir);
        } catch (Exception e) {
            messages.add("词库目录创建失败：" + e.getMessage());
            return new UpdateResult(0, items.size(), messages);
        }
        for (UpdateItem item : items) {
            try {
                Path tmp = downloadToTemp(item.url());
                if (!item.sha256().isEmpty()) {
                    String actual = sha256(tmp);
                    if (!actual.equalsIgnoreCase(item.sha256())) {
                        Files.deleteIfExists(tmp);
                        failed++;
                        messages.add(item.label() + " SHA-256 校验失败，已丢弃");
                        continue;
                    }
                }
                // 越界防护复用 sourceFileOf
                Path dest = LexiconManager.sourceFileOf(item.modId(), item.style());
                if (dest == null) {
                    Files.deleteIfExists(tmp);
                    failed++;
                    messages.add(item.label() + " modId 非法，已跳过");
                    continue;
                }
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
                updated++;
                messages.add(item.label() + " 已更新到 " + item.remoteVersion());
            } catch (Exception e) {
                failed++;
                messages.add(item.label() + " 更新失败：" + e.getMessage());
                BetterCommandDisplay.LOGGER.warn("[BCD] 词库更新 {} 失败：{}", item.label(), e.toString());
            }
        }
        if (updated > 0) {
            LexiconManager.reload();
        }
        return new UpdateResult(updated, failed, messages);
    }

    public static void checkAndUpdateAsync(Consumer<UpdateResult> onDone, Consumer<Throwable> onError) {
        BcdExecutors.runIo(() -> {
            try {
                List<UpdateItem> items = checkForUpdates();
                UpdateResult r = items.isEmpty()
                        ? new UpdateResult(0, 0, List.of("已是最新版本"))
                        : performUpdate(items);
                if (onDone != null) {
                    onDone.accept(r);
                }
            } catch (Throwable t) {
                if (onError != null) {
                    onError.accept(t);
                } else {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 词库更新失败：{}", t.toString());
                }
            }
        });
    }

    private static Map<String, String> localVersions() {
        Map<String, String> out = new HashMap<>();
        for (Path p : LexiconManager.lexiconFiles()) {
            try {
                String n = p.getFileName().toString();
                if (n.endsWith(".zip")) {
                    for (LexiconLoader.LexiconFile f : LexiconLoader.loadZip(p)) {
                        out.put(fileKey(f.modId(), f.style()), f.modVersion());
                    }
                } else {
                    LexiconLoader.LexiconFile f = LexiconLoader.load(p);
                    out.put(fileKey(f.modId(), f.style()), f.modVersion());
                }
            } catch (Exception e) {
                // 读不出版本的文件当作需要更新
            }
        }
        return out;
    }

    // 同 modId 不同风格各自独立，避免互相覆盖
    private static String fileKey(String modId, String style) {
        String st = style == null ? "" : style.trim();
        return modId.toLowerCase(Locale.ROOT) + "@" + st.toLowerCase(Locale.ROOT);
    }

    // 首次请求记 ETag，之后带 If-None-Match
    private static String fetchManifest(String url) throws Exception {
        boolean sameUrl = url.equals(manifestUrl);
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .GET();
        if (sameUrl && manifestEtag != null) {
            b.header("If-None-Match", manifestEtag);
        }
        HttpResponse<String> resp = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() == 304 && sameUrl && manifestBody != null) {
            return manifestBody;
        }
        if (resp.statusCode() != 200) {
            throw new RuntimeException("HTTP " + resp.statusCode());
        }
        String body = resp.body();
        manifestUrl = url;
        manifestBody = body;
        manifestEtag = resp.headers().firstValue("etag").orElse(null);
        return body;
    }

    private static Path downloadToTemp(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .GET()
                .build();
        Path tmp = Files.createTempFile("bcd-lex-update-", ".tmp");
        boolean success = false;
        try {
            HttpResponse<InputStream> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (resp.statusCode() != 200) {
                throw new RuntimeException("下载 HTTP " + resp.statusCode());
            }
            try (InputStream in = resp.body();
                 java.io.OutputStream out = Files.newOutputStream(tmp,
                         java.nio.file.StandardOpenOption.CREATE,
                         java.nio.file.StandardOpenOption.TRUNCATE_EXISTING)) {
                long copied = 0;
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    copied += n;
                    if (copied > MAX_FILE_BYTES) {
                        throw new RuntimeException("词库文件超过 " + (MAX_FILE_BYTES / 1024 / 1024) + " MiB，已拒绝");
                    }
                    out.write(buf, 0, n);
                }
            }
            success = true;
            return tmp;
        } finally {
            if (!success) {
                Files.deleteIfExists(tmp);
            }
        }
    }

    private static String sha256(Path p) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(p)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static String str(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return "";
        }
        return o.get(key).getAsString();
    }
}
