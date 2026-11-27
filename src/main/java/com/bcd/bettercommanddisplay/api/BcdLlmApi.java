package com.bcd.bettercommanddisplay.api;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.client.BcdExecutors;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

// LLM / 语义检索对外 API（架构设计 v4.0 第六部分）。
// 主分支只提供接口契约与异步调度，真正的模型推理由实现了 BcdSemanticProvider 的扩展包完成。
// 没装扩展时：searchSemanticAsync 直接回调空列表，repairNbtSyntax 走启发式修复，零模型开销。
public final class BcdLlmApi {
    private BcdLlmApi() {
    }

    // 语义检索超时（ms）：推理超过这个时长直接回调空结果
    private static final long TIMEOUT_MS = 500;

    /**
     * 异步语义检索：把自然语言查询（如"给我钻石剑"）转成候选词条 key 列表。
     * 结果通过 callback 回调，callback 在主线程执行（可直接更新 UI）。
     * 没装语义扩展时回调空列表，调用方无需判空。
     *
     * @param query    自然语言查询
     * @param limit    最多返回多少条
     * @param callback 结果回调（主线程执行）
     */
    public static void searchSemanticAsync(String query, int limit, Consumer<List<LexiconEntry>> callback) {
        if (query == null || query.isBlank() || callback == null) {
            if (callback != null) {
                callback.accept(List.of());
            }
            return;
        }
        BcdSemanticProvider provider;
        try {
            provider = BcdApi.semanticProvider();
        } catch (Throwable ignored) {
            callback.accept(List.of());
            return;
        }
        if (provider == null || !provider.available()) {
            callback.accept(List.of());
            return;
        }
        // 在计算线程池推理，带超时；callback 切回主线程
        BcdExecutors.runCompute(() -> {
            List<String> keys = null;
            try {
                var future = BcdExecutors.compute().submit(() -> provider.suggest(query, limit));
                keys = future.get(TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
                // 超时或异常：回调空
            }
            List<LexiconEntry> out = resolveKeys(keys, limit);
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> callback.accept(out));
            } else {
                callback.accept(out);
            }
        });
    }

    // 把 provider 返回的 key 反查成词库条目
    private static List<LexiconEntry> resolveKeys(List<String> keys, int limit) {
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<LexiconEntry> out = new ArrayList<>();
        for (String key : keys) {
            if (out.size() >= limit || key == null) {
                continue;
            }
            LexiconEntry e = LexiconManager.lookup(key.toLowerCase(Locale.ROOT));
            if (e != null) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * NBT 语法修复：对常见 SNBT 错误做启发式修复，返回修复后的字符串。
     * 主分支无生成式模型，走规则修复；扩展包可通过语义 Provider 提供更智能的纠错。
     * 修复内容：
     *   - 补齐缺失的大括号/中括号
     *   - 去除末尾多余逗号
     *   - 给裸 ID 补 minecraft: 前缀
     *   - 单引号/双引号配对
     *
     * @param brokenNbt 有语法错误的 NBT 字符串
     * @return 修复后的 NBT 字符串（无法修复时返回原文）
     */
    public static String repairNbtSyntax(String brokenNbt) {
        if (brokenNbt == null || brokenNbt.isBlank()) {
            return brokenNbt;
        }
        String s = brokenNbt.trim();
        try {
            s = stripEnclosingBrackets(s);
            s = fixTrailingCommas(s);
            s = balanceBrackets(s);
            s = fixQuotes(s);
            s = fixNamespacedIds(s);
            return s;
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.debug("[BCD] NBT 语法修复失败，返回原文：{}", t.toString());
            return brokenNbt;
        }
    }

    // 去掉首尾外层 {} 或 []，修复完再补回
    private static String stripEnclosingBrackets(String s) {
        if (s.startsWith("{") && s.endsWith("}")) {
            return s.substring(1, s.length() - 1).trim();
        }
        if (s.startsWith("[") && s.endsWith("]")) {
            return s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    // 去掉末尾多余逗号：{a:1,b:2,} → {a:1,b:2}
    private static String fixTrailingCommas(String s) {
        StringBuilder sb = new StringBuilder(s);
        // 反复去除：逗号 + 空白 + 闭括号 中"逗号"
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = sb.length() - 1; i >= 0; i--) {
                char c = sb.charAt(i);
                if (c == ',' ) {
                    // 往后找非空白字符
                    int j = i + 1;
                    while (j < sb.length() && Character.isWhitespace(sb.charAt(j))) {
                        j++;
                    }
                    if (j >= sb.length() || sb.charAt(j) == '}' || sb.charAt(j) == ']') {
                        sb.deleteCharAt(i);
                        changed = true;
                        break;
                    }
                }
            }
        }
        return sb.toString();
    }

    // 补齐括号：统计 { } [ ] ( ) 的平衡，缺失的在末尾补
    private static String balanceBrackets(String s) {
        int curly = 0, square = 0, paren = 0;
        boolean inStr = false;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (c == quote && (i == 0 || s.charAt(i - 1) != '\\')) {
                    inStr = false;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                inStr = true;
                quote = c;
                continue;
            }
            switch (c) {
                case '{' -> curly++;
                case '}' -> curly--;
                case '[' -> square++;
                case ']' -> square--;
                case '(' -> paren++;
                case ')' -> paren--;
                default -> {
                }
            }
        }
        StringBuilder sb = new StringBuilder(s);
        while (paren-- > 0) sb.append(')');
        while (square-- > 0) sb.append(']');
        while (curly-- > 0) sb.append('}');
        return sb.toString();
    }

    // 引号配对：单引号/双引号数量为奇数时补一个
    private static String fixQuotes(String s) {
        long single = s.chars().filter(c -> c == '\'').count();
        long dbl = s.chars().filter(c -> c == '"').count();
        StringBuilder sb = new StringBuilder(s);
        if (single % 2 != 0) {
            sb.append('\'');
        }
        if (dbl % 2 != 0) {
            sb.append('"');
        }
        return sb.toString();
    }

    // 给裸 ID（id:xxx 且不含冒号）补 minecraft: 前缀
    private static String fixNamespacedIds(String s) {
        // 简单匹配 id:"xxx" 或 id:xxx 的形式
        return s.replaceAll("(id:\")([a-z][a-z0-9_./-]*)\"", "$1minecraft:$2\"")
                .replaceAll("(id:)([a-z][a-z0-9_./-]*)([,}\\]])", "$1\"minecraft:$2\"$3");
    }
}
