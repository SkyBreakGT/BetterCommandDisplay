package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BcdMacroExecutor {
    public static final String MACROS_ID = "macros";

    private static final int MAX_WAIT_MS = 60000;
    private static final Map<String, String> VARS = new HashMap<>();
    private static final int MAX_LOOP_STEPS = 5000;
    private static final java.util.concurrent.atomic.AtomicLong GEN = new java.util.concurrent.atomic.AtomicLong();
    private static final Pattern NUM_COND = Pattern.compile(
            "^(health|hp|food|xp|level|air|oxygen)\\s*(>=|<=|>|<|==)\\s*(\\d+(?:\\.\\d+)?)$");
    private static final Pattern ITEM_COND = Pattern.compile(
            "^(item|holding|mainhand|offhand)\\s*:\\s*([a-z0-9_.\\-/:]+)(?:\\s*(>=|<=|>|<|==)\\s*(\\d+))?$");

    private BcdMacroExecutor() {
    }

    public static void clearVars() {
        VARS.clear();
    }

    public static boolean isMacroKey(String key) {
        return key != null && key.startsWith("#");
    }

    public static boolean executeByKey(String key) {
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (e.key().equalsIgnoreCase(key) && "macro".equals(e.type()) && !e.detail().isEmpty()) {
                BetterCommandDisplay.LOGGER.info("[BCD] 执行宏 {}（{} 段）", key, commandCount(e.detail()));
                execute(e.detail());
                return true;
            }
        }
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (e.key().equalsIgnoreCase(key) && !e.detail().isEmpty()) {
                BetterCommandDisplay.LOGGER.info("[BCD] 执行宏 {}（type 缺省，cmd 兜底）", key);
                execute(e.detail());
                return true;
            }
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 宏 {} 未找到可执行内容", key);
        return false;
    }

    public static void execute(String cmd) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || cmd == null || cmd.isBlank()) {
            return;
        }
        List<String> parts = new ArrayList<>();
        for (String part : cmd.split("\\|\\|\\|")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                parts.add(s);
            }
        }
        if (parts.isEmpty()) {
            return;
        }
        Map<Integer, Integer> loopEnds = new HashMap<>();
        Map<Integer, Integer> loopStarts = new HashMap<>();
        ArrayDeque<Integer> openLoops = new ArrayDeque<>();
        for (int i = 0; i < parts.size(); i++) {
            String low = parts.get(i).toLowerCase(Locale.ROOT);
            if (low.startsWith("#loop:")) {
                openLoops.push(i);
            } else if (low.equals("#endloop")) {
                if (!openLoops.isEmpty()) {
                    int start = openLoops.pop();
                    loopEnds.put(start, i);
                    loopStarts.put(i, start);
                }
            }
        }
        step(new Run(mc, mc.player, parts, loopEnds, loopStarts));
    }

    private static final class Run {
        final Minecraft mc;
        final Entity player;
        final List<String> parts;
        final ArrayDeque<boolean[]> frames = new ArrayDeque<>();
        final ArrayDeque<int[]> loops = new ArrayDeque<>();
        final Map<Integer, Integer> loopEnds;
        final Map<Integer, Integer> loopStarts;
        final long gen;
        int index;
        boolean active = true;
        int steps = 0;

        Run(Minecraft mc, Entity player, List<String> parts,
            Map<Integer, Integer> loopEnds, Map<Integer, Integer> loopStarts) {
            this.mc = mc;
            this.player = player;
            this.parts = parts;
            this.loopEnds = loopEnds;
            this.loopStarts = loopStarts;
            this.gen = GEN.get();
        }
    }

    public static void stopAll() {
        GEN.incrementAndGet();
        BetterCommandDisplay.LOGGER.info("[BCD] 已停止所有正在执行的宏");
    }

    private static void step(Run r) {
        while (r.index < r.parts.size()) {
            if (r.gen != GEN.get()) {
                return;
            }
            String raw = r.parts.get(r.index++).trim();
            String low = raw.toLowerCase(Locale.ROOT);

            if (low.startsWith("#loop:")) {
                int startIndex = r.index - 1;
                int end = r.loopEnds.getOrDefault(startIndex, r.parts.size() - 1);
                int n = parseLoopCount(raw);
                if (!r.active || n <= 0) {
                    r.index = end + 1;
                    continue;
                }
                if (++r.steps > MAX_LOOP_STEPS) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 宏循环步数超过上限 {}，已中止", MAX_LOOP_STEPS);
                    return;
                }
                r.loops.push(new int[]{startIndex, end, n});
                continue;
            }
            if (low.equals("#endloop")) {
                int endIndex = r.index - 1;
                if (r.loops.isEmpty()) {
                    continue;
                }
                int[] f = r.loops.peek();
                if (f[1] != endIndex) {
                    continue;
                }
                if (f[2] > 1) {
                    f[2]--;
                    r.index = f[0] + 1;
                    if (++r.steps > MAX_LOOP_STEPS) {
                        BetterCommandDisplay.LOGGER.warn("[BCD] 宏循环步数超过上限 {}，已中止", MAX_LOOP_STEPS);
                        return;
                    }
                } else {
                    r.loops.pop();
                }
                continue;
            }

            if (low.startsWith("#if:")) {
                boolean cond = r.active && evalCondition(r.mc, raw.substring(4).trim());
                r.frames.push(new boolean[]{r.active, cond, false});
                r.active = r.active && cond;
                continue;
            }
            if (low.equals("#else")) {
                if (!r.frames.isEmpty()) {
                    boolean[] f = r.frames.peek();
                    f[2] = true;
                    r.active = f[0] && !f[1];
                }
                continue;
            }
            if (low.equals("#endif")) {
                if (!r.frames.isEmpty()) {
                    r.active = r.frames.pop()[0];
                }
                continue;
            }
            if (isWait(low)) {
                int ms = waitMillis(raw);
                if (ms > 0 && r.active) {
                    if (!alive(r)) {
                        return;
                    }
                    CompletableFuture.delayedExecutor(ms, TimeUnit.MILLISECONDS)
                            .execute(() -> r.mc.execute(() -> step(r)));
                    return;
                }
                continue;
            }
            if (!r.active) {
                continue;
            }
            if (low.startsWith("#set:")) {
                setVar(r, raw.substring(5).trim());
                continue;
            }
            if (low.startsWith("#chat:")) {
                if (!r.active) {
                    continue;
                }
                if (!alive(r)) {
                    return;
                }
                String text = applyVars(raw.substring(6).trim());
                BcdLog.command("宏发送聊天", text);
                r.mc.player.connection.sendChat(text);
                continue;
            }
            if (!alive(r)) {
                return;
            }
            String toSend = applyVars(raw);
            if (toSend.startsWith("/")) {
                BcdLog.command("宏发送指令", toSend);
                r.mc.player.connection.sendCommand(toSend.substring(1));
            } else {
                BcdLog.command("宏发送聊天", toSend);
                r.mc.player.connection.sendChat(toSend);
            }
        }
    }

    private static int parseLoopCount(String raw) {
        int sep = raw.indexOf(':');
        if (sep < 0 || sep + 1 >= raw.length()) {
            return 0;
        }
        try {
            int n = Integer.parseInt(raw.substring(sep + 1).trim());
            return Math.max(0, Math.min(1000, n));
        } catch (NumberFormatException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 宏循环次数无法识别：{}", raw);
            return 0;
        }
    }

    private static void setVar(Run r, String rest) {
        if (rest.isEmpty()) {
            return;
        }
        String name;
        String value;
        int sp = -1;
        for (int i = 0; i < rest.length(); i++) {
            if (Character.isWhitespace(rest.charAt(i))) {
                sp = i;
                break;
            }
        }
        int eq = rest.indexOf('=');
        if (eq > 0 && (sp < 0 || eq < sp)) {
            name = rest.substring(0, eq).trim();
            value = rest.substring(eq + 1).trim();
        } else {
            if (sp <= 0) {
                return;
            }
            name = rest.substring(0, sp).trim();
            value = rest.substring(sp + 1).trim();
        }
        if (name.isEmpty() || value.isEmpty()) {
            return;
        }
        String resolved = applyVars(value);
        if (resolved.startsWith("~") || resolved.startsWith("^")) {
            resolved = resolveRelative(resolved, r.player);
        }
        VARS.put(name, resolved);
        BetterCommandDisplay.LOGGER.info("[BCD] 宏变量 $%s = %s", name, BcdLog.masked(resolved));
    }

    private static String resolveRelative(String value, Entity player) {
        String[] parts = value.trim().split("\\s+");
        double[] base = {player.getX(), player.getY(), player.getZ()};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            String p = parts[i];
            if (i < 3 && p.startsWith("~")) {
                double off = 0;
                String offStr = p.substring(1);
                if (!offStr.isEmpty()) {
                    try {
                        off = Double.parseDouble(offStr);
                    } catch (NumberFormatException ignored) {
                        off = 0;
                    }
                }
                sb.append(fmtCoord(base[i] + off));
            } else {
                sb.append(p);
            }
        }
        return sb.toString();
    }

    private static String fmtCoord(double v) {
        String s = String.format(Locale.ROOT, "%.3f", v);
        while (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.equals("-0") ? "0" : s;
    }

    private static String applyVars(String raw) {
        if (raw == null || VARS.isEmpty() || !raw.contains("$")) {
            return raw;
        }
        List<Map.Entry<String, String>> list = new ArrayList<>(VARS.entrySet());
        list.sort((a, b) -> Integer.compare(b.getKey().length(), a.getKey().length()));
        String out = raw;
        for (Map.Entry<String, String> e : list) {
            out = out.replace("$" + e.getKey(), e.getValue());
        }
        return out;
    }

    private static boolean alive(Run r) {
        return r.mc.player != null && r.mc.player == r.player && r.mc.getConnection() != null;
    }

    private static boolean isWait(String low) {
        return low.startsWith("#wait:") || low.startsWith("#wait ")
                || low.startsWith("#delay:") || low.startsWith("#delay ")
                || low.startsWith("#sleep:") || low.startsWith("#sleep ");
    }

    private static int waitMillis(String raw) {
        int sep = raw.indexOf(':');
        if (sep < 0) {
            sep = raw.indexOf(' ');
        }
        if (sep < 0 || sep + 1 >= raw.length()) {
            return 0;
        }
        String v = raw.substring(sep + 1).trim().toLowerCase(Locale.ROOT);
        double mul = 1;
        if (v.endsWith("ms")) {
            v = v.substring(0, v.length() - 2).trim();
        } else if (v.endsWith("s")) {
            v = v.substring(0, v.length() - 1).trim();
            mul = 1000;
        }
        try {
            long ms = Math.round(Double.parseDouble(v) * mul);
            if (ms <= 0) {
                return 0;
            }
            return (int) Math.min(MAX_WAIT_MS, ms);
        } catch (NumberFormatException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 宏延时无法识别：{}", raw);
            return 0;
        }
    }

    private static boolean evalCondition(Minecraft mc, String expr) {
        Player p = mc.player;
        if (p == null || expr == null || expr.isBlank()) {
            return false;
        }
        String e = expr.trim().toLowerCase(Locale.ROOT);
        boolean neg = false;
        while (e.startsWith("!")) {
            neg = !neg;
            e = e.substring(1).trim();
        }
        return evalRaw(p, e) != neg;
    }

    private static boolean evalRaw(Player p, String e) {
        switch (e) {
            case "sneak", "shift", "sneaking", "潜行", "蹲下" -> {
                return p.isShiftKeyDown();
            }
            case "sprint", "sprinting", "疾跑", "冲刺" -> {
                return p.isSprinting();
            }
            case "flying", "fly", "飞行" -> {
                return p.getAbilities().flying;
            }
            case "ground", "onground", "on_ground", "落地" -> {
                return p.onGround();
            }
            case "water", "inwater", "in_water", "水中" -> {
                return p.isInWater();
            }
            case "lava", "inlava", "in_lava", "岩浆" -> {
                return p.isInLava();
            }
            case "falling", "下落", "掉落" -> {
                return p.fallDistance > 0.0F;
            }
            case "onfire", "burning", "着火" -> {
                return p.isOnFire();
            }
            case "day", "白天" -> {
                return p.level().isDay();
            }
            case "night", "夜晚", "晚上" -> {
                return !p.level().isDay();
            }
            case "rain", "raining", "下雨" -> {
                return p.level().isRaining();
            }
            case "alive", "活着" -> {
                return p.isAlive();
            }
            default -> {
            }
        }

        Matcher num = NUM_COND.matcher(e);
        if (num.matches()) {
            double value = switch (num.group(1)) {
                case "health", "hp" -> p.getHealth();
                case "food" -> p.getFoodData().getFoodLevel();
                case "xp", "level" -> p.experienceLevel;
                default -> p.getAirSupply();
            };
            return cmp(value, num.group(2), Double.parseDouble(num.group(3)));
        }

        if (e.startsWith("dimension:") || e.startsWith("dim:")) {
            String d = e.substring(e.indexOf(':') + 1).trim();
            String want = switch (d) {
                case "overworld", "主世界", "地表" -> "overworld";
                case "nether", "下界", "地狱", "the_nether" -> "the_nether";
                case "end", "末地", "the_end" -> "the_end";
                default -> d;
            };
            return p.level().dimension().location().getPath().equals(want);
        }

        Matcher item = ITEM_COND.matcher(e);
        if (item.matches()) {
            ResourceLocation id = parseId(item.group(2));
            if (id == null) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 宏条件物品 ID 无效：{}", item.group(2));
                return false;
            }
            Item want = BuiltInRegistries.ITEM.get(id);
            int count;
            if ("item".equals(item.group(1))) {
                count = countItem(p, want);
            } else if ("offhand".equals(item.group(1))) {
                ItemStack off = p.getOffhandItem();
                count = off.is(want) ? off.getCount() : 0;
            } else {
                ItemStack main = p.getMainHandItem();
                count = main.is(want) ? main.getCount() : 0;
            }
            String op = item.group(3) == null ? ">=" : item.group(3);
            int need = item.group(4) == null ? 1 : Integer.parseInt(item.group(4));
            return cmp(count, op, need);
        }

        BetterCommandDisplay.LOGGER.warn("[BCD] 宏条件无法识别：{}", e);
        return false;
    }

    private static boolean cmp(double a, String op, double b) {
        return switch (op) {
            case ">" -> a > b;
            case "<" -> a < b;
            case "<=" -> a <= b;
            case "==" -> a == b;
            default -> a >= b;
        };
    }

    private static ResourceLocation parseId(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.indexOf(':') < 0) {
            s = "minecraft:" + s;
        }
        return ResourceLocation.tryParse(s);
    }

    private static int countItem(Player p, Item item) {
        int total = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (st.is(item)) {
                total += st.getCount();
            }
        }
        return total;
    }

    private static int commandCount(String cmd) {
        int n = 0;
        for (String part : cmd.split("\\|\\|\\|")) {
            String s = part.trim();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            n++;
        }
        return n;
    }

    public static boolean bind(String name, String content) {
        return bind(name, content, "宏");
    }

    public static boolean bind(String name, String content, String label) {
        if (name == null || name.isBlank() || content == null || content.isBlank()) {
            return false;
        }
        String key = name.trim().startsWith("#") ? name.trim() : "#" + name.trim();
        BetterCommandDisplay.LOGGER.info("[BCD] 绑定宏 {}：{}", key, BcdLog.masked(content.trim()));
        List<LexiconEntry> old = LexiconManager.files().get(MACROS_ID) != null
                ? LexiconManager.files().get(MACROS_ID).entries() : List.of();
        List<LexiconEntry> entries = new ArrayList<>();
        for (LexiconEntry e : old) {
            if (!e.key().equalsIgnoreCase(key)) {
                entries.add(e);
            }
        }
        entries.add(new LexiconEntry(key, label == null || label.isBlank() ? "宏" : label,
                "macro", List.of(), List.of(), content.trim()));
        entries.sort(java.util.Comparator.comparing(LexiconEntry::key));
        BcdExecutors.runIo(() -> {
            try {
                java.nio.file.Path dir = LexiconManager.lexiconDir();
                Files.createDirectories(dir);
                java.nio.file.Path file = dir.resolve(MACROS_ID + ".json");
                java.nio.file.Path tmp = file.resolveSibling(MACROS_ID + ".json.tmp");
                LexiconExporter.writeTo(tmp, MACROS_ID, "快捷宏", entries, null);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                LexiconManager.reload();
            } catch (IOException e) {
                BetterCommandDisplay.LOGGER.error("[BCD] 绑定宏 {} 写入失败：{}", key, e.toString());
            }
        });
        return true;
    }
}
