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

// 开放 API：供其它模组查询词库、注册运行时词条、监听词库重载，
// 以及接入发送前过滤、事件总线、文本清洗与聊天右键菜单。
// 注册的词条保存在内存中（不落盘），词库重载后仍然生效；同名 key 文件词条优先
public final class BcdApi {
    public record Entry(String key, String value, String type) {
    }

    // 一条已发出的消息（指令或普通聊天）
    public record SentMessage(String text, boolean command) {
    }

    // 聊天右键菜单里的一条扩展项
    public record ContextMenuEntry(String label, Runnable action) {
    }

    private static final List<BcdPreSendFilter> FILTERS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<SentMessage>> SENT = new CopyOnWriteArrayList<>();
    private static final List<Consumer<Boolean>> SEARCH_PANEL = new CopyOnWriteArrayList<>();
    private static final List<ContextMenuEntry> MENU = new CopyOnWriteArrayList<>();
    private static final List<BcdParameterProvider> PARAM_PROVIDERS = new CopyOnWriteArrayList<>();
    // 翻译提供者：聊天翻译由扩展包注册实现（本地模型/在线 API/中转代理），主模组只做调度与显示
    private static final List<BcdTranslateProvider> TRANSLATE_PROVIDERS = new CopyOnWriteArrayList<>();
    private static volatile boolean paramProvidersLoaded;
    // 拓展包被动注册：设置入口与搜索能力分开登记，一个拓展包可以只实现其中一种
    private static final List<BcdSettingsProvider> SETTINGS_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final List<BcdSearchProvider> SEARCH_PROVIDERS = new CopyOnWriteArrayList<>();
    private static volatile boolean addonProvidersLoaded;
    // 拓展包搜索限流：搜索框每次按键都会并查所有实现，必须防止第三方实现拖慢输入
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter SEARCH_PROVIDER_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(40, 80);
    private static volatile BcdSemanticProvider semantic;
    private static volatile boolean semanticLoaded;
    // 第三方模组读取限流：snapshot 全量拷贝开销大，限得更严；lookup 是 O(1) 查表，放宽一些
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter SNAPSHOT_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(20, 40);
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter LOOKUP_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(500, 1000);
    // 参数提供者限流：每次按键都会轮询所有 provider，必须严格限流防止第三方拖慢输入
    private static final com.bcd.bettercommanddisplay.client.BcdRateLimiter PARAM_LIMITER =
            new com.bcd.bettercommanddisplay.client.BcdRateLimiter(60, 120);

    private BcdApi() {
    }

    // ── 词库 ──

    // 当前词库全部词条（快照拷贝，随词库重载原子替换）。
    // 限流：第三方模组高频调用会把整张词库拷一遍，CPU/内存双杀；超限返回空列表，
    // 调用方应缓存结果或改用 lookup 单条查询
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

    // 按 key 精确反查（大小写不敏感），无命中返回 empty。
    // 限流：虽然是 O(1)，但逐帧调用仍浪费 CPU；超限返回 empty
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

    // 注册运行时词条（type 常用：command / item / entity / effect / enchantment / selector / macro）
    public static void register(String key, String value, String type) {
        LexiconManager.apiRegister(new LexiconEntry(key, value, type == null ? "" : type, List.of(), List.of(), ""));
        LexiconManager.reload();
    }

    // 注销运行时词条，返回是否确实存在
    public static boolean unregister(String key) {
        boolean removed = LexiconManager.apiUnregister(key);
        if (removed) {
            LexiconManager.reload();
        }
        return removed;
    }

    // 词库每次重载完成后回调（监听器异常只记日志，不影响其它监听器）
    public static void addReloadListener(Runnable listener) {
        LexiconManager.apiAddReloadListener(listener);
    }

    // ── 发送前过滤 ──

    // 注册发送前过滤器：在指令/聊天写入数据包前依次调用，返回 null 取消本条发送
    public static void addPreSendFilter(BcdPreSendFilter filter) {
        if (filter != null) {
            FILTERS.add(filter);
        }
    }

