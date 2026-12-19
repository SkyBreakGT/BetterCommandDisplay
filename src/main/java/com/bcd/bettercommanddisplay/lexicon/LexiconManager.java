package com.bcd.bettercommanddisplay.lexicon;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

public final class LexiconManager {
    // 数据目录：背景图、点击权重、版本标记等非词库文件放在 config/bettercommanddisplay/
    private static final Path DIR = FMLPaths.CONFIGDIR.get().resolve("bettercommanddisplay");
    // 词库目录：与 config 同级（游戏根目录下 bcd-lexicons-<主.次版本>），
    // 这样整合包直接打包整个实例目录时词库会一起带走，玩家解压即用
    private static final String LEXICON_VERSION = majorMinor(BetterCommandDisplay.VERSION);
    private static final Path LEXICON_DIR = FMLPaths.GAMEDIR.get().resolve("bcd-lexicons-" + LEXICON_VERSION);
    // 旧结构的子目录：启动时自动把内容并入统一目录
    private static final Path LEGACY_DIR = DIR.resolve("lexicons");
    private static final Path LEGACY_EXPORTS = DIR.resolve("exports");
    // 更早的版本目录曾放在 config 下，同样要在启动时搬出来
    private static final Path LEGACY_CONFIG_VERSIONED =
            FMLPaths.CONFIGDIR.get().resolve("bcd-lexicons-" + LEXICON_VERSION);
    private static final AtomicRef SNAPSHOT = new AtomicRef();
    // 词库版本号：每次重建快照自增，搜索缓存据此判断是否需要重算
    private static volatile int REVISION = 0;
    // 整体替换而非原地清理：后台重载时读线程不会看到空表
    private static volatile Map<String, LexiconLoader.LexiconFile> FILES = Map.of();
    // 全部候选词库（同一 mod_id 的不同风格版本都在里面），供风格/覆盖选择界面展示
    private static volatile List<LexiconLoader.LexiconFile> CANDIDATES = List.of();
    // key（小写）→ 词条 反查索引，reload 时随快照一起原子替换
    private static volatile Map<String, LexiconEntry> BY_KEY = Map.of();
    // key（小写）→ 所属词库 mod_id：可用性标记要显示"可用[原版]""可用[某模组]"
    private static volatile Map<String, String> BY_KEY_MOD = Map.of();
    // 开放 API 注册的内存词条（key 小写）：reload 时合并进快照，同名 key 文件词条优先
    private static final Map<String, LexiconEntry> API_ENTRIES = new ConcurrentHashMap<>();
    private static final List<Runnable> RELOAD_LISTENERS = new java.util.concurrent.CopyOnWriteArrayList<>();
    // 后台预加载状态：启动时异步解析，首次访问前若未完成则短暂等待
    private static volatile boolean loadStarted = false;
    private static volatile boolean loadScheduled = false;
    private static volatile boolean loaded = false;
    private static final Object LOAD_LOCK = new Object();

    private static final class AtomicRef {
        private volatile List<LexiconEntry> value = List.of();
    }

    private LexiconManager() {
    }

    public static List<LexiconEntry> snapshot() {
        awaitLoaded();
        return SNAPSHOT.value;
    }

    public static int version() {
        return REVISION;
    }

    // 小写 key 精确反查；无命中返回 null。供翻译条 / 原版建议释义 / 搜索栏共用
    public static LexiconEntry lookup(String lowerKey) {
        awaitLoaded();
        return BY_KEY.get(lowerKey);
    }

    // key/value 小写形式缓存：suggest/search 每帧都要对整个词库做小写化，
    // 同一个 key/value 只算一次，消除数千次 toLowerCase 分配与计算
    private static final java.util.Map<String, String> KEY_LOWER_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, String> VALUE_LOWER_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static String keyLower(LexiconEntry e) {
        String k = e.key();
        if (k == null) {
            return "";
        }
        return KEY_LOWER_CACHE.computeIfAbsent(k, key -> key.toLowerCase(java.util.Locale.ROOT));
    }

    public static String valueLower(LexiconEntry e) {
        String v = e.value();
        if (v == null) {
            return "";
        }
        return VALUE_LOWER_CACHE.computeIfAbsent(v, val -> val.toLowerCase(java.util.Locale.ROOT));
    }

