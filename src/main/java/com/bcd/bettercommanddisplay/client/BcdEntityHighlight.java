package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

// 筛选器实体高亮：聊天框里输入 @e/@a/@p/@r/@s、type=、name=、玩家名、
// 实体名（含中文名）或掉落物名时，给世界里被这些选择器命中的实体套上原版发光轮廓
// （光灵箭同款效果）。纯客户端判定与渲染，不发送任何数据。
//
// 性能约束：shouldGlow 每帧对每个实体调用，必须 O(1)。所有解析只在输入变化时做一次，
// @p/@r 的目标每个客户端 tick 计算一次并缓存，逐帧只做集合查表与字符串比较。
public final class BcdEntityHighlight {
    private static volatile Plan plan = Plan.EMPTY;
    private static volatile boolean on = false;

    // 上次解析过的输入：没变就不重复解析
    private static String lastInput = null;
    private static boolean lastChatOpen = false;

    // @p / @r 的当前目标：tick 里更新，shouldGlow 只读引用
    private static volatile Player nearestPlayer;
    private static volatile Player randomPlayer;
    private static long lastRandomAt;

    // 实体类型 ID 反查表（完整 ID 与 path）
    private static Map<String, EntityType<?>> typeLookup;
    // 实体本地化名 → 类型（含中英文名，构建一次后复用）
    private static Map<String, EntityType<?>> typeNameLookup;

    private BcdEntityHighlight() {
    }

    // ── 解析结果 ──
    private static final class Plan {
        static final Plan EMPTY = new Plan();
        boolean allEntities;   // @e
        boolean allPlayers;    // @a
        boolean self;          // @s
        boolean nearest;       // @p
        boolean random;        // @r
        // 显式 type= 集合；为空表示不限类型
        final Set<EntityType<?>> types = new HashSet<>();
        final Set<EntityType<?>> excluded = new HashSet<>();
        // name= 子串（小写）
        final List<String> nameParts = new ArrayList<>();
        // 裸词（玩家名/实体名/物品名，小写）
        final Set<String> tokens = new LinkedHashSet<>();
        // nbt 里的 Item.id
        final Set<String> nbtItemIds = new HashSet<>();

        boolean empty() {
            return !allEntities && !allPlayers && !self && !nearest && !random
                    && types.isEmpty() && excluded.isEmpty() && nameParts.isEmpty()
                    && tokens.isEmpty() && nbtItemIds.isEmpty();
        }

        // 只写了反向条件（@e[type=!zombie]）：命中"除排除项外的所有实体"
        boolean onlyExclusions() {
            return !excluded.isEmpty() && !allEntities && !allPlayers && !self && !nearest
                    && !random && types.isEmpty() && nameParts.isEmpty()
                    && tokens.isEmpty() && nbtItemIds.isEmpty();
        }
    }

