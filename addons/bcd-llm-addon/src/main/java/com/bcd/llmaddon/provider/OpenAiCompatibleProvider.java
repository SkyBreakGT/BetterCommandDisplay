package com.bcd.llmaddon.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

public final class OpenAiCompatibleProvider implements ChatProvider {

    private static final HttpClient SHARED = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final EndpointConfig cfg;
    private final String apiKey;

    public OpenAiCompatibleProvider(EndpointConfig cfg) {
        this.cfg = cfg;
        this.apiKey = cfg.resolveApiKey();
    }

    @Override
    public String id() {
        return cfg.id();
    }

    @Override
    public String model() {
        return cfg.model();
    }

    @Override
    public Response chat(List<Message> messages, Options options) throws ProviderException {
        String endpoint = endpoint();
        if (endpoint.isEmpty()) {
            throw ProviderException.network("未配置 baseUrl", null);
        }
        JsonObject body = new JsonObject();
        body.addProperty("model", cfg.model());
        body.addProperty("temperature", options.temperature());
        body.addProperty("max_tokens", options.maxTokens());
        body.addProperty("stream", false);
        JsonArray arr = new JsonArray();
        for (Message m : messages) {
            JsonObject o = new JsonObject();
            o.addProperty("role", m.role());
            o.addProperty("content", m.content());
            arr.add(o);
        }
        body.add("messages", arr);

        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMillis(options.timeoutMs()))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        if (!apiKey.isEmpty()) {
            rb.header("Authorization", "Bearer " + apiKey);
        }

        HttpResponse<String> resp;
        try {
            resp = SHARED.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw ProviderException.timeout("请求超时（" + options.timeoutMs() + "ms）");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProviderException.network("请求被中断", e);
        } catch (Exception e) {
            throw ProviderException.network("连接失败：" + e.getClass().getSimpleName(), e);
        }

        int code = resp.statusCode();
        if (code < 200 || code >= 300) {
            throw ProviderException.http(code, resp.body());
        }
        String text;
        try {
            JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
            JsonArray choices = root.getAsJsonArray("choices");
            if (choices == null || choices.isEmpty()) {
                throw ProviderException.empty("响应缺少 choices");
            }
            JsonObject msg = choices.get(0).getAsJsonObject().getAsJsonObject("message");
            if (msg == null || !msg.has("content")) {
                throw ProviderException.empty("响应缺少 message.content");
            }
            text = msg.get("content").getAsString();
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw ProviderException.empty("响应解析失败：" + e.getClass().getSimpleName());
        }
        if (text == null || text.isBlank()) {
            throw ProviderException.empty("模型返回空内容");
        }
        return new Response(text, cfg.id(), cfg.model());
    }

    private String endpoint() {
        String base = cfg.baseUrl();
        if (base.isEmpty()) {
            return "";
        }
        return base.endsWith("/chat/completions") ? base : base + "/chat/completions";
    }
}