    // key 小写并去掉前导 /：用于前缀匹配（/give → give）
    public static String bareKey(LexiconEntry e) {
        String k = keyLower(e);
        return k.startsWith("/") ? k.substring(1) : k;
    }

    public static Map<String, LexiconLoader.LexiconFile> files() {
        return FILES;
    }

    // 全部已解析候选（含同 mod_id 的不同风格版本）
    public static List<LexiconLoader.LexiconFile> candidates() {
        awaitLoaded();
        return CANDIDATES;
    }

    // 单指令跨词库映射：把某个指令的释义换成另一个词库里的对应条目
    // 只在内存快照里替换，不改动磁盘文件，改配置后重载即可还原
    private static void applyOverrides(List<LexiconEntry> all,
                                       Map<String, LexiconLoader.LexiconFile> files) {
        List<String> pairs;
        try {
            pairs = new java.util.ArrayList<>(com.bcd.bettercommanddisplay.config.BcdConfig.COMMAND_OVERRIDE.get());
        } catch (Exception e) {
            return;
        }
        for (String raw : pairs) {
            int eq = raw.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = raw.substring(0, eq).trim();
            String mod = raw.substring(eq + 1).trim();
            if (key.isEmpty() || mod.isEmpty()) {
                continue;
            }
            LexiconLoader.LexiconFile target = null;
            for (Map.Entry<String, LexiconLoader.LexiconFile> kv : files.entrySet()) {
                if (kv.getKey().equalsIgnoreCase(mod)) {
                    target = kv.getValue();
                    break;
                }
            }
            if (target == null) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 指令映射失败：词库 {} 未加载", mod);
                continue;
            }
            String lower = key.toLowerCase(java.util.Locale.ROOT);
            LexiconEntry found = null;
            for (LexiconEntry e : target.entries()) {
                if (e.key().toLowerCase(java.util.Locale.ROOT).equals(lower)) {
                    found = e;
                    break;
                }
            }
            if (found == null) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 指令映射失败：词库 {} 里没有 {}", mod, key);
                continue;
            }
            final String lk = lower;
            all.removeIf(e -> e.key().toLowerCase(java.util.Locale.ROOT).equals(lk));
            all.add(found);
            BetterCommandDisplay.LOGGER.info("[BCD] 指令 {} 已映射到词库 {}", key, mod);
        }
    }

    // 词条所属词库 mod_id；API 注册的内存词条返回 "api"，查不到返回 null
    public static String modIdOf(String lowerKey) {
        awaitLoaded();
        return BY_KEY_MOD.get(lowerKey);
    }

    // mod_id 的展示名：优先用词库声明的中文名，未声明回退 mod_id 本身
    public static String modDisplayName(String modId) {
        if (modId == null) {
            return "";
        }
        LexiconLoader.LexiconFile f = FILES.get(modId);
        if (f == null) {
            return modId;
        }
        String cn = f.cname();
        return cn == null || cn.isBlank() ? modId : cn;
    }

    public static Path dir() {
        return DIR;
    }

    // 词库存放目录：与配置文件同级的版本化文件夹
    public static Path lexiconDir() {
        return LEXICON_DIR;
    }

    // 词库源文件路径：mod_id 只能落在词库目录内部，越界（"../x" 之类）返回 null
    // 写回/导出都要经过这里，防止恶意词库包借 mod_id 覆盖目录外的任意文件
    public static Path sourceFileOf(String modId) {
        return sourceFileOf(modId, "");
    }

    // 带风格的词库文件名：modId@style.json。safeId 不会产出 @，因此与单风格文件不会重名
    public static Path sourceFileOf(String modId, String style) {
        String safe = LexiconLoader.safeId(modId, "");
        if (safe.isEmpty()) {
            return null;
        }
        String st = LexiconLoader.safeId(style, "");
        String name = st.isEmpty() ? safe + ".json" : safe + "@" + st + ".json";
        Path p = LEXICON_DIR.resolve(name).normalize();
        Path parent = p.getParent();
        return parent != null && parent.equals(LEXICON_DIR.normalize()) ? p : null;
    }

    // 取版本号的 主.次 段：0.4.0-beta18 → 0.4；异常时退回 "0.0"
    private static String majorMinor(String v) {
        try {
            String[] parts = v.split("[.\\-]");
            if (parts.length >= 2) {
                return parts[0] + "." + parts[1];
            }
        } catch (Exception ignored) {
        }
        return "0.0";
    }

    // 启动时后台预加载：不阻塞主加载界面；首次取词条时若未就绪则等待完成
    public static void preloadAsync() {
        preloadAsync(0);
    }

    // 安卓 / FCL 用延迟加载：先让游戏本体把加载界面跑完，过几秒再读词库，
    // 期间玩家要是自己打开聊天，会由 ensureLoadStarted 立刻提前启动
    public static void preloadAsync(long delayMs) {
        if (loadStarted || loadScheduled) {
            return;
        }
        if (delayMs <= 0) {
            startLoader();
            return;
        }
        synchronized (LOAD_LOCK) {
            if (loadStarted || loadScheduled) {
                return;
            }
            loadScheduled = true;
        }
        com.bcd.bettercommanddisplay.client.BcdExecutors.scheduled().schedule(() -> {
            synchronized (LOAD_LOCK) {
                if (loadStarted) {
                    return;
                }
                loadScheduled = false;
            }
            startLoader();
        }, delayMs, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    // 首次真正用到词条时保证加载已开始（延迟计划尚未到点就直接提前启动）
    public static void ensureLoadStarted() {
        if (loadStarted) {
            return;
        }
        synchronized (LOAD_LOCK) {
            if (loadStarted) {
                return;
            }
            loadScheduled = false;
        }
        startLoader();
    }

    private static void startLoader() {
        synchronized (LOAD_LOCK) {
            if (loadStarted) {
                return;
            }
            loadStarted = true;
        }
        // 走统一线程池，不再自己 new Thread；低优先级由线程池工厂统一设置
        com.bcd.bettercommanddisplay.client.BcdExecutors.runLexicon(() -> {
            try {
                reload();
            } catch (Throwable e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 词库后台预加载失败：{}", e.toString());
            } finally {
                loaded = true;
                synchronized (LOAD_LOCK) {
                    LOAD_LOCK.notifyAll();
                }
            }
        });
    }

    // 上次等待结束的时刻：渲染线程每帧、每行词条都会查词库，重复等待会叠加成秒级卡顿
    private static volatile long lastAwaitMs = 0L;
    private static final long AWAIT_REPEAT_MS = 200;

    private static void awaitLoaded() {
        if (loaded) {
            return;
        }
        if (!loadStarted) {
            ensureLoadStarted();
        }
        // 首次进世界时词库可能还在后台解析。等太久会把渲染线程卡死（原来是 15 秒），
        // 现在最多等 250ms 先画空列表，且 200ms 内不再重复等待，下一帧自动补上
        long cap = com.bcd.bettercommanddisplay.client.BcdPerf.lowEnd() ? 60 : 250;
        long now = System.currentTimeMillis();
        synchronized (LOAD_LOCK) {
            if (loaded || now - lastAwaitMs < AWAIT_REPEAT_MS) {
                return;
            }
            long deadline = now + cap;
            while (!loaded && System.currentTimeMillis() < deadline) {
                try {
                    LOAD_LOCK.wait(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            lastAwaitMs = System.currentTimeMillis();
        }
    }

    // 词库目录下的有效词库文件（排除点击权重与导出包，避免被当成词库解析）
    public static boolean isLexiconFile(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (!(n.endsWith(".json") || n.endsWith(".zip"))) {
            return false;
        }
        return !n.equals("search_weights.json") && !n.startsWith("bcd-lexicons-");
    }

    // 拖拽导入结果：导入的文件数、词条总数、目标文件是否覆盖了同名旧文件
    public record ImportResult(Path target, int files, int entries, boolean replaced) {
    }

    // 拖拽导入词库：先完整解析校验，确认含有效条目后才落盘，避免把坏文件塞进词库目录
    // 同名文件直接覆盖（拖进来的通常是更新版），.txt 统一存成 .json（词库目录只认 json/zip）
    public static synchronized ImportResult importFile(Path src) throws IOException {
        if (src == null || !Files.isRegularFile(src)) {
            throw new IOException("文件不存在");
        }
        String name = src.getFileName().toString();
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (!lower.endsWith(".json") && !lower.endsWith(".txt") && !lower.endsWith(".zip")) {
            throw new IOException("只支持 .json / .txt / .zip 词库");
        }
        int files = 1;
        int entries;
        if (lower.endsWith(".zip")) {
            List<LexiconLoader.LexiconFile> parsed = LexiconLoader.loadZip(src);
            files = parsed.size();
            entries = 0;
            for (LexiconLoader.LexiconFile f : parsed) {
                entries += f.entries().size();
            }
            if (entries <= 0) {
                throw new IOException("压缩包里没有识别到词库");
            }
        } else {
            LexiconLoader.LexiconFile f = LexiconLoader.load(src);
            entries = f.entries().size();
            if (entries <= 0) {
                throw new IOException("词库里没有可用条目");
            }
        }
        Files.createDirectories(LEXICON_DIR);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        // 站点的合集包叫 bcd-lexicons-all.zip，而该前缀会被词库扫描排除，导入时去掉前缀
        if (base.toLowerCase(java.util.Locale.ROOT).startsWith("bcd-lexicons-")) {
            base = base.substring("bcd-lexicons-".length());
        }
        if (base.isBlank()) {
            base = "imported";
        }
        if (base.equalsIgnoreCase("search_weights")) {
            base = "search_weights-imported";
        }
        String ext = lower.endsWith(".txt") ? ".json" : lower.substring(dot);
        Path target = LEXICON_DIR.resolve(base + ext);
        // 拖进来的就是词库目录里的同一个文件：不复制，直接重载，避免 Files.copy 自己覆盖自己报错
        if (Files.exists(target) && Files.isSameFile(src, target)) {
            reload();
            return new ImportResult(target, files, entries, true);
        }
        boolean replaced = Files.exists(target);
        // .txt 与 .json 内容相同、只是扩展名不同：直接按字节复制，不再整份读进内存再写回
        Files.copy(src, target, StandardCopyOption.REPLACE_EXISTING);
        BetterCommandDisplay.LOGGER.info("[BCD] 拖拽导入词库 {}（{} 个文件，{} 条，{}）",
                target.getFileName(), files, entries, replaced ? "覆盖同名文件" : "新建");
        reload();
        return new ImportResult(target, files, entries, replaced);
    }

    // 异步导入：解析（CPU）+ 复制（IO）+ 重载都放到后台线程池，渲染线程立即返回
    // callback 在导入完成后于调用方指定的线程（默认 IO 线程）执行；null 表示不需要回调
    public static void importFileAsync(Path src,
                                       java.util.function.Consumer<ImportResult> onSuccess,
                                       java.util.function.Consumer<Throwable> onError) {
        com.bcd.bettercommanddisplay.client.BcdExecutors.runIo(() -> {
            try {
                ImportResult r = importFile(src);
                if (onSuccess != null) {
                    onSuccess.accept(r);
                }
            } catch (Throwable t) {
                if (onError != null) {
                    onError.accept(t);
                } else {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 异步导入词库失败：{}", t.toString());
                }
            }
        });
    }

    public static List<Path> lexiconFiles() {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(LEXICON_DIR)) {
            return out;
        }
        try (Stream<Path> s = Files.list(LEXICON_DIR)) {
            s.filter(p -> isLexiconFile(p.getFileName().toString())).forEach(out::add);
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库目录遍历失败：{}", e.toString());
        }
        // 按文件名排序加载，快照顺序跨平台稳定（目录迭代序因系统而异，会影响面板条目顺序）
        out.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return out;
    }

    // 旧结构迁移：
    // 1) lexicons/ 与 exports/ 子目录内文件并入词库目录
    // 2) 旧数据目录 bettercommanddisplay/ 下散落的词库文件（排除权重/导出包）迁入
    // 3) config/bcd-lexicons-<版本>/ 整体搬到与 config 同级
    // 旧目录迁移只需做一次：文件搬走后再扫也是空目录，但每次 reload 都要遍历 4 个目录
    private static boolean legacyMigrated = false;

    private static void migrateLegacy() {
        if (legacyMigrated) {
            return;
        }
        legacyMigrated = true;
        moveInto(LEXICON_DIR, LEGACY_DIR);
        moveInto(LEXICON_DIR, LEGACY_EXPORTS);
        moveLexiconsFromDataDir();
        moveInto(LEXICON_DIR, LEGACY_CONFIG_VERSIONED);
    }

    // 把旧数据目录下的词库源文件迁到版本化词库目录；导出包与权重文件留在数据目录
    private static void moveLexiconsFromDataDir() {
        if (!Files.isDirectory(DIR)) {
            return;
        }
        try (Stream<Path> s = Files.list(DIR)) {
            for (Path p : s.toList()) {
                if (Files.isDirectory(p)) {
                    continue;
                }
                String name = p.getFileName().toString();
                if (!isLexiconFile(name)) {
                    continue;
                }
                Path dest = LEXICON_DIR.resolve(name);
                if (Files.exists(dest)) {
                    BetterCommandDisplay.LOGGER.info("[BCD] 迁移跳过 {}：词库目录已有同名文件", name);
                    continue;
                }
                try {
                    Files.createDirectories(LEXICON_DIR);
                    Files.move(p, dest, StandardCopyOption.REPLACE_EXISTING);
                    BetterCommandDisplay.LOGGER.info("[BCD] 已迁移词库 {} 至版本化目录", name);
                } catch (IOException e) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 迁移词库 {} 失败：{}", name, e.toString());
                }
            }
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 旧数据目录词库迁移失败：{}", e.toString());
        }
    }

    private static void moveInto(Path target, Path legacy) {
        if (!Files.isDirectory(legacy)) {
            return;
        }
        try (Stream<Path> s = Files.list(legacy)) {
            for (Path p : s.toList()) {
                if (Files.isDirectory(p)) {
                    continue;
                }
                Path dest = target.resolve(p.getFileName().toString());
                if (Files.exists(dest)) {
                    BetterCommandDisplay.LOGGER.info("[BCD] 迁移跳过 {}：统一目录已有同名文件", p.getFileName());
                    continue;
                }
                try {
                    Files.move(p, dest, StandardCopyOption.REPLACE_EXISTING);
                    BetterCommandDisplay.LOGGER.info("[BCD] 已迁移 {} 至统一目录", p.getFileName());
                } catch (IOException e) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 迁移 {} 失败：{}", p.getFileName(), e.toString());
                }
            }
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 旧目录迁移失败：{}", e.toString());
            return;
        }
        try {
            Files.deleteIfExists(legacy);
        } catch (IOException ignored) {
            // 仍有未迁移文件时保留旧目录，下次启动继续尝试
        }
    }

    // 后台预加载与用户手动重载可能并发，统一加锁串行执行
    public static synchronized void reload() {
        long startMs = System.currentTimeMillis();
        // 内存红线：堆内存极度紧张时，跳过本次非必要的词库加载，避免 OOM 把游戏带崩
        // 已加载的快照保持不变，玩家只是看不到新导入的词库，不会崩溃
        if (com.bcd.bettercommanddisplay.client.BcdMemoryGuard.isLow() && !SNAPSHOT.value.isEmpty()) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 内存紧张，跳过词库重载（保留已有 {} 条）",
                    SNAPSHOT.value.size());
            return;
        }
        List<LexiconEntry> all = new ArrayList<>();
        Map<String, LexiconLoader.LexiconFile> files = new ConcurrentHashMap<>();
        // 选择性加载：配置里被禁用的 mod_id 整库跳过
        java.util.Set<String> disabled = new java.util.HashSet<>();
        try {
            for (String id : com.bcd.bettercommanddisplay.config.BcdConfig.LEXICON_DISABLED.get()) {
                disabled.add(id.toLowerCase(java.util.Locale.ROOT));
            }
        } catch (Exception ignored) {
        }
        try {
            ensureDefaults();
            migrateLegacy();
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库目录初始化失败：{}", e.toString());
        }

        List<Path> lexFiles = lexiconFiles();
        List<LexiconLoader.LexiconFile> candidates = new ArrayList<>();
        for (Path p : lexFiles) {
            try {
                String n = p.getFileName().toString();
                // 内存紧张时跳过体积过大的文件，防止一个大词库把堆撑爆
                if (com.bcd.bettercommanddisplay.client.BcdMemoryGuard.isLow()) {
                    long size = Files.size(p);
                    long cap = com.bcd.bettercommanddisplay.client.BcdMemoryGuard
                            .lexiconFileCapBytes(32L * 1024 * 1024);
                    if (size > cap) {
                        BetterCommandDisplay.LOGGER.warn("[BCD] 内存紧张，跳过过大词库 {}（{} MiB > 上限 {} MiB）",
                                n, size / 1024 / 1024, cap / 1024 / 1024);
                        continue;
                    }
                }
                List<LexiconLoader.LexiconFile> parsed = n.endsWith(".zip")
                        ? LexiconLoader.loadZip(p) : List.of(LexiconLoader.load(p));
                for (LexiconLoader.LexiconFile f : parsed) {
                    if (disabled.contains(f.modId().toLowerCase(java.util.Locale.ROOT))) {
                        BetterCommandDisplay.LOGGER.info("[BCD] 词库 {} 已按配置禁用，跳过加载", f.modId());
                    } else {
                        BetterCommandDisplay.LOGGER.info("[BCD] 读取词库候选 {}（{}，风格 {}，{} 条）",
                                n, f.modId(), f.style().isEmpty() ? "默认" : f.style(), f.entries().size());
                        candidates.add(f);
                    }
                }
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 读取失败，已跳过：{}", p.getFileName(), e.toString());
            }
        }
        CANDIDATES = List.copyOf(candidates);

        // 同一 mod_id 可能存在多个风格版本：按配置里的风格标签挑一份，没配就取文件名排序第一个
        Map<String, String> styleChoice = new java.util.HashMap<>();
        try {
            for (String s : com.bcd.bettercommanddisplay.config.BcdConfig.LEXICON_STYLE.get()) {
                int eq = s.indexOf('=');
                if (eq > 0) {
                    styleChoice.put(s.substring(0, eq).trim().toLowerCase(java.util.Locale.ROOT),
                            s.substring(eq + 1).trim());
                }
            }
        } catch (Exception ignored) {
        }
        Map<String, List<LexiconLoader.LexiconFile>> byMod = new java.util.LinkedHashMap<>();
        for (LexiconLoader.LexiconFile f : candidates) {
            byMod.computeIfAbsent(f.modId(), k -> new ArrayList<>()).add(f);
        }
        for (Map.Entry<String, List<LexiconLoader.LexiconFile>> en : byMod.entrySet()) {
            List<LexiconLoader.LexiconFile> list = en.getValue();
            LexiconLoader.LexiconFile pick = list.get(0);
            String want = styleChoice.get(en.getKey().toLowerCase(java.util.Locale.ROOT));
            if (want != null && !want.isBlank()) {
                LexiconLoader.LexiconFile match = null;
                for (LexiconLoader.LexiconFile f : list) {
                    if (want.equalsIgnoreCase(f.style())) {
                        match = f;
                        break;
                    }
                }
                if (match != null) {
                    pick = match;
                } else {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 没有风格 {}，退回默认版本", en.getKey(), want);
                }
            } else if (list.size() > 1) {
                BetterCommandDisplay.LOGGER.info("[BCD] 词库 {} 有 {} 个风格版本，未指定风格，使用 {}",
                        en.getKey(), list.size(), pick.style().isEmpty() ? "默认" : pick.style());
            }
            files.put(en.getKey(), pick);
            all.addAll(pick.entries());
        }
        applyOverrides(all, files);

        FILES = Map.copyOf(files);
        // 开放 API 词条合并进快照尾部：同名 key 文件词条优先（putIfAbsent）
        int apiAdded = 0;
        if (!API_ENTRIES.isEmpty()) {
            java.util.Set<String> covered = new java.util.HashSet<>();
            for (LexiconEntry fe : all) {
                covered.add(fe.key().toLowerCase(java.util.Locale.ROOT));
            }
            for (LexiconEntry e : API_ENTRIES.values()) {
                if (covered.add(e.key().toLowerCase(java.util.Locale.ROOT))) {
                    all.add(e);
                    apiAdded++;
                }
            }
        }
        SNAPSHOT.value = List.copyOf(all);
        REVISION++;
        Map<String, LexiconEntry> idx = new java.util.HashMap<>();
        Map<String, String> modIdx = new java.util.HashMap<>();
        for (LexiconEntry e : all) {
            idx.putIfAbsent(e.key().toLowerCase(java.util.Locale.ROOT), e);
        }
        for (Map.Entry<String, LexiconLoader.LexiconFile> kv : files.entrySet()) {
            for (LexiconEntry e : kv.getValue().entries()) {
                modIdx.putIfAbsent(e.key().toLowerCase(java.util.Locale.ROOT), kv.getKey());
            }
        }
        BY_KEY = java.util.Collections.unmodifiableMap(idx);
        BY_KEY_MOD = java.util.Collections.unmodifiableMap(modIdx);
        if (apiAdded > 0) {
            BetterCommandDisplay.LOGGER.info("[BCD] 合并开放 API 词条 {} 条", apiAdded);
        }
        long elapsed = System.currentTimeMillis() - startMs;
        BetterCommandDisplay.LOGGER.info("[BCD] 词库重载完成：{} 个文件，共 {} 条，耗时 {} ms",
                files.size(), all.size(), elapsed);
        // 词库变了，指令图谱的补全关系需要同步重读（文件很小，纯本地解析）
        BcdCommandGraph.reload();
        com.bcd.bettercommanddisplay.client.BcdMetrics.recordLexiconLoad(elapsed, all.size());
        loaded = true;
        synchronized (LOAD_LOCK) {
            LOAD_LOCK.notifyAll();
        }
        for (Runnable r : RELOAD_LISTENERS) {
            try {
                r.run();
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 词库重载监听器执行失败：{}", e.toString());
            }
        }
    }

    // ── 开放 API 支撑（com.bcd.bettercommanddisplay.api.BcdApi 调用）──
    public static void apiRegister(LexiconEntry entry) {
        API_ENTRIES.put(entry.key().toLowerCase(java.util.Locale.ROOT), entry);
    }

    public static boolean apiUnregister(String key) {
        return API_ENTRIES.remove(key.toLowerCase(java.util.Locale.ROOT)) != null;
    }

    public static void apiAddReloadListener(Runnable listener) {
        RELOAD_LISTENERS.add(listener);
    }

    // 首次运行：把 jar 内置的原版指令词库提取到词库目录，玩家进世界前就能看到原版指令释义
    // 同时写入版本标记，避免进世界后因版本不一致又重建一次覆盖玩家已有释义
    private static void ensureDefaults() throws IOException {
        Files.createDirectories(DIR);
        Files.createDirectories(LEXICON_DIR);
        Path vanilla = LEXICON_DIR.resolve("vanilla.json");
        if (!Files.exists(vanilla)) {
            try (InputStream is = LexiconManager.class.getResourceAsStream(
                    "/assets/bettercommanddisplay/builtin_vanilla.json")) {
                if (is != null) {
                    Files.copy(is, vanilla);
                    BetterCommandDisplay.LOGGER.info("[BCD] 已提取内置原版指令词库（{} 条）到词库目录",
                            countEntries(vanilla));
                }
            } catch (IOException e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 内置原版词库提取失败：{}", e.toString());
            }
        }
        // 扩展指令词库：# / // 前缀的未注册指令（Baritone、WorldEdit 等）
        // 独立文件，玩家可单独编辑或删除；删除后不会重新覆盖玩家已有的修改
        Path extras = LEXICON_DIR.resolve("extras.json");
        if (!Files.exists(extras)) {
            try (InputStream is = LexiconManager.class.getResourceAsStream(
                    "/assets/bettercommanddisplay/builtin_extras.json")) {
                if (is != null) {
                    Files.copy(is, extras);
                    BetterCommandDisplay.LOGGER.info("[BCD] 已提取扩展指令词库（{} 条）到词库目录",
                            countEntries(extras));
                }
            } catch (IOException e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 扩展指令词库提取失败：{}", e.toString());
            }
        }
        Path zhMark = LEXICON_DIR.resolve("vanilla_zh.done");
        if (!Files.exists(zhMark)) {
            try {
                Files.writeString(zhMark, BetterCommandDisplay.VERSION);
            } catch (IOException ignored) {
            }
        }
    }

    // 粗略统计词条数：按 "key" 出现次数计，仅供日志
    private static long countEntries(Path p) {
        try {
            return Files.lines(p).filter(l -> l.contains("\"key\"")).count();
        } catch (IOException e) {
            return 0;
        }
    }
}
