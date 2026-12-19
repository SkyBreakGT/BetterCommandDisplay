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

public final class BcdEntityHighlight {
    private static volatile Plan plan = Plan.EMPTY;
    private static volatile boolean on = false;

    private static String lastInput = null;
    private static boolean lastChatOpen = false;

    private static volatile Player nearestPlayer;
    private static volatile Player randomPlayer;
    private static long lastRandomAt;

    private static Map<String, EntityType<?>> typeLookup;
    private static Map<String, EntityType<?>> typeNameLookup;

    private BcdEntityHighlight() {
    }

    private static final class Plan {
        static final Plan EMPTY = new Plan();
        boolean allEntities;
        boolean allPlayers;
        boolean self;
        boolean nearest;
        boolean random;
        final Set<EntityType<?>> types = new HashSet<>();
        final Set<EntityType<?>> excluded = new HashSet<>();
        final List<String> nameParts = new ArrayList<>();
        final Set<String> tokens = new LinkedHashSet<>();
        final Set<String> nbtItemIds = new HashSet<>();

        boolean empty() {
            return !allEntities && !allPlayers && !self && !nearest && !random
                    && types.isEmpty() && excluded.isEmpty() && nameParts.isEmpty()
                    && tokens.isEmpty() && nbtItemIds.isEmpty();
        }

        boolean onlyExclusions() {
            return !excluded.isEmpty() && !allEntities && !allPlayers && !self && !nearest
                    && !random && types.isEmpty() && nameParts.isEmpty()
                    && tokens.isEmpty() && nbtItemIds.isEmpty();
        }
    }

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

    public static boolean shouldGlow(Entity entity) {
        if (!on || entity == null) {
            return false;
        }
        Plan p = plan;
        if (p.empty()) {
            return false;
        }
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
        if (!p.nameParts.isEmpty() && entity.hasCustomName() && entity.getCustomName() != null) {
            String custom = entity.getCustomName().getString().toLowerCase(Locale.ROOT);
            for (String part : p.nameParts) {
                if (custom.contains(part)) {
                    return true;
                }
            }
        }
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
        if (now - lastRandomAt > 2000 || randomPlayer == null || randomPlayer.level() != level) {
            lastRandomAt = now;
            int idx = (int) ((now / 2000) % players.size());
            randomPlayer = players.get(Math.max(0, Math.min(players.size() - 1, idx)));
        }
    }

    private static Plan parse(String input) {
        Plan p = new Plan();
        String s = input;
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
        for (String token : tokenize(s)) {
            p.tokens.add(token);
        }
        if (!p.tokens.isEmpty()) {
            resolveTokens(p);
        }
        return p;
    }

    private static void parseArgs(Plan p, String args) {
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
                if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"")
                        || v.startsWith("'") && v.endsWith("'"))) {
                    v = v.substring(1, v.length() - 1);
                }
                if (!v.isEmpty() && !v.startsWith("!")) {
                    p.nameParts.add(v.toLowerCase(Locale.ROOT));
                }
            }
        }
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

    private static List<String> tokenize(String input) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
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
                p.tokens.remove(token);
            }
        }
    }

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
        }
        typeLookup = map;
        return map;
    }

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
        }
        typeNameLookup = map;
        return map;
    }

}