    public static void removePreSendFilter(BcdPreSendFilter filter) {
        FILTERS.remove(filter);
    }

    // ── 翻译服务 ──

    // 注册翻译提供者：主模组的聊天翻译模式会优先使用第一个 available() 的实现。
    // 扩展包（本地模型 / 在线 API / 代理）在客户端初始化时调用一次即可
    public static void addTranslateProvider(BcdTranslateProvider provider) {
        if (provider != null && !TRANSLATE_PROVIDERS.contains(provider)) {
            TRANSLATE_PROVIDERS.add(provider);
        }
    }

    public static void removeTranslateProvider(BcdTranslateProvider provider) {
        TRANSLATE_PROVIDERS.remove(provider);
    }

    // 拓展包总开关（主分支配置界面可随时关停）：关掉后不再调用任何拓展包实现
    private static boolean addonsEnabled() {
        try {
            return com.bcd.bettercommanddisplay.config.BcdConfig.ADDONS_ENABLED.get();
        } catch (Throwable t) {
            return true;
        }
    }

    // 当前可用的翻译提供者；没有注册或都不可用时返回 null，调用方应直接跳过翻译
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
                // 第三方实现的可用性检查异常不能影响主流程
            }
        }
        return null;
    }

    // 懒加载：Forge 的模组类加载器不保证聚合各 jar 的 META-INF/services，
    // 因此 ServiceLoader 失败不报错，已主动注册的提供者照常工作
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

    // ── 事件总线 ──

    // 指令或聊天已经发出（过滤器放行之后）
    public static void addSentListener(Consumer<SentMessage> listener) {
        if (listener != null) {
            SENT.add(listener);
        }
    }

    public static void removeSentListener(Consumer<SentMessage> listener) {
        SENT.remove(listener);
    }

    // 搜索浮动框显示/隐藏（参数为新状态）
    public static void addSearchPanelListener(Consumer<Boolean> listener) {
        if (listener != null) {
            SEARCH_PANEL.add(listener);
        }
    }

    public static void removeSearchPanelListener(Consumer<Boolean> listener) {
        SEARCH_PANEL.remove(listener);
    }

    // ── 聊天右键菜单 ──

    // 追加一条右键菜单项（并入「扩展」分组），只在聊天界面右键菜单里出现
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

    // ── 参数提供者 ──

    // 注册参数提供者：第三方模组为指令参数位推送动态候选（如在线玩家、队伍名等）
    public static void registerParameterProvider(BcdParameterProvider provider) {
        if (provider != null && !PARAM_PROVIDERS.contains(provider)) {
            PARAM_PROVIDERS.add(provider);
        }
    }

    public static void unregisterParameterProvider(BcdParameterProvider provider) {
        PARAM_PROVIDERS.remove(provider);
    }

    // 内部调用：查询所有已注册的参数提供者，合并去重后返回。
    // 限流 + 单个 provider 异常隔离，第三方崩了不影响主模组补全。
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

    // 懒加载：首次查询参数提供者时，通过 ServiceLoader 发现第三方模组注册的实现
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

    // ── 拓展包被动注册（设置入口 / 搜索能力） ──

    // 注册拓展包设置入口：同 id 时后注册的覆盖先注册的，避免热重载后出现重复按钮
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

    // 当前全部设置入口（只读副本）。遍历时即使某个实现崩了也只影响它自己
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

    // 并查所有拓展包搜索实现并合并排序。限流 + 单个实现异常隔离 + 单次结果条数上限，
    // 防止第三方实现返回天量结果把主分支搜索面板拖死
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
                    // 按 value 去重：不同实现可能给出同一指令但 score/描述不同，
                    // 用 record 整体比较会把它们当成两条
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

    // 取实现方 id，异常时返回类名，保证日志与去重永远拿得到字符串
    private static String safeId(Object provider) {
        try {
            if (provider instanceof BcdSettingsProvider s) {
                return s.id();
            }
            if (provider instanceof BcdSearchProvider s) {
                return s.id();
            }
        } catch (Throwable ignored) {
            // id() 自己抛异常时退回类名
        }
        return provider.getClass().getName();
    }

    // 懒加载：首次访问时通过 ServiceLoader 发现第三方模组注册的拓展包实现。
    // Forge 的模组类加载器不一定聚合各 jar 里的 META-INF/services，
    // 因此 ServiceLoader 失败不视为错误，直接用空列表继续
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
            // 与 semanticProvider 同样的兜底：Forge 的模组类加载器不一定会聚合各模块的
            // META-INF/services，ServiceLoader 找不到时按约定类名直连一次
            if (SETTINGS_PROVIDERS.isEmpty()) {
                try {
                    Class<?> c = Class.forName("com.bcd.llmaddon.LlmSettingsProvider");
                    registerSettingsProvider((BcdSettingsProvider) c.getDeclaredConstructor().newInstance());
                    BetterCommandDisplay.LOGGER.info("[BCD] 已加载拓展包设置入口（直接查找）：{}", c.getName());
                } catch (Throwable ignored) {
                    // 没装拓展包时的正常路径
                }
            }
            addonProvidersLoaded = true;
        }
    }

    // ── 向量化扩展（可选，用于语料检索重排） ──

    private static volatile BcdEmbeddingProvider embeddingProvider;
    private static volatile boolean embeddingLooked;

    public static void registerEmbeddingProvider(BcdEmbeddingProvider provider) {
        if (provider != null) {
            embeddingProvider = provider;
        }
    }

    // 首次访问时发现实现：先 ServiceLoader，再按约定类名直连。
    // 都没找到时返回 null，调用方退回纯关键词检索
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
                        // 没有 services 声明是正常情况
                    }
                    if (embeddingProvider == null) {
                        try {
                            Class<?> c = Class.forName("com.bcd.llmaddon.BgeEmbeddingProvider");
                            embeddingProvider = (BcdEmbeddingProvider) c.getDeclaredConstructor().newInstance();
                        } catch (Throwable ignored) {
                            // 没装扩展包时的正常路径
                        }
                    }
                    embeddingLooked = true;
                }
            }
        }
        return embeddingProvider;
    }

    // 语料检索（v7.0 §3.1）：返回命中的原文分块，供扩展包拼进 LLM 上下文或自行展示。
    // 索引未就绪时返回空列表，调用方无需判断状态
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

    // ── 文本清洗与安全复制 ──

    // 去掉 § 颜色/样式码与控制字符，保留换行；复制、上报、日志都应先过这一层
    public static String sanitizeText(String text) {
        // 内部与外部共用同一套字符清洗（剔除零宽字符/控制符、全角斜杠转半角），
        // 避免对外 API 与聊天复制两处规则不一致；对外承诺纯文本，再剥掉 § 样式码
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

    // 清洗后写入系统剪贴板（不含任何样式/点击事件），返回是否写入成功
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

    // ── 可选语义扩展（LLM / 向量模型） ──

    // 扩展包通过 META-INF/services/com.bcd.bettercommanddisplay.api.BcdSemanticProvider 注册；
    // 主分支不带模型，没有扩展时这里永远返回 null，不产生任何额外开销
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
                    // Forge 的模组类加载器不一定会聚合各模组 jar 里的 META-INF/services，
                    // ServiceLoader 找不到时按约定类名直连一次，避免扩展包装了却不生效
                    if (semantic == null) {
                        try {
                            Class<?> c = Class.forName("com.bcd.llmaddon.BgeSemanticProvider");
                            semantic = (BcdSemanticProvider) c.getDeclaredConstructor().newInstance();
                            BetterCommandDisplay.LOGGER.info("[BCD] 已加载语义检索扩展（直接查找）：{}", c.getName());
                        } catch (Throwable ignored) {
                            // 没装扩展包时的正常路径
                        }
                    }
                    semanticLoaded = true;
                }
            }
        }
        return semantic;
    }

    // ── 内部调用（Mixin / 界面用，非稳定接口） ──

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
