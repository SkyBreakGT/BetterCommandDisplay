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

// 离线包：zip 放 config/bettercommanddisplay/packs/，根级与 lexicons/ 进词库目录，
// themes/ 进主题目录，产物统加 pack-<包名>- 前缀
// 幂等靠 packs/.bcd-pack-state 记 zip 修改时间与大小，变更时先清旧产物再重提，避免残留旧词条
public final class BcdPackLoader {

    private static final Path PACK_DIR = FMLPaths.CONFIGDIR.get()
            .resolve("bettercommanddisplay").resolve("packs");
    private static final Path STATE_FILE = PACK_DIR.resolve(".bcd-pack-state");
    private static final String PREFIX = "pack-";
    // 与 LexiconLoader 压缩炸弹防护保持一致
    private static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final int MAX_ENTRIES = 512;

    private BcdPackLoader() {
    }

    public static Path packDir() {
        return PACK_DIR;
    }

    // 同步执行，调用方需转到后台线程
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
                removeExtracted(zipName);
                int n = extract(zip, zipName);
                written += n;
                BetterCommandDisplay.LOGGER.info("[BCD] 离线包 {} 已装配 {} 个资源文件", zipName, n);
            }
        } catch (IOException e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 离线包目录读取失败：{}", e.toString());
        }
        // 已删除的 zip 不清会永久残留词条
        for (String old : state.stringPropertyNames()) {
            if (!nextState.containsKey(old)) {
                removeExtracted(old);
                BetterCommandDisplay.LOGGER.info("[BCD] 离线包 {} 已移除，清理其装配产物", old);
            }
        }
        writeState(nextState);
        return written;
    }

    // 文件被占用时返回 null，本次跳过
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
        int themeSeq = 0;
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
                // 跳过压缩工具垃圾与嵌套 zip，只装配扁平结构
                if (lower.startsWith("__macosx") || lower.startsWith("._")
                        || lower.contains("/._") || lower.endsWith(".ds_store") || lower.endsWith(".zip")) {
                    continue;
                }
                boolean themed = isThemeEntry(lower);
                boolean json = lower.endsWith(".json");
                boolean txt = lower.endsWith(".txt");
                // 主题只认 json，txt 多是说明文档
                if (themed ? !json : (!json && !txt)) {
                    continue;
                }
                byte[] data = readBounded(zis, MAX_BYTES - total);
                total += data.length;
                String text = new String(data, StandardCharsets.UTF_8);
                // 与 LexiconLoader.loadZip 同判定，无声明头的 txt 多是说明文档
                if (!themed && txt && !text.contains("#mod_id") && !text.contains("\"key\"")) {
                    continue;
                }
                String base = basename(name);
                if (txt) {
                    base = base.substring(0, base.length() - 4) + ".json";
                }
                String stem = base.endsWith(".json") ? base.substring(0, base.length() - 5) : base;
                // 主题带序号，safeId 可能把中文名压成同一个词
                String outName = themed
                        ? PREFIX + safeZip + "-" + (++themeSeq) + "-" + LexiconLoader.safeId(stem, "theme") + ".json"
                        : PREFIX + safeZip + "-" + LexiconLoader.safeId(stem, "lexicon") + ".json";
                Path target = (themed ? themeDir() : LexiconManager.lexiconDir()).resolve(outName);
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

    // 词库与主题两个目录一起清
    private static void removeExtracted(String zipName) {
        String safeZip = LexiconLoader.safeId(zipName.substring(0, zipName.length() - 4), "pack");
        String prefix = PREFIX + safeZip + "-";
        removeByPrefix(LexiconManager.lexiconDir(), prefix);
        removeByPrefix(themeDir(), prefix);
    }

    private static void removeByPrefix(Path dir, String prefix) {
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> stale = new ArrayList<>();
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().startsWith(prefix))
                    .forEach(stale::add);
            for (Path p : stale) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 被占用时保留旧文件
                }
            }
        } catch (IOException ignored) {
            // 目录不存在
        }
    }

    // Windows 压缩工具可能写反斜杠
    private static boolean isThemeEntry(String lower) {
        String p = lower.replace('\\', '/');
        return p.startsWith("themes/") || p.contains("/themes/");
    }

    // 与 BcdThemeStore.themeDir() 必须一致
    private static Path themeDir() {
        return FMLPaths.CONFIGDIR.get().resolve("bettercommanddisplay").resolve("themes");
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
