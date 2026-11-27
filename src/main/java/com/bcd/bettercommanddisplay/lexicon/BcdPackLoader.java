package com.bcd.bettercommanddisplay.lexicon;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// bcd-pack 离线包装配（v7.0 §5.1）。
// 把词库 .zip 丢进 config/bettercommanddisplay/packs/ 即可解压即用：
// 装配时只提取 .json / .txt，写入主词库目录并加 "pack-<包名>-" 前缀，
// 由 LexiconManager 统一加载。包内词库头部可写 #require-version / #disable-plugins，
// 具体策略在 LexiconLoader 里校验。
//
// 幂等：用 packs/.bcd-pack-state 记录每个 zip 的修改时间与大小，
// 未变化直接跳过；变化时先清掉该包上次装配出的文件再重新提取，避免残留旧词条。
public final class BcdPackLoader {

    private static final Path PACK_DIR = FMLPaths.CONFIGDIR.get()
            .resolve("bettercommanddisplay").resolve("packs");
    private static final Path STATE_FILE = PACK_DIR.resolve(".bcd-pack-state");
    private static final String PREFIX = "pack-";
    // 单个包解压总量与条目数上限：与 LexiconLoader 的压缩炸弹防护保持一致
    private static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final int MAX_ENTRIES = 512;

    private BcdPackLoader() {
    }

    public static Path packDir() {
        return PACK_DIR;
    }

    // 装配全部离线包，返回本次新写入的词库文件数。同步方法，调用方负责放到后台线程
    public static synchronized int loadAll() {
        if (!Files.isDirectory(PACK_DIR)) {
            return 0;
        }
        Properties state = readState();
        Map<String, String> nextState = new HashMap<>();
        int written = 0;
        try (Stream<Path> stream = Files.list(PACK_DIR)) {
            List<Path> zips = new ArrayList<>();
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .forEach(zips::add);
            zips.sort((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()));
            for (Path zip : zips) {
                String zipName = zip.getFileName().toString();
                String stamp = stampOf(zip);
                if (stamp == null) {
                    continue;
                }
                nextState.put(zipName, stamp);
                if (stamp.equals(state.getProperty(zipName))) {
                    continue;
                }
                // 包变了：先清掉这个 zip 上次装配的全部产物，再重新提取
                removeExtracted(zipName);
                int n = extract(zip, zipName);
                written += n;
                BetterCommandDisplay.LOGGER.info("[BCD] 离线包 {} 已装配 {} 个词库文件", zipName, n);
            }
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 离线包目录读取失败：{}", e.toString());
        }
        // 清理已删除 zip 的装配产物：state 里有、目录里已经没有的包，
        // 其上次装配出的 pack-<名>-*.json 必须一并删掉，否则词条会永远残留
        for (String old : state.stringPropertyNames()) {
            if (!nextState.containsKey(old)) {
                removeExtracted(old);
                BetterCommandDisplay.LOGGER.info("[BCD] 离线包 {} 已移除，清理其装配产物", old);
            }
        }
        writeState(nextState);
        return written;
    }

    // zip 的指纹：修改时间 + 大小。取不到指纹（文件被占用等）就跳过本次装配
    private static String stampOf(Path zip) {
        try {
            return Files.getLastModifiedTime(zip).toMillis() + ":" + Files.size(zip);
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 离线包 {} 无法读取：{}", zip.getFileName(), e.toString());
            return null;
        }
    }

    private static int extract(Path zip, String zipName) {
        String safeZip = LexiconLoader.safeId(zipName.substring(0, zipName.length() - 4), "pack");
        int written = 0;
        int entries = 0;
        long total = 0;
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                if (++entries > MAX_ENTRIES) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 离线包 {} 条目过多，已截断", zipName);
                    break;
                }
                String name = e.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                // 压缩工具垃圾与嵌套 zip：离线包只装配扁平结构，嵌套包请自行解压后再放进来
                if (lower.startsWith("__macosx") || lower.startsWith("._")
                        || lower.contains("/._") || lower.endsWith(".ds_store") || lower.endsWith(".zip")) {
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
                // 与 LexiconLoader.loadZip 同样的判定：不带声明头的 txt 多是说明文档
                if (txt && !text.contains("#mod_id") && !text.contains("\"key\"")) {
                    continue;
                }
                String base = basename(name);
                if (txt) {
                    base = base.substring(0, base.length() - 4) + ".json";
                }
                String outName = PREFIX + safeZip + "-" + LexiconLoader.safeId(
                        base.endsWith(".json") ? base.substring(0, base.length() - 5) : base, "lexicon") + ".json";
                Path target = LexiconManager.lexiconDir().resolve(outName);
                try {
                    Files.createDirectories(target.getParent());
                    Files.write(target, data, StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                    written++;
                } catch (IOException ex) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 离线包 {} 写出 {} 失败：{}", zipName, outName, ex.toString());
                }
            }
        } catch (IOException ex) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 离线包 {} 打开失败：{}", zipName, ex.toString());
        }
        return written;
    }

    // 删除某个 zip 上次装配出的全部文件（按 pack-<包名>- 前缀精确匹配）
    private static void removeExtracted(String zipName) {
        String safeZip = LexiconLoader.safeId(zipName.substring(0, zipName.length() - 4), "pack");
        String prefix = PREFIX + safeZip + "-";
        try (Stream<Path> stream = Files.list(LexiconManager.lexiconDir())) {
            List<Path> stale = new ArrayList<>();
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().startsWith(prefix))
                    .forEach(stale::add);
            for (Path p : stale) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 被占用时保留旧文件，下次装配会再尝试覆盖
                }
            }
        } catch (IOException ignored) {
            // 词库目录还不存在时无需清理
        }
    }

    private static byte[] readBounded(InputStream in, long remaining) throws IOException {
        if (remaining <= 0) {
            throw new IOException("离线包解压总量超限");
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long read = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            read += n;
            if (read > remaining) {
                throw new IOException("离线包解压总量超限");
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String basename(String name) {
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        return slash >= 0 ? name.substring(slash + 1) : name;
    }

    private static Properties readState() {
        Properties p = new Properties();
        if (!Files.isRegularFile(STATE_FILE)) {
            return p;
        }
        try (InputStream in = Files.newInputStream(STATE_FILE)) {
            p.load(in);
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 离线包状态文件读取失败：{}", e.toString());
        }
        return p;
    }

    private static void writeState(Map<String, String> state) {
        Properties p = new Properties();
        p.putAll(state);
        try {
            Files.createDirectories(PACK_DIR);
            try (OutputStream out = Files.newOutputStream(STATE_FILE,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                p.store(out, "BCD pack state - generated, do not edit");
            }
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 离线包状态文件写入失败：{}", e.toString());
        }
    }
}
