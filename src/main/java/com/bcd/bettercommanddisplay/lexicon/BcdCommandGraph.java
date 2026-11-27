package com.bcd.bettercommanddisplay.lexicon;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 指令依赖知识图谱（v7.0 §2.2.3）。
// 用一份轻量 JSON 描述「写了 A 之后通常还需要 B」的关系，例如 /give 之前先 /gamemode。
// 搜索命中不足时用图谱补全，避免玩家搜到一条指令却不知道前置条件。
//
// 配置文件：config/bettercommanddisplay/graph.json
// {
//   "links": [
//     { "from": "/give", "to": "/gamemode", "reason": "先切换游戏模式", "weight": 80 }
//   ]
// }
public final class BcdCommandGraph {

    private static final Path FILE = FMLPaths.CONFIGDIR.get()
            .resolve("bettercommanddisplay").resolve("graph.json");
    // from → 关联列表（已按 weight 降序）
    private static volatile Map<String, List<Link>> links = Map.of();

    private BcdCommandGraph() {
    }

    public record Link(String from, String to, String reason, int weight) {
    }

    public static Path file() {
        return FILE;
    }

    // 重新读取图谱；文件不存在时生成一份示例模板，方便玩家照着写
    public static synchronized void reload() {
        try {
            if (!Files.isRegularFile(FILE)) {
                writeTemplate();
                links = Map.of();
                return;
            }
            String text = Files.readString(FILE, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            JsonArray arr = root.has("links") ? root.getAsJsonArray("links") : new JsonArray();
            Map<String, List<Link>> map = new HashMap<>();
            for (JsonElement e : arr) {
                if (!e.isJsonObject()) {
                    continue;
                }
                JsonObject o = e.getAsJsonObject();
                String from = norm(str(o, "from"));
                String to = str(o, "to");
                if (from.isEmpty() || to.isEmpty()) {
                    continue;
                }
                int weight = 50;
                try {
                    if (o.has("weight")) {
                        weight = o.get("weight").getAsInt();
                    }
                } catch (Throwable ignored) {
                    // 权重写错时用默认值
                }
                map.computeIfAbsent(from, k -> new ArrayList<>())
                        .add(new Link(from, to, str(o, "reason"), weight));
            }
            for (List<Link> list : map.values()) {
                list.sort(Comparator.comparingInt(Link::weight).reversed());
            }
            Map<String, List<Link>> frozen = new HashMap<>();
            map.forEach((k, v) -> frozen.put(k, List.copyOf(v)));
            links = Map.copyOf(frozen);
            BetterCommandDisplay.LOGGER.info("[BCD] 指令图谱已加载：{} 条起点", links.size());
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 指令图谱读取失败，按空图谱处理：{}", t.toString());
            links = Map.of();
        }
    }

    // 搜索结果不足 limit 时，用图谱给第一条结果补上关联指令。
    // 只在「结果偏少」时介入，不打乱已有的高置信匹配顺序
    public static List<LexiconEntry> expand(List<LexiconEntry> current, List<LexiconEntry> pool, int limit) {
        if (current == null || current.isEmpty() || pool == null || limit <= 0) {
            return current == null ? List.of() : current;
        }
        Map<String, List<Link>> snapshot = links;
        if (snapshot.isEmpty()) {
            return current;
        }
        List<LexiconEntry> out = new ArrayList<>(current);
        for (LexiconEntry seed : current) {
            if (out.size() >= limit) {
                break;
            }
            List<Link> related = snapshot.get(norm(seed.key()));
            if (related == null) {
                continue;
            }
            for (Link link : related) {
                if (out.size() >= limit) {
                    break;
                }
                String target = norm(link.to());
                if (contains(out, target)) {
                    continue;
                }
                for (LexiconEntry candidate : pool) {
                    if (norm(candidate.key()).equals(target)) {
                        // 不替换原 entry：直接借用目标条目，搜索结果只读
                        out.add(candidate);
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static boolean contains(List<LexiconEntry> list, String key) {
        for (LexiconEntry e : list) {
            if (norm(e.key()).equals(key)) {
                return true;
            }
        }
        return false;
    }

    private static String norm(String key) {
        if (key == null) {
            return "";
        }
        String k = key.trim().toLowerCase(Locale.ROOT);
        return k.startsWith("/") ? k.substring(1) : k;
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    private static void writeTemplate() {
        String template = """
                {
                  "_comment": "指令依赖图谱。from/to 写指令名即可，带不带斜杠都行；weight 越大越靠前。\\n搜索结果不足时，BCD 会用这里的关系补全关联指令。",
                  "links": [
                    { "from": "/give", "to": "/gamemode", "reason": "先切换到创造模式", "weight": 80 },
                    { "from": "/setblock", "to": "/fill", "reason": "批量放置用 fill 更快", "weight": 60 },
                    { "from": "/tp", "to": "/spawnpoint", "reason": "先设置重生点再传送", "weight": 40 }
                  ]
                }
                """;
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, template, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            BetterCommandDisplay.LOGGER.info("[BCD] 已生成指令图谱模板：{}", FILE);
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 指令图谱模板写入失败：{}", t.toString());
        }
    }
}
