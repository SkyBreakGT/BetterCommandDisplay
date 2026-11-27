package com.bcd.llmaddon.provider;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

// 节点配置装载：config/bcd-llm/providers.json。
// 文件不存在时生成一份全禁用的模板（玩家不配置就不会产生任何网络请求）。
// enabled=false 的节点不进入路由链。
public final class ProviderRegistry {

    private static final Logger LOG = LoggerFactory.getLogger("BCD-LLM");
    private static final Path CONFIG_FILE = FMLPaths.CONFIGDIR.get()
            .resolve("bcd-llm").resolve("providers.json");
    private static volatile ChatRouter router;

    private ProviderRegistry() {
    }

    public static ChatRouter router() {
        ChatRouter r = router;
        if (r != null) {
            return r;
        }
        synchronized (ProviderRegistry.class) {
            if (router == null) {
                router = build();
            }
            return router;
        }
    }

    // 配置改动后调用（/bcdllm reload 或设置界面保存）
    public static synchronized void reload() {
        router = build();
    }

    public static Path configFile() {
        return CONFIG_FILE;
    }

    // 当前全部节点配置（含未启用的），供诊断界面展示
    public static List<EndpointConfig> configs() {
        return loadConfigs();
    }

    // 切换节点启用状态并立即持久化 + 重建路由链。
    // 只改 enabled 一个字段，其余字段（含注释、玩家自定义项）原样保留，
    // 因此不能用「解析成对象再整体重写」的做法
    public static synchronized boolean toggleEnabled(String id) {
        if (id == null || id.isBlank() || !Files.isRegularFile(CONFIG_FILE)) {
            return false;
        }
        try {
            String text = Files.readString(CONFIG_FILE, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            JsonArray arr = root.has("providers") ? root.getAsJsonArray("providers") : null;
            if (arr == null) {
                return false;
            }
            boolean found = false;
            boolean now = false;
            for (JsonElement e : arr) {
                if (!e.isJsonObject()) {
                    continue;
                }
                JsonObject o = e.getAsJsonObject();
                if (id.equals(str(o, "id"))) {
                    now = !bool(o, "enabled", false);
                    o.addProperty("enabled", now);
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
            Files.writeString(CONFIG_FILE,
                    new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(root),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            reload();
            LOG.info("[BCD-LLM] 节点 {} 已{}", id, now ? "启用" : "禁用");
            return true;
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 切换节点 {} 状态失败：{}", id, t.toString());
            return false;
        }
    }

    private static ChatRouter build() {
        List<EndpointConfig> configs = loadConfigs();
        List<ChatProvider> chain = new ArrayList<>();
        for (EndpointConfig cfg : configs) {
            if (!cfg.enabled()) {
                continue;
            }
            try {
                ChatProvider p = "anthropic".equals(cfg.type())
                        ? new AnthropicProvider(cfg)
                        : new OpenAiCompatibleProvider(cfg);
                chain.add(p);
                LOG.info("[BCD-LLM] 已启用推理节点 {}（{} / {}，key={}）",
                        cfg.id(), cfg.type(), cfg.model(), cfg.hasKey() ? "已配置" : "无");
            } catch (Throwable t) {
                LOG.warn("[BCD-LLM] 节点 {} 初始化失败：{}", cfg.id(), t.toString());
            }
        }
        chain.sort(Comparator.comparingInt(p -> priorityOf(p.id(), configs)));
        return new ChatRouter(chain);
    }

    private static int priorityOf(String id, List<EndpointConfig> configs) {
        for (EndpointConfig c : configs) {
            if (c.id().equals(id)) {
                return c.priority();
            }
        }
        return Integer.MAX_VALUE;
    }

    private static List<EndpointConfig> loadConfigs() {
        try {
            if (!Files.isRegularFile(CONFIG_FILE)) {
                writeTemplate();
                return List.of();
            }
            String text = Files.readString(CONFIG_FILE, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            JsonArray arr = root.has("providers") ? root.getAsJsonArray("providers") : new JsonArray();
            List<EndpointConfig> out = new ArrayList<>();
            for (JsonElement e : arr) {
                if (!e.isJsonObject()) {
                    continue;
                }
                JsonObject o = e.getAsJsonObject();
                out.add(new EndpointConfig(
                        str(o, "id"),
                        str(o, "type"),
                        str(o, "baseUrl"),
                        str(o, "model"),
                        str(o, "apiKeyEnv"),
                        str(o, "apiKey"),
                        num(o, "priority", 100),
                        num(o, "timeoutMs", 20000),
                        dbl(o, "temperature", 0.3),
                        num(o, "maxTokens", 512),
                        bool(o, "enabled", false)));
            }
            return out;
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 节点配置读取失败，按无节点处理：{}", t.toString());
            return List.of();
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    private static int num(JsonObject o, String key, int def) {
        try {
            return o.has(key) ? o.get(key).getAsInt() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static double dbl(JsonObject o, String key, double def) {
        try {
            return o.has(key) ? o.get(key).getAsDouble() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean bool(JsonObject o, String key, boolean def) {
        try {
            return o.has(key) ? o.get(key).getAsBoolean() : def;
        } catch (Throwable t) {
            return def;
        }
    }

    // 首次生成的模板：全部 enabled=false，玩家填好 key 并改成 true 才启用
    private static void writeTemplate() {
        String template = """
                {
                  "_comment": "BCD AI 节点配置。priority 越小越先尝试；enabled 改成 true 才启用。\\n\\napiKey 留空时从 apiKeyEnv 指定的系统环境变量读取（推荐）。\\n也可以填加密串（enc:...），通过 /bcdllm encrypt <key> 生成。",
                  "providers": [
                    {
                      "id": "deepseek",
                      "type": "openai",
                      "baseUrl": "https://api.deepseek.com/v1",
                      "model": "deepseek-chat",
                      "apiKeyEnv": "DEEPSEEK_API_KEY",
                      "apiKey": "",
                      "priority": 0,
                      "timeoutMs": 20000,
                      "temperature": 0.3,
                      "maxTokens": 512,
                      "enabled": false
                    },
                    {
                      "id": "ollama",
                      "type": "openai",
                      "baseUrl": "http://127.0.0.1:11434/v1",
                      "model": "qwen2.5:7b",
                      "apiKeyEnv": "",
                      "apiKey": "",
                      "priority": 10,
                      "enabled": false
                    },
                    {
                      "id": "anthropic",
                      "type": "anthropic",
                      "baseUrl": "https://api.anthropic.com",
                      "model": "claude-3-5-sonnet-latest",
                      "apiKeyEnv": "ANTHROPIC_API_KEY",
                      "apiKey": "",
                      "priority": 20,
                      "enabled": false
                    }
                  ]
                }
                """;
        try {
            Files.createDirectories(CONFIG_FILE.getParent());
            Files.writeString(CONFIG_FILE, template, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            LOG.info("[BCD-LLM] 已生成节点配置模板：{}（默认全部禁用）", CONFIG_FILE);
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 节点配置模板写入失败：{}", t.toString());
        }
    }
}
