package com.bcd.llmaddon.provider;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.Base64;

// 凭证本地加密（v7.0 §2.1.4）。
// AES-256-GCM，密钥文件 config/bcd-llm/.key 首次使用时随机生成（32 字节，Base64）。
// 密文格式：Base64(IV(12) || ciphertext+tag)。
//
// 边界说明：这层只保证 API Key 不以明文躺在配置文件里、不会被随手复制/截图泄露；
// 本机进程仍有能力读取 .key，因此它不是防御本地恶意软件的方案。
// 更高要求请改用 apiKeyEnv 从系统环境变量读取，配置文件里完全不落 key。
public final class SecureStore {

    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static volatile SecretKey cachedKey;

    private SecureStore() {
    }

    public static String encrypt(String plain) throws Exception {
        if (plain == null) {
            return "";
        }
        byte[] iv = new byte[IV_LEN];
        RANDOM.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[IV_LEN + ct.length];
        System.arraycopy(iv, 0, out, 0, IV_LEN);
        System.arraycopy(ct, 0, out, IV_LEN, ct.length);
        return Base64.getEncoder().encodeToString(out);
    }

    public static String decrypt(String encoded) throws Exception {
        if (encoded == null || encoded.isBlank()) {
            return "";
        }
        byte[] all = Base64.getDecoder().decode(encoded.trim());
        if (all.length <= IV_LEN) {
            throw new IllegalArgumentException("密文长度不足");
        }
        byte[] iv = new byte[IV_LEN];
        System.arraycopy(all, 0, iv, 0, IV_LEN);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
        byte[] pt = c.doFinal(all, IV_LEN, all.length - IV_LEN);
        return new String(pt, StandardCharsets.UTF_8);
    }

    private static SecretKey key() throws Exception {
        SecretKey k = cachedKey;
        if (k != null) {
            return k;
        }
        synchronized (SecureStore.class) {
            if (cachedKey != null) {
                return cachedKey;
            }
            Path dir = keyDir();
            Path file = dir.resolve(".key");
            if (Files.isRegularFile(file)) {
                String b64 = Files.readString(file, StandardCharsets.UTF_8).trim();
                if (!b64.isEmpty()) {
                    cachedKey = new SecretKeySpec(Base64.getDecoder().decode(b64), "AES");
                    return cachedKey;
                }
            }
            KeyGenerator gen = KeyGenerator.getInstance("AES");
            gen.init(256);
            SecretKey generated = gen.generateKey();
            Files.createDirectories(dir);
            Files.writeString(file, Base64.getEncoder().encodeToString(generated.getEncoded()),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            restrictPermissions(file);
            cachedKey = generated;
            return cachedKey;
        }
    }

    // 配置文件目录：config/bcd-llm
    static Path keyDir() throws IOException {
        return net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve("bcd-llm");
    }

    // 尽力收紧权限（POSIX 上设 600；Windows 上依赖用户目录 ACL，这里只清只读位）
    private static void restrictPermissions(Path file) {
        try {
            java.io.File f = file.toFile();
            f.setReadable(false, false);
            f.setReadable(true, true);
            f.setWritable(false, false);
            f.setWritable(true, true);
        } catch (Throwable ignored) {
            // 平台不支持时保持默认权限
        }
    }
}
