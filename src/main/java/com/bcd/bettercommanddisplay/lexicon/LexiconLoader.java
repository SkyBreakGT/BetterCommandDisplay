package com.bcd.bettercommanddisplay.lexicon;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class LexiconLoader {

    public record LexiconFile(String modId, String cname, String author, String version,
                              String style, String gameVersion, String modVersion, List<LexiconEntry> entries) {
    }

    private LexiconLoader() {
    }

    private static final long MAX_FILE_BYTES = 32L * 1024 * 1024;

    public static LexiconFile load(Path path) throws IOException {
        if (Files.size(path) > MAX_FILE_BYTES) {
            throw new IOException("词库文件超过 " + (MAX_FILE_BYTES / 1024 / 1024) + " MiB，已拒绝加载");
        }
        String text = Files.readString(path, StandardCharsets.UTF_8);
        return parseFile(text, path.getFileName().toString());
    }

    public static String safeId(String raw, String fallback) {
        String s = raw == null ? "" : raw.trim();
        StringBuilder sb = new StringBuilder(Math.min(s.length(), 64));
        for (int i = 0; i < s.length() && sb.length() < 64; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.';
            sb.append(ok ? c : '_');
        }
        String out = sb.toString();
        if (out.isEmpty() || out.chars().allMatch(c -> c == '.')) {
            out = fallback == null ? "" : fallback.trim();
        }
        return out;
    }

    public static LexiconFile parseFile(String text, String fileName) throws IOException {
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        String modId = fileName.endsWith(".json") ? fileName.substring(0, fileName.length() - 5) : fileName;
        final String defaultId = safeId(modId, "lexicon");
        String cname = modId;
        String author = "";
        String version = "";
        String style = "";
        String gameVersion = "";
        String modVersion = "";
        String requireVersion = "";
        List<String> disabledPrefixes = new ArrayList<>();
        StringBuilder body = new StringBuilder();

        try (BufferedReader br = new BufferedReader(new StringReader(text))) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (t.startsWith("#mod_id:")) {
                    modId = value(t);
                } else if (t.startsWith("#mod_cname:")) {
                    cname = value(t);
                } else if (t.startsWith("#author:")) {
                    author = value(t);
                } else if (t.startsWith("#game_version:")) {
                    gameVersion = value(t);
                } else if (t.startsWith("#mod_version:")) {
                    modVersion = value(t);
                } else if (t.startsWith("#style:")) {
                    style = value(t);
                } else if (t.startsWith("#require-version:")) {
                    requireVersion = value(t);
                } else if (t.startsWith("#disable-plugins:")) {
                    for (String part : value(t).split("[,;\\s]+")) {
                        if (!part.isBlank()) {
                            disabledPrefixes.add(part);
                        }
                    }
                } else if (t.startsWith("#version:")) {
                    version = value(t);
                    if (modVersion.isEmpty()) {
                        modVersion = version;
                    }
                } else if (t.isEmpty() || t.startsWith("#")) {
                    continue;
                } else {
                    body.append(line).append('\n');
                }
            }
        }

        modId = safeId(modId, defaultId);

        List<LexiconEntry> entries = parse(body.toString(), fileName);
        if (!requireVersion.isEmpty()
                && !meetsVersion(requireVersion, BetterCommandDisplay.VERSION)) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 要求版本 {}，当前 {}，已拒绝加载",
                    fileName, requireVersion, BetterCommandDisplay.VERSION);
            entries = List.of();
        }
        if (!disabledPrefixes.isEmpty() && !entries.isEmpty()) {
            List<LexiconEntry> filtered = new ArrayList<>(entries.size());
            int removed = 0;
            for (LexiconEntry e : entries) {
                if (isDisabledKey(e.key(), disabledPrefixes)) {
                    removed++;
                    continue;
                }
                filtered.add(e);
            }
            if (removed > 0) {
                BetterCommandDisplay.LOGGER.info("[BCD] 词库 {} 按 #disable-plugins 剔除 {} 条危险词条",
                        fileName, removed);
                entries = List.copyOf(filtered);
            }
        }
        return new LexiconFile(modId, cname, author, version, style, gameVersion, modVersion, entries);
    }

    private static boolean isDisabledKey(String key, List<String> prefixes) {
        if (key == null) {
            return false;
        }
        String k = stripSlash(key.trim().toLowerCase(java.util.Locale.ROOT));
        for (String raw : prefixes) {
            String p = stripSlash(raw.trim().toLowerCase(java.util.Locale.ROOT));
            if (p.isEmpty() || !k.startsWith(p)) {
                continue;
            }
            if (k.length() == p.length() || k.charAt(p.length()) == ' ' || k.charAt(p.length()) == '/') {
                return true;
            }
        }
        return false;
    }

    private static String stripSlash(String s) {
        return s.startsWith("/") ? s.substring(1) : s;
    }

    private static boolean meetsVersion(String require, String current) {
        String s = require == null ? "" : require.trim();
        if (s.isEmpty()) {
            return true;
        }
        String op = ">=";
        for (String p : new String[]{">=", "<=", "==", ">", "<", "="}) {
            if (s.startsWith(p)) {
                op = p;
                s = s.substring(p.length()).trim();
                break;
            }
        }
        int[] a = versionParts(s);
        int[] b = versionParts(current);
        if (a == null || b == null) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 无法解析版本声明 '{}'（当前 {}），按放行处理",
                    require, current);
            return true;
        }
        int cmp = compareParts(a, b);
        return switch (op) {
            case ">" -> cmp > 0;
            case "<=" -> cmp <= 0;
            case "<" -> cmp < 0;
            case "==", "=" -> cmp == 0;
            default -> cmp >= 0;
        };
    }

    private static int[] versionParts(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        String[] seg = v.trim().split("\\.");
        int[] out = new int[4];
        for (int i = 0; i < out.length && i < seg.length; i++) {
            String digits = seg[i].replaceAll("[^0-9].*$", "");
            if (digits.isEmpty()) {
                break;
            }
            try {
                out[i] = Integer.parseInt(digits);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return out;
    }

    private static int compareParts(int[] a, int[] b) {
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return Integer.compare(a[i], b[i]);
            }
        }
        return 0;
    }

    private static final int MAX_ENTRIES = 512;
    private static final long MAX_BYTES = 32L * 1024 * 1024;

    public static List<LexiconFile> loadZip(Path zip) {
        return loadZip(zip, 0);
    }

    private static List<LexiconFile> loadZip(Path zip, int depth) {
        List<LexiconFile> out = new ArrayList<>();
        long total = 0;
        int count = 0;
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                if (++count > MAX_ENTRIES) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] zip 词库 {} 条目过多，已截断", zip.getFileName());
                    break;
                }
                String name = e.getName();
                String lower = name.toLowerCase(java.util.Locale.ROOT);
                if (lower.startsWith("__macosx") || lower.startsWith("._")
                        || lower.contains("/._") || lower.endsWith(".ds_store")) {
                    continue;
                }
                try {
                    if (lower.endsWith(".zip")) {
                        if (depth >= 1) {
                            continue;
                        }
                        byte[] data = readBounded(zis, MAX_BYTES - total);
                        total += data.length;
                        Path tmp = Files.createTempFile("bcd-zip-", ".zip");
                        try {
                            Files.write(tmp, data);
                            out.addAll(loadZip(tmp, depth + 1));
                        } finally {
                            Files.deleteIfExists(tmp);
                        }
                        continue;
                    }
                    boolean json = lower.endsWith(".json");
                    boolean txt = lower.endsWith(".txt");
                    if (!json && !txt) {
                        continue;
                    }
                    byte[] data = readBounded(zis, MAX_BYTES - total);
                    total += data.length;
                    String text = new String(data, StandardCharsets.UTF_8);
                    if (txt && !text.contains("#mod_id") && !text.contains("\"key\"")) {
                        continue;
                    }
                    String base = basename(name);
                    if (txt) {
                        base = base.substring(0, base.length() - 4) + ".json";
                    }
                    LexiconFile f = parseFile(text, base);
                    if (f.entries().isEmpty()) {
                        BetterCommandDisplay.LOGGER.info("[BCD] zip 内 {} 没有可用条目，已跳过", name);
                        continue;
                    }
                    out.add(f);
                } catch (Exception ex) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] zip 内词库 {} 读取失败：{}", e.getName(), ex.toString());
                }
            }
        } catch (IOException ex) {
            BetterCommandDisplay.LOGGER.warn("[BCD] zip 词库包 {} 打开失败：{}", zip.getFileName(), ex.toString());
        }
        return out;
    }

    private static byte[] readBounded(InputStream in, long remaining) throws IOException {
        if (remaining <= 0) {
            throw new IOException("压缩包解压总量超限");
        }
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long read = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            read += n;
            if (read > remaining) {
                throw new IOException("压缩包解压总量超限");
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String basename(String name) {
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return slash >= 0 ? name.substring(slash + 1) : name;
    }

    private static String value(String trimmed) {
        int i = trimmed.indexOf(':');
        return i < 0 ? "" : trimmed.substring(i + 1).trim();
    }

    private static List<LexiconEntry> parse(String json, String displayName) {
        List<LexiconEntry> out = new ArrayList<>();
        try {
            JsonReader r = new JsonReader(new StringReader(json));
            r.setLenient(true);
            r.beginArray();
            while (r.hasNext()) {
                JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
                if (o.has("key")) {
                    String key = o.get("key").getAsString();
                    if (key.regionMatches(true, 0, "ResourceKey[", 0, 12)) {
                        continue;
                    }
                    out.add(new LexiconEntry(
                            key,
                            o.has("value") ? o.get("value").getAsString() : "",
                            o.has("type") ? o.get("type").getAsString() : "command",
                            readList(o, "nbt_schema"),
                            readList(o, "id_segments"),
                            o.has("cmd") ? o.get("cmd").getAsString() : ""));
                }
            }
            r.endArray();
        } catch (Exception | StackOverflowError e) {
            out.clear();
            int recovered = fallback(json, out);
            String lineInfo = e.getMessage() == null ? "?" : e.getMessage().split("line ")[0];
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 解析失败（第 {} 行附近），正则兜底恢复 {} 条：{}",
                    displayName, lineInfo, recovered, e.toString());
        }
        return List.copyOf(out);
    }

    private static int fallback(String json, List<LexiconEntry> out) {
        Pattern pair = Pattern.compile(
                "\"key\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"value\"\\s*:\\s*\"([^\"]*)\"");
        int before = out.size();
        Matcher m = pair.matcher(json);
        while (m.find()) {
            if (m.group(1).regionMatches(true, 0, "ResourceKey[", 0, 12)) {
                continue;
            }
            out.add(new LexiconEntry(m.group(1), m.group(2), "command", List.of(), List.of(), ""));
        }
        return out.size() - before;
    }

    private static List<String> readList(JsonObject o, String name) {
        if (!o.has(name) || !o.get(name).isJsonArray()) {
            return List.of();
        }
        List<String> l = new ArrayList<>();
        for (JsonElement e : o.getAsJsonArray(name)) {
            l.add(e.getAsString());
        }
        return List.copyOf(l);
    }
}
