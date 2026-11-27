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

// Anthropic Messages API 适配器。
// 与 OpenAI 的差异：system 消息要提到顶层 system 字段、鉴权用 x-api-key、
// 必须带 anthropic-version、响应文本在 content[].text 而不是 choices[].message.content。
public final class AnthropicProvider implements ChatProvider {

    private static final String API_VERSION = "2023-06-01";
    private static final HttpClient SHARED = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final EndpointConfig cfg;
    private final String apiKey;

    public AnthropicProvider(EndpointConfig cfg) {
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
        if (apiKey.isEmpty()) {
            throw ProviderException.network("缺少 API Key（apiKeyEnv / apiKey 均未配置）", null);
        }
        StringBuilder system = new StringBuilder();
        JsonArray arr = new JsonArray();
        for (Message m : messages) {
            if ("system".equalsIgnoreCase(m.role())) {
                if (system.length() > 0) {
                    system.append('\n');
                }
                system.append(m.content());
                continue;
            }
            JsonObject o = new JsonObject();
            o.addProperty("role", "assistant".equalsIgnoreCase(m.role()) ? "assistant" : "user");
            o.addProperty("content", m.content());
            arr.add(o);
        }
        // Anthropic 要求 messages 非空，且第一条不能是 assistant
        if (arr.isEmpty()) {
            JsonObject o = new JsonObject();
            o.addProperty("role", "user");
            o.addProperty("content", " ");
            arr.add(o);
        }

        JsonObject body = new JsonObject();
        body.addProperty("model", cfg.model());
        body.addProperty("max_tokens", options.maxTokens());
        body.addProperty("temperature", options.temperature());
        if (system.length() > 0) {
            body.addProperty("system", system.toString());
        }
        body.add("messages", arr);

        HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofMillis(options.timeoutMs()))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("x-api-key", apiKey)
                .header("anthropic-version", API_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> resp;
        try {
            resp = SHARED.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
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
            JsonArray content = root.getAsJsonArray("content");
            if (content == null || content.isEmpty()) {
                throw ProviderException.empty("响应缺少 content");
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < content.size(); i++) {
                JsonObject part = content.get(i).getAsJsonObject();
                if (part.has("text")) {
                    sb.append(part.get("text").getAsString());
                }
            }
            text = sb.toString();
        } catch (ProviderException e) {
            throw e;
        } catch (Exception e) {
            throw ProviderException.empty("响应解析失败：" + e.getClass().getSimpleName());
        }
        if (text.isBlank()) {
            throw ProviderException.empty("模型返回空内容");
        }
        return new Response(text, cfg.id(), cfg.model());
    }

    private String endpoint() {
        String base = cfg.baseUrl();
        if (base.isEmpty()) {
            return "";
        }
        return base.endsWith("/v1/messages") ? base : base + "/v1/messages";
    }
}
