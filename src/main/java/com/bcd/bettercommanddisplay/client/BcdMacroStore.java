package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class BcdMacroStore {

    public record Step(String command, int delayMs) {
    }

    public record Macro(String name, boolean button, List<Step> steps) {
        public int commandCount() {
            int n = 0;
            for (Step s : steps) {
                if (s.command() != null && !s.command().isBlank()) {
                    n++;
                }
            }
            return n;
        }
    }

    private static final String KIND_BUTTON = "按钮宏";
    private static final String KIND_COMMAND = "指令宏";
    private static final int MAX_STEPS = 256;
    private static final int MAX_DELAY_MS = 60000;

    private BcdMacroStore() {
    }

    public static List<Macro> list() {
        List<Macro> out = new ArrayList<>();
        try {
            var file = LexiconManager.files().get(BcdMacroExecutor.MACROS_ID);
            if (file == null) {
                return out;
            }
            for (LexiconEntry e : file.entries()) {
                if (e.key() == null || e.key().isBlank() || e.detail().isBlank()) {
                    continue;
                }
                out.add(parse(e));
            }
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 读取宏列表失败：{}", t.toString());
        }
        out.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return out;
    }

    public static Macro parse(LexiconEntry e) {
        boolean button = e.value() != null && e.value().contains(KIND_BUTTON);
        List<Step> steps = new ArrayList<>();
        int pending = 0;
        for (String part : e.detail().split("\\|\\|\\|")) {
            String s = part.trim();
            if (s.isEmpty()) {
                continue;
            }
            if (isWait(s)) {
                pending = waitMillis(s);
                continue;
            }
            steps.add(new Step(s, pending));
            pending = 0;
            if (steps.size() >= MAX_STEPS) {
                break;
            }
        }
        return new Macro(e.key(), button, steps);
    }

    public static boolean save(String name, boolean button, List<Step> steps) {
        return save(name, button, steps, null);
    }

    public static boolean save(String name, boolean button, List<Step> steps, String replaceName) {
        if (name == null || name.isBlank() || steps == null || steps.isEmpty()) {
            return false;
        }
        String content = toContent(steps);
        if (content.isEmpty()) {
            return false;
        }
        String key = name.trim().startsWith("#") ? name.trim() : "#" + name.trim();
        String replaceKey = null;
        if (replaceName != null && !replaceName.isBlank()) {
            replaceKey = replaceName.trim().startsWith("#") ? replaceName.trim() : "#" + replaceName.trim();
        }
        if (replaceKey != null && !replaceKey.equalsIgnoreCase(key) && hasKey(key)) {
            return false;
        }
        List<LexiconEntry> entries = new ArrayList<>();
        for (LexiconEntry e : entries()) {
            if (e.key().equalsIgnoreCase(key)) {
                continue;
            }
            if (replaceKey != null && e.key().equalsIgnoreCase(replaceKey)) {
                continue;
            }
            entries.add(e);
        }
        entries.add(new LexiconEntry(key, button ? KIND_BUTTON : KIND_COMMAND, "macro",
                List.of(), List.of(), content));
        write(entries);
        return true;
    }

    public static String toContent(List<Step> steps) {
        StringBuilder sb = new StringBuilder();
        int added = 0;
        for (Step step : steps) {
            if (step == null || step.command() == null || step.command().isBlank()) {
                continue;
            }
            if (added > 0) {
                sb.append(" ||| ");
                int delay = Math.max(0, Math.min(MAX_DELAY_MS, step.delayMs()));
                if (delay > 0) {
                    sb.append("#wait: ").append(delay).append(" ||| ");
                }
            }
            String cmd = step.command().trim();
            if (!cmd.startsWith("/") && !cmd.startsWith("#")) {
                cmd = "/" + cmd;
            }
            sb.append(cmd);
            added++;
        }
        return sb.toString();
    }

    public static boolean delete(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String key = name.trim().startsWith("#") ? name.trim() : "#" + name.trim();
        List<LexiconEntry> old = entries();
        List<LexiconEntry> keep = new ArrayList<>();
        boolean removed = false;
        for (LexiconEntry e : old) {
            if (e.key().equalsIgnoreCase(key)) {
                removed = true;
            } else {
                keep.add(e);
            }
        }
        if (!removed) {
            return false;
        }
        write(keep);
        return true;
    }

    public static boolean rename(String oldName, String newName) {
        if (oldName == null || newName == null || newName.isBlank()) {
            return false;
        }
        String oldKey = oldName.trim().startsWith("#") ? oldName.trim() : "#" + oldName.trim();
        String newKey = newName.trim().startsWith("#") ? newName.trim() : "#" + newName.trim();
        if (oldKey.equalsIgnoreCase(newKey)) {
            return true;
        }
        if (hasKey(newKey)) {
            return false;
        }
        List<LexiconEntry> entries = new ArrayList<>();
        boolean found = false;
        for (LexiconEntry e : entries()) {
            if (e.key().equalsIgnoreCase(oldKey)) {
                entries.add(new LexiconEntry(newKey, e.value(), "macro", e.nbtSchema(), e.idSegments(), e.detail()));
                found = true;
            } else {
                entries.add(e);
            }
        }
        if (!found) {
            return false;
        }
        write(entries);
        return true;
    }

    private static List<LexiconEntry> entries() {
        var file = LexiconManager.files().get(BcdMacroExecutor.MACROS_ID);
        return file == null ? new ArrayList<>() : new ArrayList<>(file.entries());
    }

    public static boolean hasKey(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        for (LexiconEntry e : entries()) {
            if (e.key().equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    private static void write(List<LexiconEntry> entries) {
        entries.sort(java.util.Comparator.comparing(LexiconEntry::key));
        BcdExecutors.runIo(() -> {
            try {
                Path dir = LexiconManager.lexiconDir();
                Files.createDirectories(dir);
                Path file = dir.resolve(BcdMacroExecutor.MACROS_ID + ".json");
                Path tmp = file.resolveSibling(BcdMacroExecutor.MACROS_ID + ".json.tmp");
                LexiconExporter.writeTo(tmp, BcdMacroExecutor.MACROS_ID, "快捷宏", entries, null);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                LexiconManager.reload();
            } catch (IOException e) {
                BetterCommandDisplay.LOGGER.error("[BCD] 写入宏文件失败：{}", e.toString());
            }
        });
    }

    public static String displayName(String key) {
        if (key == null || key.isBlank()) {
            return "";
        }
        return key.startsWith("#") ? key.substring(1) : key;
    }

    public static boolean isWait(String s) {
        String low = s.toLowerCase(Locale.ROOT);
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
            return (int) Math.max(0, Math.min(MAX_DELAY_MS, ms));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
