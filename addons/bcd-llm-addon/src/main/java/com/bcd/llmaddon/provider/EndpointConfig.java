package com.bcd.llmaddon.provider;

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

    public String resolveApiKey() {
        if (apiKeyEnv != null && !apiKeyEnv.isBlank()) {
            try {
                String v = System.getenv(apiKeyEnv.trim());
                if (v != null && !v.isBlank()) {
                    return v.trim();
                }
            } catch (Throwable ignored) {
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

    public boolean hasKey() {
        return !resolveApiKey().isEmpty();
    }
}
