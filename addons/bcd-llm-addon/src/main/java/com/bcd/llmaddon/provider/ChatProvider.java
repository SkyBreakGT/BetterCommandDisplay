package com.bcd.llmaddon.provider;

import java.util.List;

public interface ChatProvider {

    String id();

    String model();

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
