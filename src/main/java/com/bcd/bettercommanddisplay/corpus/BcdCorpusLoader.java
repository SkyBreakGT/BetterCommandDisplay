package com.bcd.bettercommanddisplay.corpus;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// 语料加载与分块（v7.0 §3.1）。
// 目录：config/bettercommanddisplay/corpus/
// 支持 .txt / .md（按 Markdown 标题分节）与 .json（[{title,text}] 或 {documents:[...]}）。
//
// 分块规则：
//   1. 先按标题分节，再按空行分段；
//   2. 段落累计到 TARGET 字符就切一块，块间保留 OVERLAP 字符重叠，避免答案被切断；
//   3. 单段超长时按句子边界（中英文标点）继续拆；
//   4. 小于 MIN 的碎片直接丢弃，避免产生大量无信息块。
// 全程纯本地读取，不联网；单文件与总块数都有上限，防止误放超大文件把内存吃光。
public final class BcdCorpusLoader {

    private static final Path DIR = FMLPaths.CONFIGDIR.get()
            .resolve("bettercommanddisplay").resolve("corpus");
    private static final int TARGET = 600;
    private static final int OVERLAP = 100;
    private static final int MIN = 40;
    private static final long MAX_FILE_BYTES = 16L * 1024 * 1024;
    private static final int MAX_CHUNKS = 5000;
    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+(.*)$");
    private static final Pattern SENTENCE = Pattern.compile("(?<=[。！？；.!?;])\\s*");

    private BcdCorpusLoader() {
    }

    public static Path dir() {
        return DIR;
    }

    public static boolean exists() {
        return Files.isDirectory(DIR);
    }

