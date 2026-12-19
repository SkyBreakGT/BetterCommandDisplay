package com.bcd.llmaddon;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.ZipFile;

final class OrtConflict {
    private static final String[] KNOWN_HOSTS = {"verity", "sherpa_onnx", "sherpaonnx"};

    private static String source;
    private static boolean checked;

    private OrtConflict() {
    }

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

    static synchronized void reset() {
        checked = false;
        source = null;
    }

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
        String known = knownHost();
        if (known != null) {
            return known;
        }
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
        }
        return null;
    }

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
        }
        return false;
    }
}
