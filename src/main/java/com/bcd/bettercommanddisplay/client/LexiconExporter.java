package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;

import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.stream.Stream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class LexiconExporter {
    public static final String TARGET_SERVER = "__server__";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private LexiconExporter() {
    }

    // 写入词库声明，站点审核靠它判断版本兼容
    private static String mcVersion() {
        try {
            return net.minecraft.SharedConstants.getCurrentVersion().getName();
        } catch (Throwable t) {
            return "1.20.1";
        }
    }

    // 与词库同目录，打开一次能看到全部数据文件
    public static Path exportsDir() {
        return LexiconManager.lexiconDir();
    }

    public static Path exportZip() throws IOException {
        Path dir = LexiconManager.lexiconDir();
        Path out = exportsDir().resolve("bcd-lexicons-"
                + java.time.LocalDate.now() + ".zip");
        Files.createDirectories(out.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(out), StandardCharsets.UTF_8)) {
            if (Files.isDirectory(dir)) {
                try (Stream<Path> s = Files.list(dir)) {
                    s.filter(p -> {
                        String n = p.getFileName().toString();
                        // pack- 是离线包装配产物，再打包会套娃
                        return LexiconManager.isLexiconFile(n) && n.endsWith(".json") && !n.startsWith("pack-");
                    }).forEach(p -> {
                        try {
                            zos.putNextEntry(new ZipEntry("lexicons/" + p.getFileName()));
                            zos.write(Files.readAllBytes(p));
                            zos.closeEntry();
                        } catch (IOException ignored) {
                        }
                    });
                }
            }
            // 装配器靠目录区分主题与词库
            Path themes = BcdThemeStore.themeDir();
            if (Files.isDirectory(themes)) {
                try (Stream<Path> s = Files.list(themes)) {
                    s.filter(p -> {
                        String n = p.getFileName().toString();
                        return n.endsWith(".json") && !n.startsWith("pack-");
                    }).forEach(p -> {
                        try {
                            zos.putNextEntry(new ZipEntry("themes/" + p.getFileName()));
                            zos.write(Files.readAllBytes(p));
                            zos.closeEntry();
                        } catch (IOException ignored) {
                        }
                    });
                }
            }
        }
        return out;
    }

    public static List<String> targets() {
        List<String> out = new ArrayList<>();
        out.add("vanilla");
        LexiconManager.files().keySet().stream()
                .filter(id -> !"vanilla".equals(id))
                .sorted(Comparator.naturalOrder())
                .forEach(out::add);
        out.add(TARGET_SERVER);
        return out;
    }

    public static String targetName(String target) {
        if (TARGET_SERVER.equals(target)) {
            return "服务器指令(模板)";
        }
        if ("vanilla".equals(target)) {
            return "原版";
        }
        LexiconLoader.LexiconFile f = LexiconManager.files().get(target);
        return f != null && !f.cname().isBlank() ? f.cname() : target;
    }

    // 未连接服务器返回 null
    public static String currentServerTag() {
        Minecraft mc = Minecraft.getInstance();
        ServerData data = mc != null ? mc.getCurrentServer() : null;
        return data != null && data.ip != null
                ? data.ip.replaceAll("[^a-zA-Z0-9.-]", "_").toLowerCase(Locale.ROOT) : null;
    }

    public static Path export(String target) throws IOException {
        BetterCommandDisplay.LOGGER.info("[BCD] 开始导出词库：目标 {}", target);
        Path out;
        if (TARGET_SERVER.equals(target)) {
            String tag = currentServerTag();
            out = write("server-" + (tag != null ? tag : "server"), "服务器指令模板", collectServerTemplate(), null);
        } else if ("vanilla".equals(target)) {
            out = exportVanilla();
        } else {
            LexiconLoader.LexiconFile f = LexiconManager.files().get(target);
            if (f == null) {
                throw new IOException("词库未加载: " + target);
            }
            out = write(f.modId(), f.cname(), f.entries(), f.author());
        }
        try {
            BcdPlatform.openFolder(exportsDir());
            BetterCommandDisplay.LOGGER.info("[BCD] 导出完成：{}（已打开导出目录）", out);
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.info("[BCD] 导出完成：{}（打开目录失败：{}）", out, e.toString());
        }
        return out;
    }

    public static void exportAsync(String target,
                                   java.util.function.Consumer<Path> onSuccess,
                                   java.util.function.Consumer<Throwable> onError) {
        BcdExecutors.runIo(() -> {
            try {
                Path out = export(target);
                if (onSuccess != null) {
                    net.minecraft.client.Minecraft.getInstance().execute(() -> onSuccess.accept(out));
                }
            } catch (Throwable t) {
                if (onError != null) {
                    net.minecraft.client.Minecraft.getInstance().execute(() -> onError.accept(t));
                }
            }
        });
    }

    public static void exportZipAsync(java.util.function.Consumer<Path> onSuccess,
                                      java.util.function.Consumer<Throwable> onError) {
        BcdExecutors.runIo(() -> {
            try {
                Path out = exportZip();
                if (onSuccess != null) {
                    net.minecraft.client.Minecraft.getInstance().execute(() -> onSuccess.accept(out));
                }
            } catch (Throwable t) {
                if (onError != null) {
                    net.minecraft.client.Minecraft.getInstance().execute(() -> onError.accept(t));
                }
            }
        });
    }

    private static Path exportVanilla() throws IOException {
        LexiconLoader.LexiconFile f = LexiconManager.files().get("vanilla");
        if (f != null && !f.entries().isEmpty()) {
            return write(f.modId(), f.cname(), f.entries(), f.author());
        }
        // 原版模板只收原版根指令，模组/插件指令不进原版词库
        Set<String> roots = BcdTemplateGenerator.vanillaRoots();
        List<LexiconEntry> vanilla = collectAllLiteralPaths().stream()
                .filter(e -> roots.contains(e.key().substring(1).split("[ :]", 2)[0].toLowerCase(Locale.ROOT)))
                .toList();
        return write("vanilla", "原版", vanilla, null);
    }

    // 到参数节点截止，参数位交给动态树下探
    public static List<LexiconEntry> collectAllLiteralPaths() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) {
            return List.of();
        }
        List<LexiconEntry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (CommandNode<SharedSuggestionProvider> node : mc.getConnection().commands.getRoot().getChildren()) {
            if (node instanceof LiteralCommandNode) {
                collectLiterals(node, "/" + node.getName(), out, seen);
            }
        }
        out.sort(Comparator.comparing(LexiconEntry::key));
        return out;
    }

    private static void collectLiterals(CommandNode<SharedSuggestionProvider> node, String path,
                                        List<LexiconEntry> out, Set<String> seen) {
        if (!seen.add(path.toLowerCase(Locale.ROOT))) {
            return;
        }
        out.add(new LexiconEntry(path, "", "command", List.of(), List.of(), ""));
        for (CommandNode<SharedSuggestionProvider> child : node.getChildren()) {
            if (child instanceof LiteralCommandNode) {
                collectLiterals(child, path + " " + child.getName(), out, seen);
            }
        }
    }

    public static List<LexiconEntry> collectServerTemplate() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) {
            throw new IllegalStateException("未连接到任何世界或服务器");
        }
        Set<String> covered = LexiconManager.snapshot().stream()
                .map(LexiconExporter::bareKey)
                .collect(Collectors.toSet());
        List<LexiconEntry> out = new ArrayList<>();
        for (CommandNode<SharedSuggestionProvider> node : mc.getConnection().commands.getRoot().getChildren()) {
            if (node instanceof LiteralCommandNode) {
                String name = node.getName();
                if (covered.contains(lower(name))) {
                    continue;
                }
                out.add(new LexiconEntry("/" + name, "", "command", List.of(), List.of(), ""));
            }
        }
        out.sort(Comparator.comparing(LexiconEntry::key));
        return out;
    }

    public static Path write(String modId, String cname, List<LexiconEntry> entries, String author) throws IOException {
        Path dir = exportsDir();
        Files.createDirectories(dir);
        // mod_id 来自文件头，统一走 sourceFileOf 防路径越界
        Path file = LexiconManager.sourceFileOf(modId);
        if (file == null) {
            throw new IOException("词库标识非法: " + modId);
        }
        writeTo(file, modId, cname, entries, author, null);
        return file;
    }

    // 分区序：指令 → 选择器 → 物品 → 实体 → 药水 → 附魔 → 其它（宏/自定义）
    private static final String[] SECTIONS = {"指令", "选择器", "物品", "实体", "药水效果", "附魔", "其它词条"};

    private static int sectionOf(LexiconEntry e) {
        if (e.key().startsWith("/")) {
            return 0;
        }
        return switch (e.type()) {
            case "selector" -> 1;
            case "item" -> 2;
            case "entity" -> 3;
            case "effect" -> 4;
            case "enchantment" -> 5;
            default -> 6;
        };
    }

    public static void writeTo(Path file, String modId, String cname, List<LexiconEntry> entries,
                               String author) throws IOException {
        writeTo(file, modId, cname, entries, author, null);
    }

    public static void writeTo(Path file, String modId, String cname, List<LexiconEntry> entries,
                               String author, String style) throws IOException {
        Files.createDirectories(file.getParent());
        List<LexiconEntry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator
                .comparingInt(LexiconExporter::sectionOf)
                .thenComparing(e -> e.key().toLowerCase(Locale.ROOT)));

        StringBuilder sb = new StringBuilder();
        sb.append("#mod_id: ").append(modId).append('\n');
        sb.append("#mod_cname: ").append(cname).append('\n');
        sb.append("#author: ").append(author == null || author.isBlank() ? "BCD 导出" : author).append('\n');
        if (style != null && !style.isBlank()) {
            sb.append("#style: ").append(style).append('\n');
        }
        sb.append("#game_version: ").append(mcVersion()).append('\n');
        sb.append("#mod_version: ").append(BetterCommandDisplay.VERSION).append('\n');
        sb.append("# 字段说明：key=指令路径/内容ID  value=中文释义（待填项）  type=词条类型  cmd=备注\n");
        sb.append("# 模板升级会保留已填释义与手工条目；删除本文件再进世界可重新生成。\n");
        sb.append("[\n");
        int prevSection = -1;
        for (int i = 0; i < sorted.size(); i++) {
            LexiconEntry e = sorted.get(i);
            int sec = sectionOf(e);
            if (sec != prevSection) {
                if (prevSection != -1) {
                    sb.append('\n');
                }
                // 解析器跳过 # 行与空行，分区注释仅供阅读
                sb.append("  # ────── ").append(SECTIONS[sec]).append(" ──────\n");
                prevSection = sec;
            }
            writeEntry(sb, e);
            if (i < sorted.size() - 1) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append("]\n");
        // 临时文件 + 原子替换，崩溃/断电不会留下半截词库
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // key 在前 value 在后，正则兜底恢复依赖此顺序
    private static void writeEntry(StringBuilder sb, LexiconEntry e) {
        sb.append("  {\n");
        sb.append("    \"key\": ").append(GSON.toJson(e.key())).append(",\n");
        sb.append("    \"value\": ").append(GSON.toJson(e.value())).append(",\n");
        sb.append("    \"type\": ").append(GSON.toJson(e.type()));
        if (!e.nbtSchema().isEmpty()) {
            sb.append(",\n    \"nbt_schema\": ").append(GSON.toJson(e.nbtSchema()));
        }
        if (!e.idSegments().isEmpty()) {
            sb.append(",\n    \"id_segments\": ").append(GSON.toJson(e.idSegments()));
        }
        if (e.detail() != null && !e.detail().isEmpty()) {
            sb.append(",\n    \"cmd\": ").append(GSON.toJson(e.detail()));
        }
        sb.append("\n  }");
    }

    private static String bareKey(LexiconEntry e) {
        String k = lower(e.key());
        return k.startsWith("/") ? k.substring(1) : k;
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
