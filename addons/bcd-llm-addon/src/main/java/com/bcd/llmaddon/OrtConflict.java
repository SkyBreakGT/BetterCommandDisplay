package com.bcd.llmaddon;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.ZipFile;

// ONNX Runtime 原生库冲突检测。
//
// Windows 的加载器按模块基名去重：同一个进程里只能存在一份 onnxruntime.dll。
// 若其它模组已经先加载了自己的 onnxruntime.dll（典型如 Verity 内嵌的 sherpa-onnx），
// 扩展包内置的 onnxruntime4j_jni.dll（1.18.0）会绑定到那份旧的原生库上，
// 轻则 UnsatisfiedLinkError，重则访问违例直接把客户端打崩。
//
// 因此加载模型前先探测：发现别人也带 onnxruntime.dll 就停用语义检索并给出提示，
// 宁可不加载，也不能让整个游戏崩掉。可用 JVM 参数 -Dbcd.llm.ignoreOrtConflict=true 强制启用。
final class OrtConflict {
    // 已知会把 onnxruntime.dll 加载进客户端的模组（Verity 的语音/本地引擎依赖 sherpa-onnx）
    private static final String[] KNOWN_HOSTS = {"verity", "sherpa_onnx", "sherpaonnx"};

    private static String source;
    private static boolean checked;

    private OrtConflict() {
    }

    // 返回冲突来源（模组 id 或库名）；null 表示未发现冲突
    static synchronized String detect() {
        if (checked) {
            return source;
        }
        checked = true;
        if (Boolean.getBoolean("bcd.llm.ignoreOrtConflict")) {
            return null;
        }
        source = scan();
        return source;
    }

    // 重载时允许重新探测（例如玩家切换了模组组合）
    static synchronized void reset() {
        checked = false;
        source = null;
    }

    // 仅查已知模组，供主线程 UI 判断（不做 jar 扫描，避免登录时卡一下）
    static String knownHost() {
        try {
            net.minecraftforge.fml.ModList list = net.minecraftforge.fml.ModList.get();
            if (list != null) {
                for (String id : KNOWN_HOSTS) {
                    if (list.isLoaded(id)) {
                        return id;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String scan() {
        // 1) 已知模组：命中即判定冲突，零 IO 开销
        String known = knownHost();
        if (known != null) {
            return known;
        }
        // 2) 通用扫描：直接扫 mods 目录里的 jar（含 jarJar 嵌套包），
        // 不依赖 ModList 的内部类型，避免不同 Forge 版本的 API 差异
        try {
            Path dir = net.minecraftforge.fml.loading.FMLPaths.MODSDIR.get();
            if (dir == null) {
                return null;
            }
            try (var stream = Files.list(dir)) {
                var it = stream.iterator();
                while (it.hasNext()) {
                    Path jar = it.next();
                    String name = jar.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (!name.endsWith(".jar") || name.startsWith("bcd_llm_addon")) {
                        continue;
                    }
                    if (jarProvidesOrt(jar)) {
                        return jar.getFileName().toString();
                    }
                }
            }
        } catch (Throwable ignored) {
            // 扫不了就按「未发现冲突」继续，加载失败仍会被 try-catch 兜住
        }
        return null;
    }

    // 判断某个模组 jar 是否提供 ONNX Runtime 原生库（含 jarJar 嵌套包）
    private static boolean jarProvidesOrt(Path jar) {
        if (jar == null || !Files.isRegularFile(jar)) {
            return false;
        }
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName().toLowerCase(Locale.ROOT);
                if (name.endsWith("onnxruntime.dll")
                        || name.endsWith("libonnxruntime.so")
                        || name.endsWith("libonnxruntime.dylib")
                        || name.contains("sherpa-onnx")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // 读不了就当没有，避免把正常模组误判成冲突源
        }
        return false;
    }
}