    // 客户端 tick 调用：只在聊天界面里输入以 / 开头的指令时解析并点亮
    public static void tick() {
        try {
            updateTargets();
        } catch (Throwable ignored) {
            nearestPlayer = null;
            randomPlayer = null;
        }
        String input = "";
        boolean chatOpen = false;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen instanceof ChatScreen chat) {
                EditBox box = ((ChatScreenAccessor) chat).bcd$input();
                if (box != null) {
                    input = box.getValue();
                    chatOpen = true;
                }
            }
        } catch (Throwable ignored) {
            // 其它模组改写了聊天界面导致取不到输入框：直接当作没有高亮
        }
        if (input.equals(lastInput) && chatOpen == lastChatOpen) {
            return;
        }
        lastInput = input;
        lastChatOpen = chatOpen;
        if (!chatOpen || !input.trim().startsWith("/")) {
            set(Plan.EMPTY);
            return;
        }
        boolean enabled;
        try {
            enabled = BcdConfig.ENTITY_HIGHLIGHT.get();
        } catch (Throwable t) {
            enabled = false;
        }
        if (!enabled) {
            set(Plan.EMPTY);
            return;
        }
        set(parse(input));
    }

    // 逐帧被 Entity.isCurrentlyGlowing 调用
    public static boolean shouldGlow(Entity entity) {
        if (!on || entity == null) {
            return false;
        }
        Plan p = plan;
        if (p.empty()) {
            return false;
        }
        // 排除优先：type=!zombie 这类反向选择器先判掉
        if (!p.excluded.isEmpty() && p.excluded.contains(entity.getType())) {
            return false;
        }
        if (p.allEntities || p.onlyExclusions()) {
            return true;
        }
        if (p.allPlayers && entity instanceof Player) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        if (p.self && entity == mc.player) {
            return true;
        }
        if (p.nearest && entity == nearestPlayer) {
            return true;
        }
        if (p.random && entity == randomPlayer) {
            return true;
        }
        boolean typeHit = !p.types.isEmpty() && p.types.contains(entity.getType());
        if (typeHit) {
            return true;
        }
        // name=：只比对自定义名（与原版 name 参数语义一致），避免逐帧拼显示名
        if (!p.nameParts.isEmpty() && entity.hasCustomName() && entity.getCustomName() != null) {
            String custom = entity.getCustomName().getString().toLowerCase(Locale.ROOT);
            for (String part : p.nameParts) {
                if (custom.contains(part)) {
                    return true;
                }
            }
        }
        // 裸词：玩家名、实体 ID/path、掉落物 ID/名称
        if (!p.tokens.isEmpty()) {
            if (entity instanceof Player player) {
                String name = player.getGameProfile().getName();
                if (name != null && p.tokens.contains(name.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
            ResourceLocation id = EntityType.getKey(entity.getType());
            if (id != null
                    && (p.tokens.contains(id.toString().toLowerCase(Locale.ROOT))
                    || p.tokens.contains(id.getPath().toLowerCase(Locale.ROOT)))) {
                return true;
            }
            if (entity instanceof ItemEntity itemEntity) {
                String itemId = BuiltInRegistries.ITEM.getKey(itemEntity.getItem().getItem()).toString();
                if (p.tokens.contains(itemId.toLowerCase(Locale.ROOT))
                        || p.tokens.contains(itemId.substring(itemId.indexOf(':') + 1).toLowerCase(Locale.ROOT))) {
                    return true;
                }
                String itemName = itemEntity.getItem().getHoverName().getString();
                if (itemName != null && p.tokens.contains(itemName.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        }
        // nbt 掉落物：@e[nbt={Item:{id:"minecraft:diamond"}}]
        if (!p.nbtItemIds.isEmpty() && entity instanceof ItemEntity itemEntity) {
            String itemId = BuiltInRegistries.ITEM.getKey(itemEntity.getItem().getItem()).toString();
            return p.nbtItemIds.contains(itemId.toLowerCase(Locale.ROOT));
        }
        return false;
    }

    public static void clear() {
        lastInput = null;
        lastChatOpen = false;
        nearestPlayer = null;
        randomPlayer = null;
        set(Plan.EMPTY);
    }

    private static void set(Plan p) {
        plan = p == null ? Plan.EMPTY : p;
        on = !plan.empty();
    }

    // ── @p / @r 目标缓存：每 tick 一次，避免逐实体 O(n²) 找最近玩家 ──
    private static void updateTargets() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            nearestPlayer = null;
            randomPlayer = null;
            return;
        }
        List<Player> players = new ArrayList<>(level.players());
        if (players.isEmpty()) {
            nearestPlayer = null;
            randomPlayer = null;
            return;
        }
        Player near = null;
        double best = Double.MAX_VALUE;
        for (Player p : players) {
            double d = p.distanceToSqr(mc.player);
            if (d < best) {
                best = d;
                near = p;
            }
        }
        nearestPlayer = near;
        long now = net.minecraft.Util.getMillis();
        // @r 每次执行随机；视觉上每 2 秒换一个，避免高亮目标每帧乱跳
        if (now - lastRandomAt > 2000 || randomPlayer == null || randomPlayer.level() != level) {
            lastRandomAt = now;
            int idx = (int) ((now / 2000) % players.size());
            randomPlayer = players.get(Math.max(0, Math.min(players.size() - 1, idx)));
        }
    }

    // ── 输入解析 ──

    private static Plan parse(String input) {
        Plan p = new Plan();
        String s = input;
        // 选择器：@e / @a / @p / @r / @s，可带 [参数]
        int i = 0;
        while (i < s.length()) {
            int at = s.indexOf('@', i);
            if (at < 0 || at + 1 >= s.length()) {
                break;
            }
            char kind = Character.toLowerCase(s.charAt(at + 1));
            i = at + 2;
            if (kind != 'e' && kind != 'a' && kind != 'p' && kind != 'r' && kind != 's') {
                continue;
            }
            String args = "";
            if (i < s.length() && s.charAt(i) == '[') {
                int depth = 0;
                int start = i + 1;
                int j = i;
                while (j < s.length()) {
                    char c = s.charAt(j);
                    if (c == '[') {
                        depth++;
                    } else if (c == ']') {
                        depth--;
                        if (depth == 0) {
                            break;
                        }
                    }
                    j++;
                }
                args = s.substring(start, Math.min(j, s.length()));
                i = Math.min(j + 1, s.length());
            }
            if (!args.isEmpty()) {
                parseArgs(p, args);
            }
            // 带 type=/name=/nbt= 过滤的选择器只点亮命中的实体，
            // 不能把 @e[type=zombie] 当成"所有实体"
            boolean filtered = args.contains("type=") || args.contains("name=")
                    || args.contains("Item:");
            switch (kind) {
                case 'e' -> {
                    if (!filtered) {
                        p.allEntities = true;
                    }
                }
                case 'a' -> {
                    if (!filtered) {
                        p.allPlayers = true;
                    }
                }
                case 'p' -> p.nearest = true;
                case 'r' -> p.random = true;
                case 's' -> p.self = true;
                default -> {
                }
            }
        }
        // 裸词：玩家名 / 实体名 / 掉落物名（"steve"、"僵尸"、"钻石"）
        for (String token : tokenize(s)) {
            p.tokens.add(token);
        }
        // 词元反查：能对上实体类型的并入 types，能对上物品的记录在 tokens（掉落物判定用）
        if (!p.tokens.isEmpty()) {
            resolveTokens(p);
        }
        return p;
    }

    private static void parseArgs(Plan p, String args) {
        // type=zombie / type=!zombie / type=minecraft:zombie
        for (String raw : args.split(",")) {
            String a = raw.trim();
            String low = a.toLowerCase(Locale.ROOT);
            if (low.startsWith("type=")) {
                String v = a.substring(5).trim();
                boolean neg = v.startsWith("!");
                if (neg) {
                    v = v.substring(1).trim();
                }
                for (EntityType<?> t : resolveType(v)) {
                    if (neg) {
                        p.excluded.add(t);
                    } else {
                        p.types.add(t);
                    }
                }
            } else if (low.startsWith("name=")) {
                String v = a.substring(5).trim();
                // 去掉引号，支持 "Steve" 与 Steve 两种写法
                if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"")
                        || v.startsWith("'") && v.endsWith("'"))) {
                    v = v.substring(1, v.length() - 1);
                }
                if (!v.isEmpty() && !v.startsWith("!")) {
                    p.nameParts.add(v.toLowerCase(Locale.ROOT));
                }
            }
        }
        // NBT 掉落物：Item:{id:"minecraft:diamond"}
        int idx = args.indexOf("Item:{");
        if (idx >= 0) {
            int idIdx = args.indexOf("id:", idx);
            if (idIdx > 0) {
                int q1 = args.indexOf('"', idIdx);
                int q2 = q1 >= 0 ? args.indexOf('"', q1 + 1) : -1;
                if (q1 > 0 && q2 > q1) {
                    p.nbtItemIds.add(args.substring(q1 + 1, q2).trim().toLowerCase(Locale.ROOT));
                }
            }
        }
    }

    // 把输入切成候选词元：按空白与指令分隔符切，丢掉落点/坐标/参数/选择器
    private static List<String> tokenize(String input) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            // 选择器方括号里的内容整体跳过：type=zombie、type=!zombie 不能进裸词表
            if (c == '[') {
                depth++;
                addToken(out, sb);
                continue;
            }
            if (c == ']') {
                depth = Math.max(0, depth - 1);
                continue;
            }
            if (depth > 0) {
                continue;
            }
            boolean sep = Character.isWhitespace(c) || c == ',' || c == '{' || c == '}'
                    || c == '=' || c == ';';
            if (sep) {
                addToken(out, sb);
            } else {
                sb.append(c);
            }
            if (out.size() >= 24) {
                break;
            }
        }
        addToken(out, sb);
        return out;
    }

    // 选择器参数关键字不参与裸词匹配
    private static final Set<String> KEYWORDS = Set.of(
            "type", "name", "nbt", "limit", "sort", "distance", "x", "y", "z",
            "dx", "dy", "dz", "scores", "tag", "team", "level", "gamemode",
            "advancements", "predicate", "rotations", "anchor", "target", "nearest");

    private static void addToken(List<String> out, StringBuilder sb) {
        if (sb.length() == 0) {
            return;
        }
        String t = sb.toString().trim();
        sb.setLength(0);
        if (t.length() < 2 || t.length() > 48) {
            return;
        }
        // 跳过指令路径、坐标、相对坐标、数字、选择器、占位符
        if (t.startsWith("/") || t.startsWith("@") || t.startsWith("~") || t.startsWith("^")
                || t.startsWith("#") || t.startsWith("<") || t.startsWith("$")
                || t.startsWith("-") || t.startsWith("!")) {
            return;
        }
        boolean digits = true;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (!Character.isDigit(c) && c != '.' && c != '-' && c != 'e' && c != 'E') {
                digits = false;
                break;
            }
        }
        if (digits) {
            return;
        }
        String low = t.toLowerCase(Locale.ROOT);
        if (KEYWORDS.contains(low)) {
            return;
        }
        if (!out.contains(low)) {
            out.add(low);
        }
    }

    // 词元解析：ID/名称 → 实体类型；对不上的保留给玩家名与物品名判定
    private static void resolveTokens(Plan p) {
        Map<String, EntityType<?>> byId = typeLookup();
        Map<String, EntityType<?>> byName = typeNameLookup();
        for (String token : new ArrayList<>(p.tokens)) {
            EntityType<?> type = byId.get(token);
            if (type == null) {
                type = byName.get(token);
            }
            if (type != null) {
                p.types.add(type);
                // 命中实体类型的词元不再当玩家名/物品名，避免 "僵尸" 同时要求物品
                p.tokens.remove(token);
            }
        }
    }

    // 解析单个 type= 值：支持完整 ID、path、本地化名
    private static List<EntityType<?>> resolveType(String raw) {
        List<EntityType<?>> out = new ArrayList<>();
        String id = raw.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty() || id.startsWith("#")) {
            return out;
        }
        Map<String, EntityType<?>> byId = typeLookup();
        EntityType<?> type = byId.get(id);
        if (type == null && id.indexOf(':') < 0) {
            type = byId.get("minecraft:" + id);
        }
        if (type == null) {
            type = typeNameLookup().get(id);
        }
        if (type != null) {
            out.add(type);
        }
        return out;
    }

    private static Map<String, EntityType<?>> typeLookup() {
        Map<String, EntityType<?>> map = typeLookup;
        if (map != null) {
            return map;
        }
        map = new HashMap<>();
        try {
            for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
                EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(id);
                if (type == null) {
                    continue;
                }
                map.put(id.toString().toLowerCase(Locale.ROOT), type);
                map.put(id.getPath().toLowerCase(Locale.ROOT), type);
            }
        } catch (Throwable ignored) {
            // 注册表异常时保持空表，高亮自动失效而不是崩溃
        }
        typeLookup = map;
        return map;
    }

    // 实体本地化名：中文/英文客户端下都能用"僵尸"/"Zombie"高亮。
    // 只在首次遇到未知词元时构建一次，之后全部查表
    private static Map<String, EntityType<?>> typeNameLookup() {
        Map<String, EntityType<?>> map = typeNameLookup;
        if (map != null) {
            return map;
        }
        map = new HashMap<>();
        try {
            for (ResourceLocation id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
                EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(id);
                if (type == null) {
                    continue;
                }
                String name = type.getDescription().getString();
                if (name != null && !name.isBlank()) {
                    map.putIfAbsent(name.trim().toLowerCase(Locale.ROOT), type);
                }
            }
        } catch (Throwable ignored) {
            // 本地化读取失败时只按 ID 匹配
        }
        typeNameLookup = map;
        return map;
    }

}
