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

    // modId/cname/author/version 为旧字段，version 即模组版本；style/gameVersion/modVersion 为 beta19 新增声明
    public record LexiconFile(String modId, String cname, String author, String version,
                              String style, String gameVersion, String modVersion, List<LexiconEntry> entries) {
    }

    private LexiconLoader() {
    }

    // 单个词库文件/单个 zip 条目/整包解压总量的上限：1 MiB 的纯文本词库已经很大，
    // 32 MiB 足够覆盖合集包；超过一律拒绝，避免坏文件或压缩炸弹把客户端内存打满
    private static final long MAX_FILE_BYTES = 32L * 1024 * 1024;

    public static LexiconFile load(Path path) throws IOException {
        if (Files.size(path) > MAX_FILE_BYTES) {
            throw new IOException("词库文件超过 " + (MAX_FILE_BYTES / 1024 / 1024) + " MiB，已拒绝加载");
        }
        String text = Files.readString(path, StandardCharsets.UTF_8);
        return parseFile(text, path.getFileName().toString());
    }

    // mod_id 会直接当词库文件名与配置键用：只允许字母/数字/下划线/点/横线，
    // 其它字符（尤其 / \ 这类路径分隔符）一律替换掉，防止恶意词库包把导出文件写到词库目录之外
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
        // 纯点号的 id（".."、"..."）替换后仍像路径片段，直接回退到文件名
        if (out.isEmpty() || out.chars().allMatch(c -> c == '.')) {
            out = fallback == null ? "" : fallback.trim();
        }
        return out;
    }

    public static LexiconFile parseFile(String text, String fileName) throws IOException {
        // 部分编辑器存 UTF-8 BOM：不剥掉会被当正文首字符，JSON 解析直接失败并降级成正则
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        String modId = fileName.endsWith(".json") ? fileName.substring(0, fileName.length() - 5) : fileName;
        // 文件头缺失或写坏时的兜底 id：文件名本身已去掉 .json 后缀
        final String defaultId = safeId(modId, "lexicon");
        String cname = modId;
        String author = "";
        String version = "";
        String style = "";
        String gameVersion = "";
        String modVersion = "";
        // 词库策略声明（v7.0 §5.2）：
        // #require-version 声明本词库要求的最低 BCD 版本（支持 >= > <= < == 前缀，缺省按 >=）
        // #disable-plugins 声明必须剔除的危险词条前缀，逗号/分号/空格分隔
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
                    // 旧版 #version 与 #mod_version 同义，留作兼容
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

        // mod_id 来自文件内容（可能是从社区下载的词库包），落盘/配置前统一规范化，
        // 保证它只可能是一个文件名而不是一段路径
        modId = safeId(modId, defaultId);

        List<LexiconEntry> entries = parse(body.toString(), fileName);
        // 版本门槛不满足时整份词库不加载，避免旧版客户端吃到新语法词条后行为错乱
        if (!requireVersion.isEmpty()
                && !meetsVersion(requireVersion, BetterCommandDisplay.VERSION)) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 要求版本 {}，当前 {}，已拒绝加载",
                    fileName, requireVersion, BetterCommandDisplay.VERSION);
            entries = List.of();
        }
        // 安全声明：剔除指定前缀的词条（如 #disable-plugins: /op 用来禁掉提权类指令）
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

    // 词条 key 是否命中禁用前缀。词条 key 通常以 / 开头，而声明里往往写不带 / 的形式，
    // 两边都先剥掉前导 / 再比较；同时要求前缀边界合法（后面紧跟 / 空格 或结束），
    // 防止 /kill 误伤 /killall 这类同前缀但不同指令的词条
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

    // 版本门槛比较：支持 ">=1.2.3" ">1.2.3" "<=1.2.3" "<1.2.3" "==1.2.3" "1.2.3"（缺省 >=）。
    // 解析失败一律放行——宁可加载后行为异常写日志，也不要因为写错一个空格就静默吞掉整份词库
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

    // 只取前四段数字；带 -beta 之类后缀的段被截断，例如 0.5.0-beta2 → [0,5,0]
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

    // 单个 zip 包最多解析的条目数与解压总量：防止恶意/异常压缩包把内存打满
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
                // 压缩工具自带的目录垃圾：__MACOSX、._xxx、.DS_Store 一律跳过
                if (lower.startsWith("__macosx") || lower.startsWith("._")
                        || lower.contains("/._") || lower.endsWith(".ds_store")) {
                    continue;
                }
                try {
                    // 嵌套 zip：常见于「词库合集」再打一层包，递归展开一层就够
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
                    // 纯文本只认带声明头的：没有 #mod_id 的 txt 大多是说明文档，不该当词库解析
                    if (txt && !text.contains("#mod_id") && !text.contains("\"key\"")) {
                        continue;
                    }
                    // 只取条目文件名：zip 内可能带子目录，整串当 mod_id 会污染词库标识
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

    // 读取一个 zip 条目但不超过剩余配额：压缩炸弹的声明体积可以很小、解压后极大，
    // 先 readAllBytes 再判断总量会先吃掉几十 GB 内存，这里边读边计数、超限立刻中断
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

    // 取条目/路径的文件名部分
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
                    // 旧版生成器曾把 ResourceKey[...] 整串当 key 写入：加载层直接丢弃，
                    // 防止垃圾词条进入快照污染补全/搜索/翻译（文件清理由模板生成器负责）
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
            // 嵌套过深（几千层 [ {）会让递归解析栈溢出：这是 Error 不是 Exception，
            // 不接住的话整个加载线程直接死掉，词库永远停在空列表
            out.clear();
            int recovered = fallback(json, out);
            String lineInfo = e.getMessage() == null ? "?" : e.getMessage().split("line ")[0];
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 解析失败（第 {} 行附近），正则兜底恢复 {} 条：{}",
                    displayName, lineInfo, recovered, e.toString());
        }
        return List.copyOf(out);
    }

    private static int fallback(String json, List<LexiconEntry> out) {
        // value 允许为空串（模板待填条目）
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