    // 加载并分块全部语料。调用方负责放到后台线程
    public static List<BcdCorpusChunk> loadAll() {
        if (!Files.isDirectory(DIR)) {
            return List.of();
        }
        List<BcdCorpusChunk> out = new ArrayList<>();
        AtomicInteger seq = new AtomicInteger();
        try (Stream<Path> stream = Files.list(DIR)) {
            List<Path> files = new ArrayList<>();
            stream.filter(Files::isRegularFile).forEach(files::add);
            files.sort((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()));
            for (Path p : files) {
                if (out.size() >= MAX_CHUNKS) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 语料块数达到上限 {}，其余文件已跳过", MAX_CHUNKS);
                    break;
                }
                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                try {
                    long size = Files.size(p);
                    if (size > MAX_FILE_BYTES) {
                        BetterCommandDisplay.LOGGER.warn("[BCD] 语料 {} 过大（{} MiB），已跳过",
                                p.getFileName(), size / 1024 / 1024);
                        continue;
                    }
                    if (name.endsWith(".md") || name.endsWith(".txt")) {
                        loadText(out, seq, p, name.endsWith(".md"));
                    } else if (name.endsWith(".json")) {
                        loadJson(out, seq, p);
                    }
                } catch (Throwable t) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 语料 {} 读取失败：{}", p.getFileName(), t.toString());
                }
            }
        } catch (Throwable t) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 语料目录读取失败：{}", t.toString());
            return List.of();
        }
        return out;
    }

    private static void loadText(List<BcdCorpusChunk> out, AtomicInteger seq, Path p, boolean markdown) throws Exception {
        String text = Files.readString(p, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        String source = p.getFileName().toString();
        if (!markdown) {
            // 纯文本没有标题语法，整篇作为一个文档，用文件名当章节名
            chunk(out, seq, source, stripExt(source), text);
            return;
        }
        String heading = "";
        StringBuilder body = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            Matcher m = HEADING.matcher(line);
            if (m.matches()) {
                if (body.length() > 0) {
                    chunk(out, seq, source, heading, body.toString());
                }
                heading = m.group(1).trim();
                body.setLength(0);
            } else {
                body.append(line).append('\n');
            }
        }
        if (body.length() > 0) {
            chunk(out, seq, source, heading, body.toString());
        }
    }

    private static void loadJson(List<BcdCorpusChunk> out, AtomicInteger seq, Path p) throws Exception {
        String text = Files.readString(p, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        String source = p.getFileName().toString();
        JsonElement root = JsonParser.parseString(text);
        JsonArray arr;
        if (root.isJsonArray()) {
            arr = root.getAsJsonArray();
        } else if (root.isJsonObject() && root.getAsJsonObject().has("documents")
                && root.getAsJsonObject().get("documents").isJsonArray()) {
            arr = root.getAsJsonObject().getAsJsonArray("documents");
        } else {
            return;
        }
        for (JsonElement e : arr) {
            if (out.size() >= MAX_CHUNKS) {
                break;
            }
            if (!e.isJsonObject()) {
                continue;
            }
            JsonObject o = e.getAsJsonObject();
            String title = first(o, "title", "name", "heading");
            String body = first(o, "text", "content", "body");
            if (body.isBlank()) {
                continue;
            }
            chunk(out, seq, source, title, body);
        }
    }

    // 段落累计分块，块间保留 OVERLAP 字符重叠。
    // fresh 标记当前缓冲里是否有「本块新内容」：切块后缓冲只剩重叠尾巴，
    // 若此时又触发一次切块，只有尾巴的缓冲不能再单独成块，否则会产生大量与上一块重复的碎片
    private static void chunk(List<BcdCorpusChunk> out, AtomicInteger seq, String source,
                              String heading, String text) {
        StringBuilder buf = new StringBuilder();
        boolean fresh = false;
        for (String para : text.split("\\n{2,}")) {
            String p = para.strip();
            if (p.isEmpty()) {
                continue;
            }
            for (String piece : splitLong(p)) {
                if (buf.length() > 0 && buf.length() + piece.length() + 2 > TARGET) {
                    if (fresh) {
                        emit(out, seq, source, heading, buf.toString());
                    }
                    String keep = tail(buf.toString());
                    buf.setLength(0);
                    buf.append(keep);
                    fresh = false;
                }
                if (buf.length() > 0) {
                    buf.append("\n\n");
                }
                buf.append(piece);
                fresh = true;
                if (out.size() >= MAX_CHUNKS) {
                    return;
                }
            }
        }
        if (fresh && buf.length() >= MIN) {
            emit(out, seq, source, heading, buf.toString());
        }
    }

    private static void emit(List<BcdCorpusChunk> out, AtomicInteger seq, String source,
                             String heading, String text) {
        String t = text.strip();
        if (t.length() < MIN) {
            return;
        }
        out.add(new BcdCorpusChunk(seq.getAndIncrement(), source, heading, t, out.size()));
    }

    // 超长段落按句子边界拆；单句仍然超长时硬切
    private static List<String> splitLong(String para) {
        if (para.length() <= TARGET) {
            return List.of(para);
        }
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String sentence : SENTENCE.split(para)) {
            String s = sentence.strip();
            if (s.isEmpty()) {
                continue;
            }
            while (s.length() > TARGET) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                out.add(s.substring(0, TARGET));
                s = s.substring(TARGET);
            }
            if (cur.length() > 0 && cur.length() + s.length() > TARGET) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            // 英文句子之间要补空格，中文直接连写
            if (cur.length() > 0 && isAsciiWord(cur.charAt(cur.length() - 1)) && isAsciiWord(s.charAt(0))) {
                cur.append(' ');
            }
            cur.append(s);
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    private static boolean isAsciiWord(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    // 取末尾 OVERLAP 字符作为下一块开头，尽量从句子边界开始
    private static String tail(String s) {
        if (s.length() <= OVERLAP) {
            return s;
        }
        String t = s.substring(s.length() - OVERLAP);
        int cut = -1;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '；' || c == '.' || c == '!' || c == '?' || c == ';') {
                cut = i + 1;
            }
        }
        return cut > 0 ? t.substring(cut) : t;
    }

    private static String first(JsonObject o, String a, String b, String c) {
        for (String k : new String[]{a, b, c}) {
            if (o.has(k) && !o.get(k).isJsonNull()) {
                return o.get(k).getAsString();
            }
        }
        return "";
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
