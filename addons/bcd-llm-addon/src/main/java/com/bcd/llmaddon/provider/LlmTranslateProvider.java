package com.bcd.llmaddon.provider;

import com.bcd.bettercommanddisplay.api.BcdTranslateProvider;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

public final class LlmTranslateProvider implements BcdTranslateProvider {

    private static final LlmTranslateProvider INSTANCE = new LlmTranslateProvider();

    private static final double TEMPERATURE = 0.1;
    private static final int MIN_TOKENS = 128;
    private static final int MAX_TOKENS = 900;

    private volatile boolean enabled = true;

    private LlmTranslateProvider() {
    }

    public static LlmTranslateProvider instance() {
        return INSTANCE;
    }

    public void setEnabled(boolean value) {
        this.enabled = value;
    }

    public boolean enabled() {
        return enabled;
    }

    @Override
    public boolean available() {
        if (!enabled) {
            return false;
        }
        try {
            return BcdChatApi.available();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public String name() {
        return "llm-addon";
    }

    @Override
    public CompletableFuture<String> translate(String text, String from, String to) {
        CompletableFuture<String> future = new CompletableFuture<>();
        if (text == null || text.isBlank()) {
            future.complete("");
            return future;
        }
        if (!available()) {
            future.completeExceptionally(new IllegalStateException("没有可用的 AI 节点"));
            return future;
        }
        String src = languageName(from);
        String dst = languageName(to);
        String system = "You are a translation engine. Translate the user's message from " + src
                + " to " + dst + ". Output only the translation, without quotes, explanations or notes."
                + " Keep @mentions, player names, command names, numbers, emoji and formatting unchanged.";
        int budget = Math.min(MAX_TOKENS, Math.max(MIN_TOKENS, text.length() * 2));
        List<ChatProvider.Message> messages = List.of(
                ChatProvider.Message.system(system),
                ChatProvider.Message.user(text));
        ChatProvider.Options options = new ChatProvider.Options(TEMPERATURE, budget, 15000);
        BcdChatApi.chatAsync(messages, options, resp -> {
            String out = clean(resp.text());
            if (out.isEmpty()) {
                future.completeExceptionally(new IllegalStateException("模型返回空译文"));
            } else {
                future.complete(out);
            }
        }, err -> future.completeExceptionally(new IllegalStateException(err)));
        return future;
    }

    private static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.startsWith("\"") && s.endsWith("\"") && s.length() > 1) {
            s = s.substring(1, s.length() - 1).trim();
        }
        if (s.startsWith("“") && s.endsWith("”") && s.length() > 1) {
            s = s.substring(1, s.length() - 1).trim();
        }
        int nl = s.indexOf('\n');
        if (nl > 0) {
            String first = s.substring(0, nl).trim();
            if (!first.isEmpty()) {
                s = first;
            }
        }
        return s;
    }

    private static String languageName(String code) {
        if (code == null || code.isBlank()) {
            return "the source language";
        }
        String c = code.toLowerCase(Locale.ROOT);
        if ("auto".equals(c)) {
            return "the detected source language";
        }
        return switch (c) {
            case "zh", "zh_cn", "zh-cn" -> "Simplified Chinese";
            case "zh_tw", "zh-tw" -> "Traditional Chinese";
            case "en" -> "English";
            case "ja" -> "Japanese";
            case "ko" -> "Korean";
            case "ru" -> "Russian";
            case "ar" -> "Arabic";
            case "fr" -> "French";
            case "de" -> "German";
            case "es" -> "Spanish";
            case "pt" -> "Portuguese";
            case "it" -> "Italian";
            case "vi" -> "Vietnamese";
            case "th" -> "Thai";
            case "id" -> "Indonesian";
            case "tr" -> "Turkish";
            case "pl" -> "Polish";
            case "nl" -> "Dutch";
            case "uk" -> "Ukrainian";
            default -> c;
        };
    }
}
