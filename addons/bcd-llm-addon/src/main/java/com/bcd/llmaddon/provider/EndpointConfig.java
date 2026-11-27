package com.bcd.llmaddon.provider;

// 单个推理节点的配置。对应 config/bcd-llm/providers.json 里 providers[] 的一项。
// type 决定用哪个适配器：
//   openai    —— OpenAI / DeepSeek / Ollama / 任何 OpenAI 兼容端点
//   anthropic —— Anthropic Messages API
public record EndpointConfig(String id, String type, String baseUrl, String model,
                             String apiKeyEnv, String apiKey, int priority,
                             int timeoutMs, double temperature, int maxTokens, boolean enabled) {

    public EndpointConfig {
        if (id == null || id.isBlank()) {
            id = "unnamed";
        }
        if (type == null || type.isBlank()) {
            type = "openai";
        }
        type = type.toLowerCase(java.util.Locale.ROOT);
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "openai".equals(type) ? "https://api.openai.com/v1" : "";
        }
        // 去掉末尾斜杠，拼接路径时不会出现双斜杠
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        if (model == null) {
            model = "";
        }
        if (timeoutMs <= 0) {
            timeoutMs = 20000;
        }
        if (maxTokens <= 0) {
            maxTokens = 512;
        }
        if (temperature < 0) {
            temperature = 0.3;
        }
    }

    // 解析实际使用的 key：环境变量优先，其次配置文件里的 apiKey（可带 enc: 前缀的密文）
    public String resolveApiKey() {
        if (apiKeyEnv != null && !apiKeyEnv.isBlank()) {
            try {
                String v = System.getenv(apiKeyEnv.trim());
                if (v != null && !v.isBlank()) {
                    return v.trim();
                }
            } catch (Throwable ignored) {
                // SecurityManager 或受限环境读不到环境变量时退回配置文件
            }
        }
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        String k = apiKey.trim();
        if (k.startsWith("enc:")) {
            try {
                return SecureStore.decrypt(k.substring(4));
            } catch (Throwable t) {
                return "";
            }
        }
        return k;
    }

    // 日志用：只暴露有没有 key，绝不打印内容
    public boolean hasKey() {
        return !resolveApiKey().isEmpty();
    }
}
