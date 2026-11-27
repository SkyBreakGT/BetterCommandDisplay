package com.bcd.llmaddon.provider;

import com.bcd.bettercommanddisplay.api.BcdTranslateProvider;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

// 翻译提供者：把主模组的聊天翻译请求转成一次精简的模型调用。
// 走同一条节点路由链（OpenAI 兼容 / Anthropic / 自建网关），因此换服务商不用改主模组。
// 契约：永远异步返回；任何失败都以异常完成，由主模组退回原文。
public final class LlmTranslateProvider implements BcdTranslateProvider {

    private static final LlmTranslateProvider INSTANCE = new LlmTranslateProvider();

    // 翻译请求的参数：温度低、上限按原文长度估算，避免模型自由发挥
    private static final double TEMPERATURE = 0.1;
    private static final int MIN_TOKENS = 128;
    private static final int MAX_TOKENS = 900;

    private volatile boolean enabled = true;

    private LlmTranslateProvider() {
    }

    public static LlmTranslateProvider instance() {
        return INSTANCE;
    }

    // 扩展包设置里可随时关停；主模组查询两次之间改状态立即生效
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
        // 原文长度粗略换算输出预算：中文 1 字约 1 token，英文 4 字符约 1 token，再留余量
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

    // 去掉模型偶尔加上的引号、语言前缀与多余换行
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
        // 只保留第一段：模型有时会补充说明，翻译场景只需要译文
        int nl = s.indexOf('\n');
        if (nl > 0) {
            String first = s.substring(0, nl).trim();
            if (!first.isEmpty()) {
                s = first;
            }
        }
        return s;
    }

    // 语言码 → 给模型看的语言名；未收录的两位码直接原样传，模型通常也能理解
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
