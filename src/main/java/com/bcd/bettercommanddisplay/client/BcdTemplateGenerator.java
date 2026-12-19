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
    private static final String MOD_CONTENT_FILE = "mod-content.json";
    private static final String MOD_CONTENT_ID = "modcontent";
    private static final String MOD_CONTENT_NAME = "模组物品/实体";
    private static final String ZH_TABLE_REV = "2";
    private static final String[][] SELECTORS = {
            {"@s", "执行者"}, {"@p", "最近的玩家"}, {"@a", "所有玩家"},
            {"@e", "所有实体"}, {"@r", "随机玩家"}, {"@n", "最近的实体"}
    };
    private static volatile boolean done = false;
    private static volatile boolean generating = false;
    private static volatile long joinedAt = 0;
    private static volatile int session = 0;

    private BcdTemplateGenerator() {
    }

    public static boolean isDone() {
        return done;
    }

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
        if (mc.getOverlay() != null) {
            joinedAt = 0;
            return;
        }
        long now = System.currentTimeMillis();
        if (joinedAt == 0) {
            joinedAt = now;
            return;
        }
        if (now - joinedAt < (BcdPerf.lowEnd() ? 6000 : 2500)) {
            return;
        }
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
                        joinedAt = System.currentTimeMillis();
                    }
                }
            }
        }, "BCD-Template");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static synchronized void generate(Minecraft mc, List<LexiconEntry> collected, String tag) throws Exception {
        Path dir = LexiconManager.lexiconDir();
        Files.createDirectories(dir);
        boolean changed = false;

        Path vanilla = dir.resolve("vanilla.json");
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
        boolean hadGarbage = old.keySet().stream().anyMatch(k -> k.startsWith("resourcekey["));
        if (hadGarbage) {
            int before = old.size();
            old.keySet().removeIf(k -> k.startsWith("resourcekey["));
            BetterCommandDisplay.LOGGER.info("[BCD] 剔除旧版 ResourceKey 垃圾词条 {} 条", before - old.size());
        }

        Map<String, LexiconEntry> carried = new LinkedHashMap<>();
        Map<String, LexiconEntry> carriedContent = new LinkedHashMap<>();
        for (Map.Entry<String, LexiconEntry> en : new ArrayList<>(old.entrySet())) {
            String key = en.getKey();
            if (!isVanillaCmd(key, roots)) {
                carried.put(key, en.getValue());
                old.remove(key);
            } else if (isModdedContentKey(key)) {
                carriedContent.put(key, en.getValue());
                old.remove(key);
            }
        }

        Path zhMark = dir.resolve("vanilla_zh.done");
        String zhMarkText = Files.exists(zhMark) ? Files.readString(zhMark).trim() : "";
        String zhMarkValue = BetterCommandDisplay.VERSION + "/zh" + ZH_TABLE_REV;
        boolean zhFirst = !zhMarkText.equals(zhMarkValue);
        Set<String> cmdKeys = new HashSet<>();
        for (LexiconEntry e : literals) {
            cmdKeys.add(e.key().toLowerCase(Locale.ROOT));
        }
        boolean needCmd = !old.keySet().containsAll(cmdKeys);
        boolean needContent = !old.keySet().containsAll(contentKeys());
        Path modContentFile = dir.resolve(MOD_CONTENT_FILE);
        Map<String, LexiconEntry> oldModContent = readExisting(modContentFile);
        for (Map.Entry<String, LexiconEntry> en : carriedContent.entrySet()) {
            oldModContent.putIfAbsent(en.getKey(), en.getValue());
        }
        boolean needModContent = !oldModContent.keySet().containsAll(modContentKeys());
        Map<String, String>[] langShared = new Map[1];
        java.util.function.Supplier<Map<String, String>> langSupplier = () -> {
            if (langShared[0] == null) {
                langShared[0] = buildLangIndex();
            }
            return langShared[0];
        };
        if (needCmd || needContent || needModContent || zhFirst || migrate || hadGarbage
                || !carried.isEmpty() || !carriedContent.isEmpty()) {
            List<LexiconEntry> fresh = new ArrayList<>(literals);
            List<LexiconEntry> modContent = new ArrayList<>();
            for (LexiconEntry e : collectContentEntries(langSupplier.get())) {
                if (isModdedContentKey(e.key())) {
                    modContent.add(e);
                } else {
                    fresh.add(e);
                }
            }
            List<LexiconEntry> merged = builtinZh(mergeOld(fresh, old, true), langSupplier.get());
            if (hadGarbage || !carried.isEmpty() || !carriedContent.isEmpty() || !unchanged(merged, old)) {
                BetterCommandDisplay.LOGGER.info("[BCD] 原版模板需要更新：指令缺失={} 内容缺失={} 首次释义={} 旧文件迁移={} 垃圾词条={} 迁出非原版={} 迁出模组内容={}",
                        needCmd, needContent, zhFirst, migrate, hadGarbage, carried.size(), carriedContent.size());
                LexiconExporter.writeTo(vanilla, "vanilla", "原版", merged, null);
                changed = true;
                if (!carriedContent.isEmpty()) {
                    notify(mc, "已把 " + carriedContent.size() + " 条模组物品/实体从原版词库迁到模组内容词库");
                }
                notify(mc, "v" + BetterCommandDisplay.VERSION + " 已生成原版词库 " + merged.size()
                        + " 条（指令+内容合并，内置中文释义已填充，已有释义保留）");
            }
            List<LexiconEntry> modMerged = mergeOld(modContent, oldModContent, false);
            if (!carriedContent.isEmpty() || !unchanged(modMerged, oldModContent)) {
                LexiconExporter.writeTo(modContentFile, MOD_CONTENT_ID, MOD_CONTENT_NAME, modMerged, "BCD 自动");
                BetterCommandDisplay.LOGGER.info("[BCD] 模组内容词库已更新：{} 条", modMerged.size());
                changed = true;
            }
            if (zhFirst) {
                try {
                    Files.writeString(zhMark, zhMarkValue);
                } catch (Exception ignored) {
                }
            }
            if (migrate) {
                try {
                    Files.deleteIfExists(extras);
                    changed = true;
                } catch (Exception ignored) {
                }
            }
        }

        if (writeCommandLexicons(dir, tag, modCmds, carried, langSupplier)) {
            changed = true;
        }
        if (!carried.isEmpty()) {
            notify(mc, "已把 " + carried.size() + " 条模组/服务器指令从原版词库迁出（原版只保留原版指令）");
        }
        if (migrateVanillaFromSnapshot(dir.resolve("server-" + tag + ".json"), tag, mc)) {
            changed = true;
        }

        if (changed) {
            LexiconManager.reload();
        }
    }

    private static String currentTag(Minecraft mc) {
        ServerData data = mc.getCurrentServer();
        if (mc.hasSingleplayerServer() || data == null || data.ip == null) {
            return "local";
        }
        return data.ip.replaceAll("[^a-zA-Z0-9.-]", "_").toLowerCase(Locale.ROOT);
    }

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
        List<String> sortedIds = modNames.keySet().stream()
                .sorted((a, b) -> Integer.compare(b.length(), a.length()))
                .toList();
        java.util.function.Function<String, String> findMod = first -> {
            for (String id : sortedIds) {
                if (id.length() < 3) {
                    continue;
                }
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
                if (lang == null) {
                    lang = langSupplier.get();
                }
                list = fillTranslations(list, lang);
            }
            List<LexiconEntry> glossed = composeModGloss(list);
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
            boolean pruned = oldSnap.keySet().removeIf(k -> {
                if (!k.startsWith("/")) {
                    return false;
                }
                String first = k.substring(1).split("[ :]", 2)[0].toLowerCase(Locale.ROOT);
                return findMod.apply(first) != null;
            });
            List<LexiconEntry> merged = mergeOld(filled, oldSnap);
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

    private static boolean isVanillaCmd(String key, Set<String> roots) {
        if (!key.startsWith("/")) {
            return true;
        }
        String first = key.substring(1).split("[ :]", 2)[0].toLowerCase(Locale.ROOT);
        return roots.contains(first);
    }

    private static Map<String, LexiconEntry> purgeVanilla(Map<String, LexiconEntry> entries, Set<String> roots) {
        entries.keySet().removeIf(k -> k.startsWith("/") && isVanillaCmd(k, roots));
        return entries;
    }

    private static volatile Set<String> vanillaRootsCache = null;

    static Set<String> vanillaRoots() {
        loadZhTable();
        Set<String> roots = vanillaRootsCache;
        if (roots == null) {
            roots = new HashSet<>();
            for (String p : zhPaths.keySet()) {
                roots.add(p.split(" ")[0]);
            }
            vanillaRootsCache = roots;
        }
        return roots;
    }

    private static boolean isModdedContentKey(String key) {
        if (key.startsWith("/") || key.startsWith("@") || key.startsWith("minecraft:")) {
            return false;
        }
        int sep = key.indexOf(':');
        if (sep <= 0 || sep == key.length() - 1) {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            if (i == sep) {
                continue;
            }
            char c = key.charAt(i);
            if (!(c >= 'a' && c <= 'z') && !(c >= '0' && c <= '9')
                    && c != '_' && c != '.' && c != '-' && c != '/') {
                return false;
            }
        }
        return true;
    }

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
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(
                        Component.literal("[BCD] " + text).withStyle(ChatFormatting.GOLD), false);
            }
        });
    }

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
                boolean isCmd = key.startsWith("commands.");
                boolean isContent = key.startsWith("item.") || key.startsWith("block.")
                        || key.startsWith("entity.") || key.startsWith("effect.")
                        || key.startsWith("enchantment.")
                        || (key.startsWith("gamerule.") && !key.endsWith(".description"));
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

    private static List<LexiconEntry> mergeOld(List<LexiconEntry> fresh, Map<String, LexiconEntry> old) {
        return mergeOld(fresh, old, false);
    }

    private static List<LexiconEntry> mergeOld(List<LexiconEntry> fresh, Map<String, LexiconEntry> old,
                                               boolean preferFreshOnGloss) {
        List<LexiconEntry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (LexiconEntry e : fresh) {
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

    private static Map<String, String> zhPaths;
    private static Map<String, String> zhWords;
    private static Map<String, String> zhModWords;
    private static Map<String, String> zhContent;
    private static Map<String, String> zhModContent;

    private static synchronized void loadZhTable() {
        if (zhWords != null) {
            return;
        }
        Map<String, String> paths = new HashMap<>();
        Map<String, String> words = new HashMap<>();
        Map<String, String> modWords = new HashMap<>();
        Map<String, String> content = new HashMap<>();
        Map<String, String> modContent = new HashMap<>();
        try (var is = BcdTemplateGenerator.class.getResourceAsStream(
                "/assets/bettercommanddisplay/builtin_content_zh.json")) {
            if (is != null) {
                JsonObject o = JsonParser.parseString(
                        new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                for (var es : o.entrySet()) {
                    if (es.getValue().isJsonPrimitive()) {
                        content.put(es.getKey(), es.getValue().getAsString());
                    }
                }
            }
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 原版内容中文表读取失败：{}", e.toString());
        }
        try (var is = BcdTemplateGenerator.class.getResourceAsStream(
                "/assets/bettercommanddisplay/builtin_mod_content_zh.json")) {
            if (is != null) {
                JsonObject o = JsonParser.parseString(
                        new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                for (var es : o.entrySet()) {
                    if (es.getValue().isJsonPrimitive()) {
                        modContent.put(es.getKey(), es.getValue().getAsString());
                    }
                }
            }
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 模组内容中文表读取失败：{}", e.toString());
        }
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
        zhContent = content;
        zhModContent = modContent;
    }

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

    private static List<LexiconEntry> builtinZh(List<LexiconEntry> list, Map<String, String> langIndex) {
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
            String rawPath = e.key().substring(1);
            String path = rawPath.toLowerCase(Locale.ROOT);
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
            if (hit.isBlank() && path.startsWith("gamerule ")) {
                String rule = rawPath.substring("gamerule ".length());
                String g = langIndex.get("gamerule." + rule);
                if (g == null || g.isBlank()) {
                    g = zhContent.get("gamerule." + rule);
                }
                if (g != null && !g.isBlank()) {
                    hit = g;
                }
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

    private static volatile Set<String> contentKeyCache = null;
    private static volatile Set<String> modContentKeyCache = null;

    private static synchronized void fillContentKeys() {
        if (contentKeyCache != null) {
            return;
        }
        Set<String> vanilla = new HashSet<>();
        Set<String> modded = new HashSet<>();
        vanilla.addAll(List.of("@s", "@p", "@a", "@e", "@r", "@n"));
        for (var e : net.minecraftforge.registries.ForgeRegistries.ITEMS.getEntries()) {
            addContentKey(vanilla, modded, e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getEntries()) {
            addContentKey(vanilla, modded, e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.getEntries()) {
            addContentKey(vanilla, modded, e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENCHANTMENTS.getEntries()) {
            addContentKey(vanilla, modded, e.getKey().location().toString().toLowerCase(Locale.ROOT));
        }
        modContentKeyCache = modded;
        contentKeyCache = vanilla;
    }

    private static void addContentKey(Set<String> vanilla, Set<String> modded, String id) {
        if (isModdedContentKey(id)) {
            modded.add(id);
        } else {
            vanilla.add(id);
        }
    }

    private static Set<String> contentKeys() {
        fillContentKeys();
        return contentKeyCache;
    }

    private static Set<String> modContentKeys() {
        fillContentKeys();
        return modContentKeyCache;
    }

    private static List<LexiconEntry> collectContentEntries(Map<String, String> langIndex) {
        loadZhTable();
        List<LexiconEntry> list = new ArrayList<>();
        for (String[] sel : SELECTORS) {
            list.add(new LexiconEntry(sel[0], sel[1], "selector", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ITEMS.getEntries()) {
            String id = e.getKey().location().toString();
            list.add(new LexiconEntry(id, contentName(langIndex, e.getValue().getDescriptionId(), id),
                    "item", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getEntries()) {
            String id = e.getKey().location().toString();
            list.add(new LexiconEntry(id, contentName(langIndex, e.getValue().getDescriptionId(), id),
                    "entity", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.getEntries()) {
            String id = e.getKey().location().toString();
            list.add(new LexiconEntry(id, contentName(langIndex, e.getValue().getDescriptionId(), id),
                    "effect", List.of(), List.of(), ""));
        }
        for (var e : net.minecraftforge.registries.ForgeRegistries.ENCHANTMENTS.getEntries()) {
            String id = e.getKey().location().toString();
            list.add(new LexiconEntry(id, contentName(langIndex, e.getValue().getDescriptionId(), id),
                    "enchantment", List.of(), List.of(), ""));
        }
        return list;
    }

    private static String contentName(Map<String, String> langIndex, String descriptionId, String id) {
        String v = langIndex.get(descriptionId);
        if (v != null && !v.isBlank()) {
            return v;
        }
        v = zhContent.get(descriptionId);
        if (v != null && !v.isBlank()) {
            return v;
        }
        v = zhModContent.get(id);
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
        }
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        try {
            done = false;
            joinedAt = 0;
            session++;
        } catch (Throwable ignored) {
        }
    }
}
