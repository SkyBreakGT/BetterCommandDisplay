package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import net.minecraft.client.Minecraft;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class BcdErrorPanel {
    public record ErrorEntry(String time, String title, String translated, String detail) {
    }

    private record Rule(Pattern pattern, String zh, String en) {
        String template() {
            var mc = Minecraft.getInstance();
            boolean isZh = mc != null && mc.getLanguageManager().getSelected().startsWith("zh");
            return isZh ? zh : en;
        }
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String LIVE_TITLE = "实时语法检查";
    private static String lastLiveRaw = null;
    private static String lastChatRaw = null;
    private static long lastChatRawTime = 0;
    private static final ArrayDeque<ErrorEntry> ENTRIES = new ArrayDeque<>();
    private static volatile List<ErrorEntry> SNAPSHOT = List.of();
    private static int unread = 0;

    private static final List<Rule> RULES = List.of(
            new Rule(Pattern.compile("Unknown or incomplete command, see below for error(.*)", Pattern.DOTALL),
                    "指令不完整或不存在，红色标记处就是出错位置。%s",
                    "Incomplete or unknown command. Check the marked part. %s"),
            new Rule(Pattern.compile("Incorrect argument for command([^!]*)!", Pattern.DOTALL),
                    "参数不对：%s（请检查参数个数、顺序或类型）",
                    "Wrong argument: %s (check count, order or type)"),
            new Rule(Pattern.compile("Expected whitespace to end one argument, but found trailing data(.*)", Pattern.DOTALL),
                    "参数之间少了空格，或参数后有多余内容。%s",
                    "Missing space between arguments, or trailing data. %s"),
            new Rule(Pattern.compile("No player was found(.*)", Pattern.DOTALL),
                    "找不到符合条件的玩家，请确认名字拼写或选择器。%s",
                    "No matching player found. Check the name or selector. %s"),
            new Rule(Pattern.compile("Unknown or unregistered (.*)"),
                    "无法识别的标识：%s（该物品/实体/效果名可能写错了）",
                    "Unknown identifier: %s (the item/entity/effect id may be wrong)"),
            new Rule(Pattern.compile("Nothing changed, because (.*)", Pattern.DOTALL),
                    "什么都没有改变，原因：%s",
                    "Nothing changed, because %s"),
            new Rule(Pattern.compile("That name is already taken(.*)", Pattern.DOTALL),
                    "这个名字已经被占用了。%s",
                    "That name is already taken. %s"),
            new Rule(Pattern.compile("Invalid argument(.*)", Pattern.DOTALL),
                    "参数无效：%s",
                    "Invalid argument: %s"),
            new Rule(Pattern.compile("Permission level (\\d+) is required(.*)", Pattern.DOTALL),
                    "需要权限等级 %s 才能执行这条指令。%s",
                    "Permission level %s is required. %s"),
            new Rule(Pattern.compile(".*(not a valid number|must be a number).*", Pattern.CASE_INSENSITIVE),
                    "这里需要一个数字。原文：%s",
                    "A number is required here. Raw: %s"),
            new Rule(Pattern.compile(".*(Cannot|Could not) .*(block|方块).*", Pattern.CASE_INSENSITIVE),
                    "方块操作失败。原文：%s",
                    "Block operation failed. Raw: %s"),
            new Rule(Pattern.compile(".*(未知或未完整的命令|未知或未完成的指令|不完整或不存在).*", Pattern.DOTALL),
                    "指令不完整或不存在，红色标记处就是出错位置。%s",
                    "Incomplete or unknown command. Check the marked part. %s"),
            new Rule(Pattern.compile(".*(命令参数不正确|错误的命令参数|参数不正确|参数错误).*", Pattern.DOTALL),
                    "参数不对：%s（请检查参数个数、顺序或类型）",
                    "Wrong argument: %s (check count, order or type)"),
            new Rule(Pattern.compile(".*(期望以空白|多余的数据|多余数据|额外数据).*", Pattern.DOTALL),
                    "参数之间少了空格，或参数后有多余内容。%s",
                    "Missing space between arguments, or trailing data. %s"),
            new Rule(Pattern.compile(".*(未找到.*玩家|没有任何玩家|找不到.*玩家|没有玩家).*", Pattern.DOTALL),
                    "找不到符合条件的玩家，请确认名字拼写或选择器。%s",
                    "No matching player found. Check the name or selector. %s"),
            new Rule(Pattern.compile(".*权限等级.*", Pattern.DOTALL),
                    "权限等级不足，需要更高权限才能执行这条指令。%s",
                    "Insufficient permission level. %s"),
            new Rule(Pattern.compile(".*(不是有效的数字|应为数字|需要一个数字|必须是数字|不是有效的整数).*", Pattern.DOTALL),
                    "这里需要一个数字。原文：%s",
                    "A number is required here. Raw: %s"),
            new Rule(Pattern.compile(".*<--\\[HERE\\].*", Pattern.DOTALL),
                    "原版指令报错，红色标记处就是出错位置。原文：%s",
                    "Vanilla command error at the marked position. Raw: %s"),
            new Rule(Pattern.compile(".*Exception.*", Pattern.DOTALL),
                    "发生异常。原文：%s",
                    "An exception occurred. Raw: %s"));

    private static final String[] HINTS = {
            "unknown or incomplete", "incorrect argument", "expected whitespace",
            "no player was found", "unknown or unregistered", "nothing changed",
            "already taken", "invalid argument", "permission level",
            "not a valid number", "must be a number", "cannot", "could not",
            "here]", "exception",
            "未知", "不完整", "参数", "找不到", "玩家", "权限", "数字", "整数",
            "无效", "多余", "空白", "异常", "无法识别", "已占用"
    };

    private BcdErrorPanel() {
    }

    public static void installUncaughtHandler() {
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                add("线程 " + thread.getName() + " 出现未捕获异常",
                        "已被 BCD 记录，游戏通常可以继续运行；若反复出现请复制堆栈反馈给模组作者。",
                        stackTraceOf(throwable));
                BetterCommandDisplay.LOGGER.error("[BCD] 捕获未处理异常（已记入报错面板）", throwable);
            } catch (Throwable ignored) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            }
        });
    }

    public static void inspectChatMessage(String raw) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        if (!com.bcd.bettercommanddisplay.config.BcdConfig.ENABLE_ERROR_PANEL.get()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (raw.equals(lastChatRaw) && now - lastChatRawTime < 2000) {
            return;
        }
        lastChatRaw = raw;
        lastChatRawTime = now;
        String lower = raw.toLowerCase(Locale.ROOT);
        boolean maybe = false;
        for (String hint : HINTS) {
            if (lower.contains(hint)) {
                maybe = true;
                break;
            }
        }
        if (!maybe) {
            return;
        }
        for (Rule rule : RULES) {
            var m = rule.pattern().matcher(raw);
            if (m.matches()) {
                String arg = m.groupCount() > 0 ? m.group(1).trim() : m.group(0).trim();
                String translated = rule.template().formatted(arg.isEmpty() ? "" : arg);
                BetterCommandDisplay.LOGGER.info("[BCD] 捕获聊天报错，已翻译：{}", translated);
                add("聊天报错", translated, raw);
                return;
            }
        }
    }

    public static void addLive(String text, String detail) {
        if (!com.bcd.bettercommanddisplay.config.BcdConfig.ENABLE_ERROR_PANEL.get()) {
            return;
        }
        if (text == null || text.isBlank() || text.equals(lastLiveRaw)) {
            return;
        }
        lastLiveRaw = text;
        BetterCommandDisplay.LOGGER.info("[BCD] 实时语法检查：{}", text);
        synchronized (ENTRIES) {
            removeLiveLocked();
            add(LIVE_TITLE, text, detail);
        }
    }

    public static void clearLive() {
        lastLiveRaw = null;
        synchronized (ENTRIES) {
            removeLiveLocked();
            publishLocked();
        }
    }

    private static void removeLiveLocked() {
        int before = ENTRIES.size();
        ENTRIES.removeIf(e -> LIVE_TITLE.equals(e.title()));
        unread = Math.max(0, unread - (before - ENTRIES.size()));
    }

    public static boolean hasLive() {
        return lastLiveRaw != null;
    }

    public static void add(String title, String translated, String detail) {
        if (!com.bcd.bettercommanddisplay.config.BcdConfig.ENABLE_ERROR_PANEL.get()) {
            return;
        }
        synchronized (ENTRIES) {
            ENTRIES.addFirst(new ErrorEntry(LocalTime.now().format(TIME), title, translated, detail));
            publishLocked();
            unread++;
            BetterCommandDisplay.LOGGER.debug("[BCD] 报错条目入列（{}）：{}，当前未读 {}",
                    ENTRIES.size(), title, unread);
        }
        BcdFloatPanels.onNewError();
    }

    public static List<ErrorEntry> entries() {
        return SNAPSHOT;
    }

    private static void publishLocked() {
        SNAPSHOT = List.copyOf(ENTRIES);
    }

    public static int unreadCount() {
        return unread;
    }

    public static void markRead() {
        unread = 0;
    }

    public static void clear() {
        synchronized (ENTRIES) {
            ENTRIES.clear();
            publishLocked();
        }
        unread = 0;
        lastLiveRaw = null;
    }

    private static String stackTraceOf(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
