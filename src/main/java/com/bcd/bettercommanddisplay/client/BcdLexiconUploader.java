package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;

// 词库投稿：POST /api/lexicons，API Key 走 Bearer
// 站点按 modId+style 查重，重复投稿回 409
public final class BcdLexiconUploader {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public record Result(boolean ok, String message) {
    }

    private BcdLexiconUploader() {
    }

    public static void uploadAsync(String target, Consumer<Result> onDone) {
        BcdExecutors.runIo(() -> {
            Result r;
            try {
                r = upload(target);
            } catch (Throwable t) {
                r = new Result(false, "上传失败：" + t.getMessage());
            }
            Result done = r;
            Minecraft.getInstance().execute(() -> onDone.accept(done));
        });
    }

    private static Result upload(String target) throws Exception {
        String key = BcdConfig.UPLOAD_API_KEY.get().trim();
        if (key.isEmpty()) {
            return new Result(false, "未配置 API Key");
        }
        String base = BcdConfig.LEXICON_UPDATE_URL.get();
        if (base == null || base.isBlank()) {
            return new Result(false, "未配置站点地址");
        }
        URI endpoint = URI.create(base.trim()).resolve("/api/lexicons");

        LexiconLoader.LexiconFile f = LexiconManager.files().get(target);
        if (f == null) {
            return new Result(false, "词库未加载");
        }
        Path src = LexiconManager.sourceFileOf(f.modId(), f.style());
        if (src == null || !Files.isRegularFile(src)) {
            return new Result(false, "找不到词库源文件");
        }
        String content = Files.readString(src, StandardCharsets.UTF_8);

        // 字段与站点 routes/lexicon.js 的投稿分支一一对应
        JsonObject body = new JsonObject();
        body.addProperty("content", content);
        body.addProperty("modId", f.modId());
        body.addProperty("style", f.style() == null ? "" : f.style());
        body.addProperty("name", f.cname().isBlank() ? f.modId() : f.cname());
        body.addProperty("cname", f.cname());
        body.addProperty("author", f.author());
        body.addProperty("gameVersion", f.gameVersion() == null ? "" : f.gameVersion());
        body.addProperty("modVersion", f.modVersion() == null ? "" : f.modVersion());

        HttpRequest req = HttpRequest.newBuilder(endpoint)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        String text = resp.body() == null ? "" : resp.body().trim();
        JsonObject o = null;
        try {
            if (text.startsWith("{")) {
                o = JsonParser.parseString(text).getAsJsonObject();
            }
        } catch (Exception ignored) {
            // 非 JSON 响应按状态码报错
        }
        if (resp.statusCode() == 200) {
            String id = o != null && o.has("id") ? o.get("id").getAsString() : "";
            return new Result(true, "已提交审核 " + id);
        }
        String err = o != null && o.has("error") ? o.get("error").getAsString() : ("HTTP " + resp.statusCode());
        return new Result(false, err);
    }
}
