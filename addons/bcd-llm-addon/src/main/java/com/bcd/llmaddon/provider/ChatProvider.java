package com.bcd.llmaddon.provider;

import java.util.List;

// 统一聊天推理契约（v7.0 §2.1 Provider 适配器模式）。
// 各服务商（OpenAI / DeepSeek / Ollama / Anthropic）由适配器映射到这套结构，
// 路由层只认这个接口，不关心底层 JSON 字段与鉴权方式的差异。
public interface ChatProvider {

    // 稳定标识，用于日志与路由配置
    String id();

    // 模型名，便于日志定位
    String model();

    // 同步调用。实现方必须设置连接/读取超时，禁止无限阻塞。
    // 失败时抛 ProviderException，由路由层决定是否降级到下一个节点。
    Response chat(List<Message> messages, Options options) throws ProviderException;

    record Message(String role, String content) {
        public Message {
            if (role == null || role.isBlank()) {
                role = "user";
            }
            if (content == null) {
                content = "";
            }
        }

        public static Message system(String content) {
            return new Message("system", content);
        }

        public static Message user(String content) {
            return new Message("user", content);
        }

        public static Message assistant(String content) {
            return new Message("assistant", content);
        }
    }

    record Options(double temperature, int maxTokens, int timeoutMs) {
        public static final Options DEFAULT = new Options(0.3, 512, 20000);

        public Options {
            // 防止配置写 0 或负数导致请求被服务端拒绝
            if (maxTokens <= 0) {
                maxTokens = 512;
            }
            if (timeoutMs <= 0) {
                timeoutMs = 20000;
            }
            if (temperature < 0) {
                temperature = 0;
            }
            if (temperature > 2) {
                temperature = 2;
            }
        }
    }

    record Response(String text, String providerId, String model) {
        public Response {
            if (text == null) {
                text = "";
            }
        }
    }
}
