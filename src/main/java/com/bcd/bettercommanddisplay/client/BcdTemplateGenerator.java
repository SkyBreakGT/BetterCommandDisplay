package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import net.minecraftforge.forgespi.language.IModInfo;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

@Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class BcdTemplateGenerator {
    private static volatile boolean done = false;
    // 模板生成放到后台线程：扫模组 jar、读写词库这些磁盘活不再卡在进世界的那几帧
    private static volatile boolean generating = false;
    // 进入世界后开始计时的时刻（毫秒）：0 表示尚未开始计时，用于进世界后延迟生成，避开区块加载高峰
    // 后台线程会重置这个计时，用 volatile 保证主线程及时看到
    private static volatile long joinedAt = 0;
    // 会话号：切世界/断线自增，后台结果只对发起它的那一局生效
    private static volatile int session = 0;

    private BcdTemplateGenerator() {
    }

    public static boolean isDone() {
        return done;
    }

    // 分级重制模板（设置界面手动触发）：0=升级合并（保留释义） 1=重建原版词库 2=重建全部（含服务器快照）。
    // 需在世界中执行（模板来自实时指令树）；重制后自动重载词库
    public static synchronized void regenerate(int level) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 模板重制失败：不在世界中");
            if (mc.player != null) {
                notify(mc, "需先进入世界再执行重制");
            }
            return;
        }
        if (generating) {
            notify(mc, "模板正在生成，请稍候再试");
            return;
        }
        // 指令树只能在主线程读；扫模组 jar、写文件是磁盘活，必须挪到后台，
        // 否则点「重建」会把渲染线程卡住几秒甚至十几秒
        List<LexiconEntry> literals;
        try {
            literals = LexiconExporter.collectAllLiteralPaths();
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 手动重制失败：读取指令树出错：{}", e.toString());
            notify(mc, "模板重制失败，详见日志");
            return;
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 手动重制模板，级别 {}", level);
        Path dir = LexiconManager.lexiconDir();
        String tag = currentTag(mc);
        int sid = session;
        generating = true;
        done = false;
        Thread t = new Thread(() -> {
            try {
                if (level >= 1) {
                    Files.deleteIfExists(dir.resolve("vanilla.json"));
                    Files.deleteIfExists(dir.resolve("vanilla_zh.done"));
                    Files.deleteIfExists(dir.resolve("vanilla_extras.json"));
                }
                if (level >= 2) {
                    try (var s = Files.list(dir)) {
                        for (Path p : s.filter(p -> p.getFileName().toString().startsWith("server-")
                                && p.getFileName().toString().endsWith(".json")).toList()) {
                            Files.deleteIfExists(p);
                        }
                    }
                }
                generate(mc, literals, tag);
                // 生成期间可能已经切世界/断线：只对发起它的那一局生效
                if (sid == session) {
                    done = true;
                    notify(mc, "模板重制完成（级别 " + level + "）");
                }
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 模板重制失败：{}", e.toString());
                if (sid == session) {
                    notify(mc, "模板重制失败，详见日志");
                }
            } finally {
                generating = false;
            }
        }, "BCD-Template-Manual");
        t.setDaemon(true);
        t.start();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || done || generating) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null || mc.level == null
                || mc.getConnection().commands.getRoot().getChildren().isEmpty()) {
            joinedAt = 0;
            return;
        }
        // 加载遮罩（区块/资源）还在时先不干活，避免和进世界抢 CPU
        if (mc.getOverlay() != null) {
            joinedAt = 0;
            return;
        }
        long now = System.currentTimeMillis();
        if (joinedAt == 0) {
            joinedAt = now;
            return;
        }
        // 进世界后再缓一会儿：低配机器上第一波区块加载最重，先让玩家站定
        if (now - joinedAt < (BcdPerf.lowEnd() ? 6000 : 2500)) {
            return;
        }
        // 指令树只在主线程遍历：网络线程随时会合并新指令树，跨线程遍历会撞上非并发容器
        List<LexiconEntry> literals;
        try {
            literals = LexiconExporter.collectAllLiteralPaths();
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 指令树读取失败，下个周期重试：{}", e.toString());
            return;
        }
        String tag = currentTag(mc);
        int sid = session;
        generating = true;
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                generate(mc, literals, tag);
                ok = true;
            } catch (Throwable e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 指令模板自动生成失败：{}", e.toString());
            } finally {
                generating = false;
                if (sid == session) {
                    if (ok) {
                        done = true;
                    } else {
                        // 失败不能置 done，否则一次异常就永久关掉自动生成；
                        // 重置计时让它按正常退避时间再试一次
                        joinedAt = System.currentTimeMillis();
                    }
                }
            }
        }, "BCD-Template");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    // 手动重制与后台自动生成共用一把锁：两边都会写同一批词库文件，串行执行避免互相覆盖
    private static synchronized void generate(Minecraft mc, List<LexiconEntry> collected, String tag) throws Exception {
        Path dir = LexiconManager.lexiconDir();
        Files.createDirectories(dir);
        boolean changed = false;

        Path vanilla = dir.resolve("vanilla.json");
        // 一个模组一个词库文件：原版指令模板与内容词条（选择器/物品/实体/药水/附魔）统一进 vanilla.json；
        // 旧版拆成 vanilla.json + vanilla_extras.json 两个文件，检测到旧文件时迁移合并并删除
        // 运行时指令树里混着模组/服务器插件指令（如 /verity-admin）：原版词库只收原版根指令，
        // 其余一律分流到各自的词库文件，避免原版与插件混在一个文件里
        Set<String> roots = vanillaRoots();
        List<LexiconEntry> literals = new ArrayList<>();
        List<LexiconEntry> modCmds = new ArrayList<>();
        for (LexiconEntry e : collected) {
            if (isVanillaCmd(e.key(), roots)) {
                literals.add(e);
            } else {
                modCmds.add(e);
            }
        }
        Map<String, LexiconEntry> old = readExisting(vanilla);
        Path extras = dir.resolve("vanilla_extras.json");
        Map<String, LexiconEntry> oldExtras = readExisting(extras);
        boolean migrate = !oldExtras.isEmpty();
        for (Map.Entry<String, LexiconEntry> e : oldExtras.entrySet()) {
            old.putIfAbsent(e.getKey(), e.getValue());
        }
        // 旧版生成器曾把 ResourceKey[...] 整串当词条 key 写入：检测到就剔除垃圾条目并触发重写。
        // 注意 readExisting 的 key 已全部转小写，比较必须用小写前缀，否则永远漏检
        boolean hadGarbage = old.keySet().stream().anyMatch(k -> k.startsWith("resourcekey["));
        if (hadGarbage) {
            int before = old.size();
            old.keySet().removeIf(k -> k.startsWith("resourcekey["));
            BetterCommandDisplay.LOGGER.info("[BCD] 剔除旧版 ResourceKey 垃圾词条 {} 条", before - old.size());
        }

        // 旧版 vanilla.json 把模组/服务器指令也写了进来：带释义迁出，稍后写入对应词库文件，
        // 玩家已经填过的释义不会因为这次纠正而丢失
        Map<String, LexiconEntry> carried = new LinkedHashMap<>();
        for (Map.Entry<String, LexiconEntry> en : new ArrayList<>(old.entrySet())) {
            if (!isVanillaCmd(en.getKey(), roots)) {
                carried.put(en.getKey(), en.getValue());
                old.remove(en.getKey());
            }
        }

        Path zhMark = dir.resolve("vanilla_zh.done");
        // 标记里存版本号：内置释义表随版本更新，版本变了就重建一次（手工释义仍保留，
        // 词段拼接出来的旧释义会被内置表覆盖）
        String zhMarkText = Files.exists(zhMark) ? Files.readString(zhMark).trim() : "";
        boolean zhFirst = !zhMarkText.equals(BetterCommandDisplay.VERSION);
        // 按 key 集合判断模板是否缺条目，不用数量比较：用户手工条目会让数量虚高，
        // 注册表里物品/实体同名 ID（如 minecraft:potion）在文件里只能存一条，按原始数量会永远判缺、
        // 每次进世界重新生成并扫描全部模组 jar。确需生成时才做语言反查
        Set<String> cmdKeys = new HashSet<>();
        for (LexiconEntry e : literals) {
            cmdKeys.add(e.key().toLowerCase(Locale.ROOT));
        }
        boolean needCmd = !old.keySet().containsAll(cmdKeys);
        boolean needContent = !old.keySet().containsAll(contentKeys());
        // 语言反查索引在一次生成内共享：扫全部模组 jar 是磁盘重活，
        // 之前原版模板/模组词库/rest 各扫一遍，300 模组整合包等于把每个 jar 开三次
        Map<String, String>[] langShared = new Map[1];
        java.util.function.Supplier<Map<String, String>> langSupplier = () -> {
            if (langShared[0] == null) {
                langShared[0] = buildLangIndex();
            }
            return langShared[0];
        };
        if (needCmd || needContent || zhFirst || migrate || hadGarbage || !carried.isEmpty()) {
            List<LexiconEntry> fresh = new ArrayList<>(literals);
            fresh.addAll(collectContentEntries(langSupplier.get()));
            List<LexiconEntry> merged = builtinZh(mergeOld(fresh, old, true));
            // 内容与旧文件完全一致就不写盘：每次进世界都全量重写再整库重解析是固定浪费。
            // 垃圾词条/迁出非原版这两条必须强制重写：它们的条目是从文件里"删掉"的，
            // 只靠条目比对会判成"没变化"，旧文件里的残留就永远清不掉
            if (hadGarbage || !carried.isEmpty() || !unchanged(merged, old)) {
                BetterCommandDisplay.LOGGER.info("[BCD] 原版模板需要更新：指令缺失={} 内容缺失={} 首次释义={} 旧文件迁移={} 垃圾词条={} 迁出非原版={}",
                        needCmd, needContent, zhFirst, migrate, hadGarbage, carried.size());
                LexiconExporter.writeTo(vanilla, "vanilla", "原版", merged, null);
                changed = true;
                // 提示带版本号：玩家可借此确认游戏内实际加载的构建新旧
                notify(mc, "v" + BetterCommandDisplay.VERSION + " 已生成原版词库 " + merged.size()
                        + " 条（指令+内容合并，内置中文释义已填充，已有释义保留）");
            }
            if (zhFirst) {
                try {
                    Files.writeString(zhMark, BetterCommandDisplay.VERSION);
                } catch (Exception ignored) {
                }
            }
            if (migrate) {
                // 旧版 extras 拆出来的条目已并入 vanilla：文件必须删掉，否则下次进世界又被并一次
                try {
                    Files.deleteIfExists(extras);
                    changed = true;
                } catch (Exception ignored) {
                }
            }
        }

        // 模组/服务器指令分流：根指令前缀匹配本地已装模组 id（一个模组一个文件），
        // 未归类的进 server-<tag>.json（单机为 server-local.json）——原版词库保持纯净。
        // 后续步骤只读文件不读快照，reload 攒到最后统一做一次（每次 reload 都是全量解析）
        if (writeCommandLexicons(dir, tag, modCmds, carried, langSupplier)) {
            changed = true;
        }
        if (!carried.isEmpty()) {
            notify(mc, "已把 " + carried.size() + " 条模组/服务器指令从原版词库迁出（原版只保留原版指令）");
        }
        // 旧版快照可能仍混着原版指令：检测到就剔除重写
        if (migrateVanillaFromSnapshot(dir.resolve("server-" + tag + ".json"), tag, mc)) {
            changed = true;
        }

        if (changed) {
            LexiconManager.reload();
        }
    }

    // 当前存档/服务器标识：单机固定 local，多人按服务器地址
    private static String currentTag(Minecraft mc) {
        ServerData data = mc.getCurrentServer();
        if (mc.hasSingleplayerServer() || data == null || data.ip == null) {
            return "local";
        }
        return data.ip.replaceAll("[^a-zA-Z0-9.-]", "_").toLowerCase(Locale.ROOT);
    }

    // 模组/服务器指令写入独立词库：一个模组一个文件，只有一两条的模组并入 rest 避免碎片文件；
    // carried 是从旧 vanilla.json 迁出的条目（已带释义），同 key 覆盖新模板的空释义；
    // langSupplier 与调用方共享语言反查索引，只在新建文件需要翻译时才真正扫模组 jar
    private static boolean writeCommandLexicons(Path dir, String tag,
                                                List<LexiconEntry> fresh,
                                                Map<String, LexiconEntry> carried,
                                                java.util.function.Supplier<Map<String, String>> langSupplier) throws Exception {
        if (fresh.isEmpty() && carried.isEmpty()) {
            return false;
        }
        Map<String, LexiconEntry> pool = new LinkedHashMap<>();
        for (LexiconEntry e : fresh) {
            pool.put(e.key().toLowerCase(Locale.ROOT), e);
        }
        pool.putAll(carried);
        Map<String, String> modNames = new LinkedHashMap<>();
        for (IModInfo info : ModList.get().getMods()) {
            modNames.put(info.getModId(), info.getDisplayName());
        }
        // 按模组 id 长度降序：短 id（如 v）不能抢在长 id（如 verity）之前匹配，
        // 否则 /verityfakeexit 会被 v 截胡而进错词库文件
        List<String> sortedIds = modNames.keySet().stream()
                .sorted((a, b) -> Integer.compare(b.length(), a.length()))
                .toList();
        // 指令根词归属判定：除常见的 modid / modid_xxx / modid-xxx 外，
        // 也兼容把模组名直接拼进指令名的写法（verityfakeexit、recoververity），
        // 命中即归入对应模组词库，避免散落在 server-local.json 里全部 (未翻译)
        java.util.function.Function<String, String> findMod = first -> {
            for (String id : sortedIds) {
                // 太短的 id（如单个字母）会把无关指令全吞掉，直接跳过
                if (id.length() < 3) {
                    continue;
                }
                // 只认前缀/后缀：verityfakeexit、recoververity 这类拼接写法都能归对，
                // 裸 contains 则会让中间任意位置出现的 id 把无关指令误归
                if (first.startsWith(id) || first.endsWith(id)) {
                    return id;
                }
            }
            return null;
        };
        Map<String, List<LexiconEntry>> byMod = new LinkedHashMap<>();
        List<LexiconEntry> rest = new ArrayList<>();
        for (LexiconEntry e : pool.values()) {
            String first = e.key().substring(1).split("[ :]", 2)[0].toLowerCase(Locale.ROOT);
            String hit = findMod.apply(first);
            if (hit != null) {
                byMod.computeIfAbsent(hit, k -> new ArrayList<>()).add(e);
            } else {
                rest.add(e);
            }
        }
        Set<String> roots = vanillaRoots();
        boolean changed = false;
        Map<String, String> lang = null;
        for (Map.Entry<String, List<LexiconEntry>> g : byMod.entrySet()) {
            List<LexiconEntry> list = g.getValue();
            if (list.size() < 2) {
                rest.addAll(list);
                continue;
            }
            Path file = dir.resolve("server-" + g.getKey() + ".json");
            if (!Files.exists(file)) {
                // 新建文件时才扫模组 jar 做语言反查，已有文件完全跳过
                if (lang == null) {
                    lang = langSupplier.get();
                }
                list = fillTranslations(list, lang);
            }
            List<LexiconEntry> glossed = composeModGloss(list);
            // 根指令（只有模组名一段，如 /jade /connectivity）查不到词段释义时，
            // 用模组显示名兜底，避免整屏 (未翻译)
            String cname = modNames.getOrDefault(g.getKey(), g.getKey());
            List<LexiconEntry> filled = new ArrayList<>(glossed.size());
            for (LexiconEntry e : glossed) {
                if (e.value().isBlank() && e.key().startsWith("/")
                        && !e.key().substring(1).contains(" ")) {
                    filled.add(new LexiconEntry(e.key(), cname, e.type(),
                            e.nbtSchema(), e.idSegments(), e.detail()));
                } else {
                    filled.add(e);
                }
            }
            Map<String, LexiconEntry> oldFile = readExisting(file);
            int beforePurge = oldFile.size();
            Map<String, LexiconEntry> oldEntries = purgeVanilla(oldFile, roots);
            List<LexiconEntry> merged = mergeOld(filled, oldEntries);
            // 剔除过原版指令（旧文件残留）时必须重写；否则内容一致就跳过，不再每次进世界全量写盘
            if (oldEntries.size() == beforePurge && unchanged(merged, oldEntries)) {
                continue;
            }
            LexiconExporter.writeTo(file, "server-" + g.getKey(),
                    modNames.getOrDefault(g.getKey(), g.getKey()), merged, null);
            BetterCommandDisplay.LOGGER.info("[BCD] 模组指令词库 {} 已更新：{} 条", g.getKey(), merged.size());
            changed = true;
        }
        if (!rest.isEmpty()) {
            Path file = dir.resolve("server-" + tag + ".json");
            if (!Files.exists(file)) {
                if (lang == null) {
                    lang = langSupplier.get();
                }
                rest = fillTranslations(rest, lang);
            }
            List<LexiconEntry> glossed = composeModGloss(rest);
            // rest 组的根指令（如 /mfrc /v）同样用匹配到的模组显示名兜底；
            // 匹配不到模组的（纯插件/自定义指令）才留空待填
            List<LexiconEntry> filled = new ArrayList<>(glossed.size());
            for (LexiconEntry e : glossed) {
                if (e.value().isBlank() && e.key().startsWith("/")
                        && !e.key().substring(1).contains(" ")) {
                    String first = e.key().substring(1).toLowerCase(Locale.ROOT);
                    String mid = findMod.apply(first);
                    String cname = mid != null ? modNames.getOrDefault(mid, mid) : "";
                    filled.add(cname.isEmpty() ? e : new LexiconEntry(e.key(), cname, e.type(),
                            e.nbtSchema(), e.idSegments(), e.detail()));
                } else {
                    filled.add(e);
                }
            }
            Map<String, LexiconEntry> oldSnap = readExisting(file);
            int beforePurge = oldSnap.size();
            purgeVanilla(oldSnap, roots);
            // 旧 server-local.json 里可能还留着此前归错组的模组指令（如 verityfakeexit），
            // 这些现在已拆到对应 server-<modid>.json，从 local 里剔除避免同一条在两个文件重复
            boolean pruned = oldSnap.keySet().removeIf(k -> {
                if (!k.startsWith("/")) {
                    return false;
                }
                String first = k.substring(1).split("[ :]", 2)[0].toLowerCase(Locale.ROOT);
                return findMod.apply(first) != null;
            });
            List<LexiconEntry> merged = mergeOld(filled, oldSnap);
            // 有剔除（原版残留 / 归错组）时一定要重写，否则跳过多余的写盘与整库重载
            if (!pruned && oldSnap.size() == beforePurge && unchanged(merged, oldSnap)) {
                return changed;
            }
            LexiconExporter.writeTo(file, "server-" + tag,
                    "local".equals(tag) ? "本地指令" : "服务器指令", merged, null);
            BetterCommandDisplay.LOGGER.info("[BCD] {} 指令词库已更新：{} 条", tag, merged.size());
            changed = true;
        }
        return changed;
    }

    // 模板条目与旧文件是否完全一致：一致就不重写文件、也不触发整库重载。
    // 之前每次进世界都把 8 个 server 词库全量重写 + 全量解析（实测 40~70ms），
    // 这是进世界几秒内 CPU 抬头的固定来源
    private static boolean unchanged(List<LexiconEntry> merged, Map<String, LexiconEntry> old) {
        if (old.size() != merged.size()) {
            return false;
        }
        for (LexiconEntry e : merged) {
            LexiconEntry p = old.get(e.key().toLowerCase(Locale.ROOT));
            if (p == null
                    || !p.key().equalsIgnoreCase(e.key())
                    || !p.value().equals(e.value())
                    || !p.type().equals(e.type())
                    || !p.detail().equals(e.detail())
                    || !p.nbtSchema().equals(e.nbtSchema())
                    || !p.idSegments().equals(e.idSegments())) {
                return false;
            }
        }
        return true;
    }

    // 原版指令判定：非指令词条（内容条目）不参与分流，指令按根词是否属于原版集合判定
    private static boolean isVanillaCmd(String key, Set<String> roots) {
        if (!key.startsWith("/")) {
            return true;
        }
        String first = key.substring(1).split("[ :]", 2)[0].toLowerCase(Locale.ROOT);
        return roots.contains(first);
    }

    // 服务器词库只保留模组/插件指令：原版指令归 vanilla.json，这里把原版条目剔除
    // （早期写成 !isVanillaCmd，把模组条目连玩家已填释义一起删光，重载后表现为"翻译全没了"）
    private static Map<String, LexiconEntry> purgeVanilla(Map<String, LexiconEntry> entries, Set<String> roots) {
        entries.keySet().removeIf(k -> k.startsWith("/") && isVanillaCmd(k, roots));
        return entries;
    }

    // 原版根指令集合：内置释义表全部指令路径的首段 + 词段表全部词段。
    // 服务器快照与原版词库按此划分归属——原版指令归 vanilla.json，其余才进服务器快照
    private static volatile Set<String> vanillaRootsCache = null;

    static Set<String> vanillaRoots() {
        loadZhTable();
        Set<String> roots = vanillaRootsCache;
        if (roots == null) {
            roots = new HashSet<>();
            for (String p : zhPaths.keySet()) {
                roots.add(p.split(" ")[0]);
            }
            roots.addAll(zhWords.keySet());
            vanillaRootsCache = roots;
        }
        return roots;
    }

    // 旧版服务器快照里混着原版指令：剔除（原版词库已有同款模板与内置释义），条目有变化才重写。
    // 返回是否有改动：reload 由调用方在最后统一做，避免一次生成解析两遍全部词库
    private static boolean migrateVanillaFromSnapshot(Path serverFile, String tag, Minecraft mc) {
        try {
            Map<String, LexiconEntry> oldSnap = readExisting(serverFile);
            if (oldSnap.isEmpty()) {
                return false;
            }
            Set<String> roots = vanillaRoots();
            int before = oldSnap.size();
            oldSnap.keySet().removeIf(k -> {
                if (!k.startsWith("/")) {
                    return false;
                }
                String first = k.substring(1).split("[ :]", 2)[0].toLowerCase(Locale.ROOT);
                return roots.contains(first);
            });
            if (oldSnap.size() < before) {
                if (oldSnap.isEmpty()) {
                    // 快照里全是原版指令：文件已无存在意义，直接删除
                    Files.deleteIfExists(serverFile);
                    notify(mc, "服务器快照全是原版指令，已删除（原版词库已有）");
                } else {
                    LexiconExporter.writeTo(serverFile, "server-" + tag, "服务器指令",
                            new ArrayList<>(oldSnap.values()), null);
                    notify(mc, "已从服务器快照剔除 " + (before - oldSnap.size())
                            + " 条原版指令（原版词库已有，不再混入快照）");
                }
                return true;
            }
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 服务器快照剔除原版指令失败：{}", e.toString());
        }
        return false;
    }

    private static void notify(Minecraft mc, String text) {
        // 生成在后台线程跑，提示必须回主线程再发
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(
                        Component.literal("[BCD] " + text).withStyle(ChatFormatting.GOLD), false);
            }
        });
    }

    // 本地语言反查：收集所有已装模组 lang 文件里 "commands." 开头的条目，zh_cn 优先
    // 结果整个会话只建一次：扫全部模组 jar 要开几百个 zip，之前每次新建词库文件（换服务器、
    // 新模组指令）都会重扫一遍，表现为进世界/换服后几秒内 CPU 突然拉高
    private static volatile Map<String, String> langIndexCache = null;

    private static synchronized Map<String, String> buildLangIndex() {
        Map<String, String> cached = langIndexCache;
        if (cached != null) {
            return cached;
        }
        Map<String, String> idx = new HashMap<>();
        try {
            for (IModInfo info : ModList.get().getMods()) {
                var fileInfo = ModList.get().getModFileById(info.getModId());
                if (fileInfo != null) {
                    readLang(idx, fileInfo.getFile().getFilePath(), info.getModId());
                }
            }
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 本地语言反查跳过：{}", e.toString());
        }
        langIndexCache = idx;
        return idx;
    }

    private static void readLang(Map<String, String> idx, Path modRoot, String modId) {
        String base = "assets/" + modId + "/lang/";
        if (Files.isDirectory(modRoot)) {
            for (String f : new String[]{"zh_cn.json", "en_us.json"}) {
                Path p = modRoot.resolve(base + f);
                if (Files.exists(p)) {
                    try {
                        readLangJson(idx, Files.readString(p), f.equals("zh_cn.json"));
                    } catch (Exception ignored) {
                    }
                }
            }
            return;
        }
        try (ZipFile zf = new ZipFile(modRoot.toFile())) {
            for (String f : new String[]{"zh_cn.json", "en_us.json"}) {
                var entry = zf.getEntry(base + f);
                if (entry != null) {
                    try (var is = zf.getInputStream(entry)) {
                        readLangJson(idx, new String(is.readAllBytes(), StandardCharsets.UTF_8), f.equals("zh_cn.json"));
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void readLangJson(Map<String, String> idx, String text, boolean primary) {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            for (var es : o.entrySet()) {
                String key = es.getKey();
                if (!es.getValue().isJsonPrimitive()) {
                    continue;
                }
                // commands.* 供服务器指令释义反查；item./block./entity./effect./enchantment.*
                // 供内容词条按注册项 descriptionId 反查（与 lang key 一致）
                boolean isCmd = key.startsWith("commands.");
                boolean isContent = key.startsWith("item.") || key.startsWith("block.")
                        || key.startsWith("entity.") || key.startsWith("effect.")
                        || key.startsWith("enchantment.");
                if (!isCmd && !isContent) {
                    continue;
                }
                String val = es.getValue().getAsString();
                if (val.isBlank()) {
                    continue;
                }
                if (primary) {
                    idx.put(key, val);
                } else {
                    idx.putIfAbsent(key, val);
                }
                if (isCmd) {
                    int dot = key.lastIndexOf('.');
                    if (dot > 0) {
                        String last = "cmd:" + key.substring(dot + 1).toLowerCase(Locale.ROOT);
                        if (primary) {
                            idx.put(last, val);
                        } else {
                            idx.putIfAbsent(last, val);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    // 读取已生成的模板文件，构建小写 key → 条目映射（文件不存在或损坏时返回空表）
    private static Map<String, LexiconEntry> readExisting(Path file) {
        Map<String, LexiconEntry> old = new LinkedHashMap<>();
        if (Files.exists(file)) {
            try {
                for (LexiconEntry e : LexiconLoader.load(file).entries()) {
                    old.put(e.key().toLowerCase(Locale.ROOT), e);
                }
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 旧模板 {} 读取失败，将整体重新生成：{}",
                        file.getFileName(), e.toString());
            }
        }
        return old;
    }

    // 合并新旧模板：旧文件已填释义/备注/NBT 结构的条目原样保留，其余用新模板条目；
    // 用户自行添加的条目（不在新模板里）也原样保留，模板升级不丢手工内容
    private static List<LexiconEntry> mergeOld(List<LexiconEntry> fresh, Map<String, LexiconEntry> old) {
        return mergeOld(fresh, old, false);
    }

    // preferFreshOnGloss：旧值是词段拼接出来的（含"·"）时不当作已填释义，用内置表重新覆盖
    private static List<LexiconEntry> mergeOld(List<LexiconEntry> fresh, Map<String, LexiconEntry> old,
                                               boolean preferFreshOnGloss) {
        List<LexiconEntry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (LexiconEntry e : fresh) {
            // 同一 key 只保留一条：注册表里物品/实体可能同名（minecraft:potion），
            // 不去重会把同一条写两遍，文件重新读取时又被合成一条
            if (!seen.add(e.key().toLowerCase(Locale.ROOT))) {
                continue;
            }
            LexiconEntry prev = old.get(e.key().toLowerCase(Locale.ROOT));
            boolean composed = preferFreshOnGloss && prev != null && prev.value().contains("·");
            boolean manual = !composed && prev != null && (!prev.value().isBlank()
                    || !prev.detail().isBlank() || !prev.nbtSchema().isEmpty() || !prev.idSegments().isEmpty());
            if (manual) {
                out.add(new LexiconEntry(e.key(), prev.value(),
                        prev.type().isBlank() ? e.type() : prev.type(),
                        prev.nbtSchema().isEmpty() ? e.nbtSchema() : prev.nbtSchema(),
                        prev.idSegments().isEmpty() ? e.idSegments() : prev.idSegments(),
                        prev.detail().isBlank() ? e.detail() : prev.detail()));
            } else {
                out.add(e);
            }
        }
        for (LexiconEntry e : old.values()) {
            if (seen.add(e.key().toLowerCase(Locale.ROOT))) {
                out.add(e);
            }
        }
        return out;
    }

    // 内置原版指令中文释义表（jar 内资源，非指令内容硬编码：词条仍由指令树生成，此处只补翻译）
    private static Map<String, String> zhPaths;
    private static Map<String, String> zhWords;
    // 模组/插件指令词段表：只用于释义兜底拼接，不参与原版指令归属判定
    private static Map<String, String> zhModWords;

    private static synchronized void loadZhTable() {
        if (zhWords != null) {
            return;
        }
        Map<String, String> paths = new HashMap<>();
        Map<String, String> words = new HashMap<>();
        Map<String, String> modWords = new HashMap<>();
        try (var is = BcdTemplateGenerator.class.getResourceAsStream(
                "/assets/bettercommanddisplay/zh_commands.json")) {
            if (is != null) {
                JsonObject o = JsonParser.parseString(
                        new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                if (o.has("paths")) {
                    for (var es : o.getAsJsonObject("paths").entrySet()) {
                        paths.put(es.getKey().toLowerCase(Locale.ROOT), es.getValue().getAsString());
                    }
                }
                if (o.has("words")) {
                    for (var es : o.getAsJsonObject("words").entrySet()) {
                        words.put(es.getKey().toLowerCase(Locale.ROOT), es.getValue().getAsString());
                    }
                }
                if (o.has("mod_words")) {
                    for (var es : o.getAsJsonObject("mod_words").entrySet()) {
                        modWords.put(es.getKey().toLowerCase(Locale.ROOT), es.getValue().getAsString());
                    }
                }
            }
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 内置中文释义表读取失败：{}", e.toString());
        }
        zhPaths = paths;
        zhWords = words;
        zhModWords = modWords;
    }

    // 模组/插件指令释义兜底：路径段能查到的部分拼成"调试·玩家"，查不到的段（通常是模组指令根名）跳过；
    // 一段都查不到就保持留空待填。只用于 server-*.json，不参与原版词库
    private static List<LexiconEntry> composeModGloss(List<LexiconEntry> list) {
        loadZhTable();
        if (zhWords.isEmpty() && zhModWords.isEmpty()) {
            return list;
        }
        List<LexiconEntry> out = new ArrayList<>(list.size());
        for (LexiconEntry e : list) {
            if (!e.value().isBlank() || !e.key().startsWith("/")) {
                out.add(e);
                continue;
            }
            List<String> parts = new ArrayList<>();
            for (String seg : e.key().substring(1).toLowerCase(Locale.ROOT).split(" ")) {
                String w = zhModWords.get(seg);
                if (w == null) {
                    w = zhWords.get(seg);
                }
                if (w != null && !parts.contains(w)) {
                    parts.add(w);
                    continue;
                }
                // 整段查不到时，对含下划线的段（如 auto_translation）再拆成子词逐个反查，
                // 子词全部未知才放弃；已知整段释义（如 pack_resource=资源包）优先保留
                if (seg.contains("_")) {
                    for (String sub : seg.split("_")) {
                        if (sub.isEmpty()) {
                            continue;
                        }
                        w = zhModWords.get(sub);
                        if (w == null) {
                            w = zhWords.get(sub);
                        }
                        if (w != null && !parts.contains(w)) {
                            parts.add(w);
                        }
                    }
                }
            }
            out.add(parts.isEmpty() ? e : new LexiconEntry(e.key(), String.join("·", parts),
                    e.type(), e.nbtSchema(), e.idSegments(), e.detail()));
        }
        return out;
    }

    // 给 value 为空的字面量路径填内置释义：整路径命中优先，否则全部词段命中时拼接；任一环节缺失保持留空
    private static List<LexiconEntry> builtinZh(List<LexiconEntry> list) {
        loadZhTable();
        if (zhPaths.isEmpty() && zhWords.isEmpty()) {
            return list;
        }
        List<LexiconEntry> out = new ArrayList<>();
        int filled = 0;
        for (LexiconEntry e : list) {
            if (!e.value().isBlank() || !e.key().startsWith("/")) {
                out.add(e);
                continue;
            }
            String path = e.key().substring(1).toLowerCase(Locale.ROOT);
            String hit = zhPaths.get(path);
            if (hit == null) {
                StringBuilder sb = new StringBuilder();
                for (String seg : path.split(" ")) {
                    String w = zhWords.get(seg);
                    if (w == null) {
                        sb = null;
                        break;
                    }
                    if (sb.length() > 0) {
                        sb.append('·');
                    }
                    sb.append(w);
                }
                hit = sb == null ? "" : sb.toString();
            }
            if (!hit.isBlank()) {
                filled++;
            }
            out.add(new LexiconEntry(e.key(), hit, e.type(), e.nbtSchema(), e.idSegments(), e.detail()));
        }
        if (filled > 0) {
            BetterCommandDisplay.LOGGER.info("[BCD] 内置中文释义填充 {} 条", filled);
        }
        return out;
    }

    // 内容词条应有 key 的集合（小写）：选择器 + 全部注册表 ID。注册表按 ResourceKey 去重，
    // 物品/实体同名 ID 只算一条，与写出文件后 readExisting 的 key 映射保持一致
    private static volatile Set<String> contentKeyCache = null;

    private static synchronized Set<String> contentKeys() {
        Set<String> s = contentKeyCache;
        if (s != null) {
            return s;
        }
        s = new HashSet<>();
        s.addAll(List.of("@s", "@p", "@a", "@e", "@r", "@n"));
        for (var e : net.minecraftforge.registries.ForgeRegistries.ITEMS.getEntries()) {
            s.add(e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getEntries()) {
            s.add(e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.getEntries()) {
            s.add(e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENCHANTMENTS.getEntries()) {
            s.add(e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        contentKeyCache = s;
        return s;
    }

    // 内容词条：选择器 6 条 + 全部已装模组的物品/实体/药水/附魔，
    // value 用注册项 descriptionId 反查语言索引（如 item.minecraft.diamond_sword → 钻石剑）
    private static List<LexiconEntry> collectContentEntries(Map<String, String> langIndex) {
        List<LexiconEntry> list = new ArrayList<>();
        for (String sel : new String[]{"@s", "@p", "@a", "@e", "@r", "@n"}) {
            list.add(new LexiconEntry(sel, "", "selector", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ITEMS.getEntries()) {
            list.add(new LexiconEntry(e.getKey().location().toString(),
                    lang(langIndex, e.getValue().getDescriptionId()), "item", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getEntries()) {
            list.add(new LexiconEntry(e.getKey().location().toString(),
                    lang(langIndex, e.getValue().getDescriptionId()), "entity", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.getEntries()) {
            list.add(new LexiconEntry(e.getKey().location().toString(),
                    lang(langIndex, e.getValue().getDescriptionId()), "effect", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENCHANTMENTS.getEntries()) {
            list.add(new LexiconEntry(e.getKey().location().toString(),
                    lang(langIndex, e.getValue().getDescriptionId()), "enchantment", List.of(), List.of(), ""));
        }
        return list;
    }

    private static String lang(Map<String, String> idx, String descriptionId) {
        String v = idx.get(descriptionId);
        return v == null ? "" : v;
    }

    private static List<LexiconEntry> fillTranslations(List<LexiconEntry> list, Map<String, String> idx) {
        if (idx.isEmpty()) {
            return list;
        }
        List<LexiconEntry> out = new ArrayList<>();
        for (LexiconEntry e : list) {
            String v = e.value().trim();
            if (v.isEmpty()) {
                String cmd = e.key().substring(1);
                String hit = idx.get("commands." + cmd);
                if (hit == null) {
                    hit = idx.get("cmd:" + cmd.toLowerCase(Locale.ROOT));
                }
                if (hit != null && !hit.isBlank()) {
                    out.add(new LexiconEntry(e.key(), hit, e.type(), e.nbtSchema(), e.idSegments(), e.detail()));
                    continue;
                }
            }
            out.add(e);
        }
        return out;
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        try {
            done = false;
            joinedAt = 0;
            session++;
            BcdRuntimeWatcher.reset();
        } catch (Throwable ignored) {
            // 运行时观察器复位是辅助功能，异常不能影响退出流程
        }
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        try {
            done = false;
            joinedAt = 0;
            session++;
        } catch (Throwable ignored) {
            // 模板生成状态复位是辅助功能，异常不能影响进入世界
        }
    }
}
