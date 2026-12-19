package com.bcd.llmaddon.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ProxyServer {

    private static final Logger LOG = LoggerFactory.getLogger("BCD-LLM");
    private static final Path CONFIG = FMLPaths.CONFIGDIR.get().resolve("bcd-llm").resolve("proxy.json");
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static volatile HttpServer server;
    private static volatile int boundPort = -1;
    private static volatile boolean shutdownHooked;
    private static final ExecutorService EXEC = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "BCD-LLM-Proxy");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private ProxyServer() {
    }

    public static Path configFile() {
        return CONFIG;
    }

    public static boolean running() {
        return server != null;
    }

    public static int port() {
        return boundPort;
    }

    public static String status() {
        return running() ? "运行中 · 127.0.0.1:" + boundPort : "已停止";
    }

    public static boolean toggle() {
        if (running()) {
            stop();
            writeEnabled(false);
            return false;
        }
        boolean ok = start();
        writeEnabled(ok);
        return ok;
    }

    public static void startIfEnabled() {
        try {
            if (boolOf(loadConfig(), "enabled", false)) {
                start();
            }
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 代理自动启动失败：{}", t.toString());
        }
    }

    public static synchronized boolean start() {
        if (server != null) {
            return true;
        }
        JsonObject cfg = loadConfig();
        int port = intOf(cfg, "port", 8747);
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
            s.setExecutor(EXEC);
            String token = strOf(cfg, "token", "");
            s.createContext("/", ex -> handle(ex, token));
            s.createContext("/v1/", ex -> handle(ex, token));
            s.start();
            server = s;
            boundPort = s.getAddress().getPort();
            if (!shutdownHooked) {
                shutdownHooked = true;
                try {
                    Runtime.getRuntime().addShutdownHook(new Thread(ProxyServer::stop, "BCD-LLM-Proxy-Stop"));
                } catch (Throwable ignored) {
                }
            }
            LOG.info("[BCD-LLM] 本地代理已启动：http://127.0.0.1:{}", boundPort);
            return true;
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 本地代理启动失败（端口 {}）：{}", port, t.toString());
            server = null;
            boundPort = -1;
            return false;
        }
    }

    public static synchronized void stop() {
        HttpServer s = server;
        server = null;
        boundPort = -1;
        if (s != null) {
            try {
                s.stop(0);
                LOG.info("[BCD-LLM] 本地代理已停止");
            } catch (Throwable t) {
                LOG.warn("[BCD-LLM] 本地代理停止异常：{}", t.toString());
            }
        }
    }

    public static synchronized void reload() {
        boolean was = running();
        stop();
        if (was) {
            start();
        }
    }

    private static void handle(HttpExchange ex, String token) {
        try {
            if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
                ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Authorization, Content-Type");
                ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
                send(ex, 204, "application/json", new byte[0]);
                return;
            }
            if (!token.isEmpty()) {
                String auth = ex.getRequestHeaders().getFirst("Authorization");
                if (auth == null || !auth.equals("Bearer " + token)) {
                    sendJson(ex, 401, "{\"error\":{\"message\":\"invalid token\"}}");
                    return;
                }
            }
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
            if ("GET".equals(method) && "/v1/models".equals(path)) {
                sendJson(ex, 200, modelsJson());
                return;
            }
            if (!"POST".equals(method)) {
                sendJson(ex, 405, "{\"error\":{\"message\":\"method not allowed\"}}");
                return;
            }
            byte[] body = readBody(ex);
            if (body == null) {
                sendJson(ex, 413, "{\"error\":{\"message\":\"body too large\"}}");
                return;
            }
            switch (path) {
                case "/v1/chat/completions" -> chat(ex, body);
                case "/v1/translate" -> translate(ex, body);
                case "/v1/images/generations" -> forward(ex, body, "images", "/images/generations");
                case "/v1/audio/transcriptions" -> forward(ex, body, "stt", "/audio/transcriptions");
                case "/v1/audio/speech" -> forward(ex, body, "tts", "/audio/speech");
                default -> sendJson(ex, 404, "{\"error\":{\"message\":\"unknown endpoint\"}}");
            }
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 代理请求失败：{}", t.toString());
            try {
                sendJson(ex, 500, "{\"error\":{\"message\":\"proxy failure\"}}");
            } catch (Throwable ignored) {
            }
        } finally {
            ex.close();
        }
    }

    private static void chat(HttpExchange ex, byte[] body) throws IOException {
        JsonObject req = parse(body);
        JsonArray arr = req != null && req.has("messages") && req.get("messages").isJsonArray()
                ? req.getAsJsonArray("messages") : null;
        if (arr == null || arr.isEmpty()) {
            sendJson(ex, 400, "{\"error\":{\"message\":\"messages is required\"}}");
            return;
        }
        List<ChatProvider.Message> messages = new java.util.ArrayList<>();
        for (JsonElement e : arr) {
            if (!e.isJsonObject()) {
                continue;
            }
            JsonObject o = e.getAsJsonObject();
            messages.add(new ChatProvider.Message(strOf(o, "role", "user"), strOf(o, "content", "")));
        }
        double temp = req.has("temperature") ? req.get("temperature").getAsDouble() : 0.3;
        int max = req.has("max_tokens") ? req.get("max_tokens").getAsInt() : 512;
        ChatProvider.Options options = new ChatProvider.Options(temp, max, 60000);
        ChatProvider.Response resp;
        try {
            resp = ProviderRegistry.router().chat(messages, options);
        } catch (ProviderException e) {
            int code = e.statusCode() > 0 ? 502 : 503;
            sendJson(ex, code, "{\"error\":{\"message\":" + quote(e.getMessage()) + "}}");
            return;
        }
        JsonObject out = new JsonObject();
        out.addProperty("id", "bcd-proxy");
        out.addProperty("object", "chat.completion");
        out.addProperty("model", resp.model());
        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", resp.text());
        choice.add("message", msg);
        choice.addProperty("finish_reason", "stop");
        JsonArray choices = new JsonArray();
        choices.add(choice);
        out.add("choices", choices);
        JsonObject usage = new JsonObject();
        usage.addProperty("provider", resp.providerId());
        out.add("bcd_usage", usage);
        sendJson(ex, 200, out.toString());
    }

    private static void translate(HttpExchange ex, byte[] body) throws IOException {
        JsonObject req = parse(body);
        if (req == null || !req.has("text")) {
            sendJson(ex, 400, "{\"error\":{\"message\":\"text is required\"}}");
            return;
        }
        String text = req.get("text").getAsString();
        String from = strOf(req, "from", "auto");
        String to = strOf(req, "to", "zh");
        try {
            String out = LlmTranslateProvider.instance().translate(text, from, to).join();
            JsonObject resp = new JsonObject();
            resp.addProperty("translation", out);
            resp.addProperty("from", from);
            resp.addProperty("to", to);
            sendJson(ex, 200, resp.toString());
        } catch (Throwable t) {
            sendJson(ex, 502, "{\"error\":{\"message\":\"translation failed\"}}");
        }
    }

    private static void forward(HttpExchange ex, byte[] body, String capability, String defaultPath) throws IOException {
        EndpointConfig cfg = firstOpenAiEndpoint();
        if (cfg == null) {
            sendJson(ex, 503, "{\"error\":{\"message\":\"no enabled openai-compatible provider\"}}");
            return;
        }
        JsonObject proxyCfg = loadConfig();
        String path = capabilityPath(proxyCfg, capability, defaultPath);
        String url = cfg.baseUrl().endsWith(path) ? cfg.baseUrl() : cfg.baseUrl() + path;
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", ex.getRequestHeaders().getFirst("Content-Type") != null
                        ? ex.getRequestHeaders().getFirst("Content-Type") : "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        String key = cfg.resolveApiKey();
        if (!key.isEmpty()) {
            rb.header("Authorization", "Bearer " + key);
        }
        try {
            HttpResponse<byte[]> resp = HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofByteArray());
            String contentType = resp.headers().firstValue("Content-Type").orElse("application/json");
            send(ex, resp.statusCode(), contentType, resp.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            sendJson(ex, 502, "{\"error\":{\"message\":\"interrupted\"}}");
        } catch (Exception e) {
            LOG.warn("[BCD-LLM] 代理透传 {} 失败：{}", capability, e.toString());
            sendJson(ex, 502, "{\"error\":{\"message\":\"upstream failed\"}}");
        }
    }

    private static String modelsJson() {
        JsonObject root = new JsonObject();
        JsonArray data = new JsonArray();
        try {
            for (EndpointConfig cfg : ProviderRegistry.configs()) {
                if (!cfg.enabled()) {
                    continue;
                }
                JsonObject o = new JsonObject();
                o.addProperty("id", cfg.id() + "/" + cfg.model());
                o.addProperty("object", "model");
                o.addProperty("provider", cfg.type());
                data.add(o);
            }
        } catch (Throwable ignored) {
        }
        root.add("data", data);
        root.addProperty("chain", BcdChatApi.describeRoutes());
        return root.toString();
    }

    private static EndpointConfig firstOpenAiEndpoint() {
        try {
            for (EndpointConfig cfg : ProviderRegistry.configs()) {
                if (cfg.enabled() && "openai".equals(cfg.type())) {
                    return cfg;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String capabilityPath(JsonObject cfg, String capability, String def) {
        try {
            if (cfg.has("capabilityPaths") && cfg.get("capabilityPaths").isJsonObject()) {
                JsonObject paths = cfg.getAsJsonObject("capabilityPaths");
                if (paths.has(capability)) {
                    String p = paths.get(capability).getAsString();
                    if (p != null && p.startsWith("/")) {
                        return p;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return def;
    }

    private static byte[] readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BODY) {
                    return null;
                }
            }
            return out.toByteArray();
        }
    }

    private static JsonObject parse(byte[] body) {
        try {
            String s = new String(body, StandardCharsets.UTF_8);
            if (s.startsWith("\uFEFF")) {
                s = s.substring(1);
            }
            JsonElement e = JsonParser.parseString(s);
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void sendJson(HttpExchange ex, int code, String json) throws IOException {
        send(ex, code, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int code, String contentType, byte[] data) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        if (data.length == 0) {
            ex.sendResponseHeaders(code, -1);
            return;
        }
        ex.sendResponseHeaders(code, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private static JsonObject loadConfig() {
        try {
            if (!Files.isRegularFile(CONFIG)) {
                writeTemplate();
                return new JsonObject();
            }
            String text = Files.readString(CONFIG, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            JsonElement e = JsonParser.parseString(text);
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 代理配置读取失败，按默认值处理：{}", t.toString());
            return new JsonObject();
        }
    }

    private static void writeEnabled(boolean enabled) {
        try {
            JsonObject root = loadConfig();
            root.addProperty("enabled", enabled);
            Files.createDirectories(CONFIG.getParent());
            Files.writeString(CONFIG, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(root),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 代理配置写入失败：{}", t.toString());
        }
    }

    private static void writeTemplate() {
        String tpl = """
                {
                  "_comment": "BCD 本地代理。enabled=true 时启动 http://127.0.0.1:port，供其它模组/工具接入。\\n只监听本机回环地址；token 非空时要求 Authorization: Bearer <token>。\\ncapabilityPaths 可把图像/语音等能力映射到自建网关的实际路径。",
                  "enabled": false,
                  "port": 8747,
                  "token": "",
                  "capabilityPaths": {
                    "images": "/images/generations",
                    "stt": "/audio/transcriptions",
                    "tts": "/audio/speech"
                  }
                }
                """;
        try {
            Files.createDirectories(CONFIG.getParent());
            Files.writeString(CONFIG, tpl, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            LOG.info("[BCD-LLM] 已生成代理配置模板：{}（默认关闭）", CONFIG);
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 代理配置模板写入失败：{}", t.toString());
        }
    }

    private static String quote(String s) {
        if (s == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String strOf(JsonObject o, String key, String def) {        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static int intOf(JsonObject o, String key, int def) {
        try {
            return o.has(key) ? o.get(key).getAsInt() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean boolOf(JsonObject o, String key, boolean def) {
        try {
            return o.has(key) ? o.get(key).getAsBoolean() : def;
        } catch (Throwable t) {
            return def;
        }
    }
}
