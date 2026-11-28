package com.bcd.bcdlexiconserver;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

// 服务端词库配置：lexicon_file 指向要下发的词库 JSON（BCD 词库格式，带 #mod_id 头）
public final class ServerConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.ConfigValue<String> LEXICON_FILE;

    private static final int MAX_BYTES = 1_048_576;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        LEXICON_FILE = b.comment("要下发给客户端的词库 JSON 文件路径（相对游戏根目录）")
                .define("lexicon_file", "config/bcd_lexicon_server/lexicon.json");
        SPEC = b.build();
    }

    private ServerConfig() {
    }

    // 读取词库文件原文；未配置、不存在或超过 1 MiB 时返回 null
    public static String loadLexicon() {
        try {
            String raw = LEXICON_FILE.get();
            if (raw == null || raw.isBlank()) {
                return null;
            }
            Path p = FMLPaths.GAMEDIR.get().resolve(raw).normalize();
            if (!Files.isRegularFile(p)) {
                BcdLexiconServer.LOGGER.warn("[BCD-Server] 词库文件不存在：{}", p);
                return null;
            }
            byte[] bytes = Files.readAllBytes(p);
            if (bytes.length > MAX_BYTES) {
                BcdLexiconServer.LOGGER.warn("[BCD-Server] 词库文件超过 1 MiB，已跳过下发");
                return null;
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            BcdLexiconServer.LOGGER.warn("[BCD-Server] 读取词库文件失败：{}", t.toString());
            return null;
        }
    }
}
