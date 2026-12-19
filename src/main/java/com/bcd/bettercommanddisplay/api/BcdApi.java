package com.bcd.bettercommanddisplay.api;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public final class BcdApi {
    public record Entry(String key, String value, String type) {
    }

    public record SentMessage(String text, boolean command) {
    }

    public record ContextMenuEntry(String label, Runnable action) {
    }

    private static final List<BcdPreSendFilter> FILTERS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<SentMessage>> SENT = new CopyOnWriteArrayList<>();
    private static final List<Consumer<Boolean>> SEARCH_PANEL = new CopyOnWriteArrayList<>();
    private static final List<ContextMenuEntry> MENU = new CopyOnWriteArrayList<>();
    private static final List<BcdParameterProvider> PARAM_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final List<BcdTranslateProvider> TRANSLATE_PROVIDERS = new CopyOnWriteArrayList<>();
    private static volatile boolean paramProvidersLoaded;
    private static final List<BcdSettingsProvider> SETTINGS_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final List<BcdSearchProvider> SEARCH_PROVIDERS = new CopyOnWriteArrayList<>();
    private static volatile boolean addonProvidersLoaded;
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter SEARCH_PROVIDER_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(40, 80);
    private static volatile BcdSemanticProvider semantic;
    private static volatile boolean semanticLoaded;
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter SNAPSHOT_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(20, 40);
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter LOOKUP_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(500, 1000);
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter PARAM_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(60, 120);

    private BcdApi() {
    }

    public static List<Entry> snapshot() {
        if (!SNAPSHOT_LIMITER.tryAcquire()) {
            return List.of();
        }
        List<Entry> out = new ArrayList<>();
        for (LexiconEntry e : LexiconManager.snapshot()) {
            out.add(new Entry(e.key(), e.value(), e.type()));
        }
        return out;
    }

    public static Optional<Entry> lookup(String key) {
        if (key == null) {
            return Optional.empty();
        }
        if (!LOOKUP_LIMITER.tryAcquire()) {
            return Optional.empty();
        }
        LexiconEntry e = LexiconManager.lookup(key.toLowerCase(Locale.ROOT));
        return e == null ? Optional.empty() : Optional.of(new Entry(e.key(), e.value(), e.type()));
    }

    public static void register(String key, String value, String type) {
        LexiconManager.apiRegister(new LexiconEntry(key, value, type == null ? "" : type, List.of(), List.of(), ""));
        LexiconManager.reload();
    }

    public static boolean unregister(String key) {
        boolean removed = LexiconManager.apiUnregister(key);
        if (removed) {
            LexiconManager.reload();
        }
        return removed;
    }

    public static void addReloadListener(Runnable listener) {
        LexiconManager.apiAddReloadListener(listener);
    }

    public static void addPreSendFilter(BcdPreSendFilter filter) {
        if (filter != null) {
            FILTERS.add(filter);
        }
    }

    public static void removePreSendFilter(BcdPreSendFilter filter) {
        FILTERS.remove(filter);
    }

    public static void addTranslateProvider(BcdTranslateProvider provider) {
        if (provider != null && !TRANSLATE_PROVIDERS.contains(provider)) {
            TRANSLATE_PROVIDERS.add(provider);
        }
    }

    public static void removeTranslateProvider(BcdTranslateProvider provider) {
        TRANSLATE_PROVIDERS.remove(provider);
    }

    private static boolean addonsEnabled() {
        try {
            return com.bcd.bettercommanddisplay.config.BcdConfig.ADDONS_ENABLED.get();
        } catch (Throwable t) {
            return true;
        }
    }

    public static BcdTranslateProvider translateProvider() {
        if (!addonsEnabled()) {
            return null;
        }
        loadTranslateProviders();
        for (BcdTranslateProvider p : TRANSLATE_PROVIDERS) {
            try {
                if (p.available()) {
                    return p;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static volatile boolean translateProvidersLoaded;

    private static void loadTranslateProviders() {
        if (translateProvidersLoaded) {
            return;
        }
        synchronized (BcdApi.class) {
            if (translateProvidersLoaded) {
                return;
            }
            try {
                for (BcdTranslateProvider p : ServiceLoader.load(BcdTranslateProvider.class)) {
                    if (!TRANSLATE_PROVIDERS.contains(p)) {
                        TRANSLATE_PROVIDERS.add(p);
                    }
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 翻译提供者 ServiceLoader 加载失败：{}", t.toString());
            }
            translateProvidersLoaded = true;
        }
    }

    public static boolean hasTranslateProvider() {
        return translateProvider() != null;
    }

    public static void addSentListener(Consumer<SentMessage> listener) {
        if (listener != null) {
            SENT.add(listener);
        }
    }

    public static void removeSentListener(Consumer<SentMessage> listener) {
        SENT.remove(listener);
    }

    public static void addSearchPanelListener(Consumer<Boolean> listener) {
        if (listener != null) {
            SEARCH_PANEL.add(listener);
        }
    }

    public static void removeSearchPanelListener(Consumer<Boolean> listener) {
        SEARCH_PANEL.remove(listener);
    }

    public static void addContextMenuEntry(ContextMenuEntry entry) {
        if (entry != null) {
            MENU.add(entry);
        }
    }

    public static void removeContextMenuEntry(ContextMenuEntry entry) {
        MENU.remove(entry);
    }

    public static List<ContextMenuEntry> contextMenuEntries() {
        return List.copyOf(MENU);
    }

    public static void registerParameterProvider(BcdParameterProvider provider) {
        if (provider != null && !PARAM_PROVIDERS.contains(provider)) {
            PARAM_PROVIDERS.add(provider);
        }
    }

    public static void unregisterParameterProvider(BcdParameterProvider provider) {
        PARAM_PROVIDERS.remove(provider);
    }

    public static java.util.List<String> queryParameterProviders(String commandPath, String currentArg) {
        if (!addonsEnabled()) {
            return List.of();
        }
        loadParamProviders();
        if (PARAM_PROVIDERS.isEmpty() || !PARAM_LIMITER.tryAcquire()) {
            return List.of();
        }
        java.util.List<String> out = new ArrayList<>();
        for (BcdParameterProvider p : PARAM_PROVIDERS) {
            try {
                java.util.List<String> r = p.provideParameters(commandPath, currentArg);
                if (r != null) {
                    for (String v : r) {
                        if (v != null && !out.contains(v)) {
                            out.add(v);
                        }
                    }
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 参数提供者异常（已跳过）：{}", t.toString());
            }
        }
        return out;
    }

    private static void loadParamProviders() {
        if (paramProvidersLoaded) {
            return;
        }
        synchronized (BcdApi.class) {
            if (paramProvidersLoaded) {
                return;
            }
            try {
                for (BcdParameterProvider p : ServiceLoader.load(BcdParameterProvider.class)) {
                    if (!PARAM_PROVIDERS.contains(p)) {
                        PARAM_PROVIDERS.add(p);
                    }
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 参数提供者 ServiceLoader 加载失败：{}", t.toString());
            }
            paramProvidersLoaded = true;
        }
    }

    public static void registerSettingsProvider(BcdSettingsProvider provider) {
        if (provider == null) {
            return;
        }
        try {
            String id = provider.id();
            if (id == null || id.isBlank()) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 忽略 id 为空的设置入口：{}", provider.getClass().getName());
                return;
            }
            SETTINGS_PROVIDERS.removeIf(p -> id.equals(safeId(p)));
            SETTINGS_PROVIDERS.add(provider);
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 注册设置入口失败（已跳过）：{}", t.toString());
        }
    }

    public static void unregisterSettingsProvider(BcdSettingsProvider provider) {
        SETTINGS_PROVIDERS.remove(provider);
    }

    public static List<BcdSettingsProvider> settingsProviders() {
        loadAddonProviders();
        return List.copyOf(SETTINGS_PROVIDERS);
    }

    public static void registerSearchProvider(BcdSearchProvider provider) {
        if (provider == null) {
            return;
        }
        try {
            String id = provider.id();
            if (id == null || id.isBlank()) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 忽略 id 为空的搜索扩展：{}", provider.getClass().getName());
                return;
            }
            SEARCH_PROVIDERS.removeIf(p -> id.equals(safeId(p)));
            SEARCH_PROVIDERS.add(provider);
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 注册搜索扩展失败（已跳过）：{}", t.toString());
        }
    }

    public static void unregisterSearchProvider(BcdSearchProvider provider) {
        SEARCH_PROVIDERS.remove(provider);
    }

    public static List<BcdSearchProvider> searchProviders() {
        loadAddonProviders();
        return List.copyOf(SEARCH_PROVIDERS);
    }

    public static List<BcdSearchProvider.Result> searchAll(String query, int limit) {
        if (!addonsEnabled()) {
            return List.of();
        }
        List<BcdSearchProvider> providers = searchProviders();
        if (providers.isEmpty() || limit <= 0 || !SEARCH_PROVIDER_LIMITER.tryAcquire()) {
            return List.of();
        }
        String q = query == null ? "" : query;
        List<BcdSearchProvider.Result> out = new ArrayList<>();
        for (BcdSearchProvider p : providers) {
            try {
                List<BcdSearchProvider.Result> r = p.search(q, limit);
                if (r == null) {
                    continue;
                }
                for (BcdSearchProvider.Result item : r) {
                    if (item != null && out.stream().noneMatch(o -> o.value().equals(item.value()))) {
                        out.add(item);
                        if (out.size() >= limit * 2) {
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 搜索扩展 {} 异常（已跳过）：{}", safeId(p), t.toString());
            }
            if (out.size() >= limit * 2) {
                break;
            }
        }
        out.sort((a, b) -> Integer.compare(b.score(), a.score()));
        return out.size() > limit ? List.copyOf(out.subList(0, limit)) : List.copyOf(out);
    }

    private static String safeId(Object provider) {
        try {
            if (provider instanceof BcdSettingsProvider s) {
                return s.id();
            }
            if (provider instanceof BcdSearchProvider s) {
                return s.id();
            }
        } catch (Throwable ignored) {
        }
        return provider.getClass().getName();
    }

    private static void loadAddonProviders() {
        if (addonProvidersLoaded) {
            return;
        }
        synchronized (BcdApi.class) {
            if (addonProvidersLoaded) {
                return;
            }
            try {
                for (BcdSettingsProvider p : ServiceLoader.load(BcdSettingsProvider.class)) {
                    registerSettingsProvider(p);
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 设置入口 ServiceLoader 加载失败：{}", t.toString());
            }
            try {
                for (BcdSearchProvider p : ServiceLoader.load(BcdSearchProvider.class)) {
                    registerSearchProvider(p);
                }
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 搜索扩展 ServiceLoader 加载失败：{}", t.toString());
            }
            if (SETTINGS_PROVIDERS.isEmpty()) {
                try {
                    Class<?> c = Class.forName("com.bcd.llmaddon.LlmSettingsProvider");
                    registerSettingsProvider((BcdSettingsProvider) c.getDeclaredConstructor().newInstance());
                    BetterCommandDisplay.LOGGER.info("[BCD] 已加载拓展包设置入口（直接查找）：{}", c.getName());
                } catch (Throwable ignored) {
                }
            }
            addonProvidersLoaded = true;
        }
    }

    private static volatile BcdEmbeddingProvider embeddingProvider;
    private static volatile boolean embeddingLooked;

    public static void registerEmbeddingProvider(BcdEmbeddingProvider provider) {
        if (provider != null) {
            embeddingProvider = provider;
        }
    }

    public static BcdEmbeddingProvider embeddingProvider() {
        if (!addonsEnabled()) {
            return null;
        }
        if (!embeddingLooked) {
            synchronized (BcdApi.class) {
                if (!embeddingLooked) {
                    try {
                        for (BcdEmbeddingProvider p : ServiceLoader.load(BcdEmbeddingProvider.class)) {
                            embeddingProvider = p;
                        }
                    } catch (Throwable ignored) {
                    }
                    if (embeddingProvider == null) {
                        try {
                            Class<?> c = Class.forName("com.bcd.llmaddon.BgeEmbeddingProvider");
                            embeddingProvider = (BcdEmbeddingProvider) c.getDeclaredConstructor().newInstance();
                        } catch (Throwable ignored) {
                        }
                    }
                    embeddingLooked = true;
                }
            }
        }
        return embeddingProvider;
    }

    public static List<com.bcd.bettercommanddisplay.corpus.BcdCorpusChunk> searchCorpus(String query, int limit) {        try {
            List<com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.Hit> hits =
                    com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.search(query, Math.max(1, limit));
            List<com.bcd.bettercommanddisplay.corpus.BcdCorpusChunk> out = new ArrayList<>(hits.size());
            for (com.bcd.bettercommanddisplay.corpus.BcdCorpusIndex.Hit h : hits) {
                out.add(h.chunk());
            }
            return out;
        } catch (Throwable t) {
            return List.of();
        }
    }

    public static String sanitizeText(String text) {
        String cleaned = com.bcd.bettercommanddisplay.client.BcdInputSanitizer.cleanMultiline(text);
        if (cleaned.indexOf('§') < 0) {
            return cleaned;
        }
        StringBuilder sb = new StringBuilder(cleaned.length());
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c == '§' && i + 1 < cleaned.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    public static boolean safeCopyToClipboard(String text) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.keyboardHandler == null) {
                return false;
            }
            mc.keyboardHandler.setClipboard(sanitizeText(text));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static BcdSemanticProvider semanticProvider() {
        if (!addonsEnabled()) {
            return null;
        }
        if (!semanticLoaded) {
            synchronized (BcdApi.class) {
                if (!semanticLoaded) {
                    try {
                        for (BcdSemanticProvider p : ServiceLoader.load(BcdSemanticProvider.class)) {
                            semantic = p;
                            BetterCommandDisplay.LOGGER.info("[BCD] 已加载语义检索扩展：{}", p.getClass().getName());
                            break;
                        }
                    } catch (Throwable t) {
                        BetterCommandDisplay.LOGGER.warn("[BCD] 语义检索扩展加载失败：{}", t.toString());
                    }
                    if (semantic == null) {
                        try {
                            Class<?> c = Class.forName("com.bcd.llmaddon.BgeSemanticProvider");
                            semantic = (BcdSemanticProvider) c.getDeclaredConstructor().newInstance();
                            BetterCommandDisplay.LOGGER.info("[BCD] 已加载语义检索扩展（直接查找）：{}", c.getName());
                        } catch (Throwable ignored) {
                        }
                    }
                    semanticLoaded = true;
                }
            }
        }
        return semantic;
    }

    public static boolean hasPreSendFilters() {
        return !FILTERS.isEmpty();
    }

    public static String runPreSendFilters(String text, boolean command) {
        if (text == null) {
            return null;
        }
        String cur = text;
        for (BcdPreSendFilter f : FILTERS) {
            try {
                String out = f.filter(cur, command);
                if (out == null) {
                    return null;
                }
                cur = out;
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 发送前过滤器异常（已跳过）：{}", t.toString());
            }
        }
        return cur;
    }

    public static void fireSent(String text, boolean command) {
        if (SENT.isEmpty()) {
            return;
        }
        SentMessage msg = new SentMessage(text, command);
        for (Consumer<SentMessage> l : SENT) {
            try {
                l.accept(msg);
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 发送监听器异常：{}", t.toString());
            }
        }
    }

    public static void fireSearchPanel(boolean open) {
        for (Consumer<Boolean> l : SEARCH_PANEL) {
            try {
                l.accept(open);
            } catch (Throwable t) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 搜索面板监听器异常：{}", t.toString());
            }
        }
    }
}
