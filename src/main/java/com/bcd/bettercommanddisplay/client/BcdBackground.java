package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;

public final class BcdBackground {
    private static final Path FILE = FMLPaths.CONFIGDIR.get()
            .resolve("bettercommanddisplay").resolve("background.png");
    private static ResourceLocation tex = null;
    private static int texW = 0, texH = 0;
    private static boolean attempted = false;
    private static int counter = 0;

    private BcdBackground() {
    }

    public static ResourceLocation texture() {
        if (!BcdConfig.BACKGROUND_IMAGE.get()) {
            return null;
        }
        return forceTexture();
    }

    public static ResourceLocation forceTexture() {
        if (BcdPerf.lowEnd()) {
            return null;
        }
        if (BcdCompat.useRenderSafeMode()) {
            return null;
        }
        if (!attempted) {
            attempted = true;
            loadAsync();
        }
        return tex;
    }

    public static int width() {
        return texW;
    }

    public static int height() {
        return texH;
    }

    public static Path file() {
        return FILE;
    }

    public static void invalidate() {
        attempted = false;
        release();
    }

    private static void release() {
        if (tex != null) {
            Minecraft.getInstance().getTextureManager().release(tex);
            tex = null;
        }
        texW = 0;
        texH = 0;
    }

    private static void loadAsync() {
        BcdExecutors.runIo(() -> {
            NativeImage img = null;
            try {
                if (!Files.exists(FILE)) {
                    BetterCommandDisplay.LOGGER.info("[BCD] 背景图 {} 不存在，使用默认纯色背景", FILE);
                    return;
                }
                if (Files.size(FILE) > 32L * 1024 * 1024) {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 背景图超过 32 MiB，已忽略：{}", FILE);
                    return;
                }
                try (java.io.InputStream in = Files.newInputStream(FILE)) {
                    img = NativeImage.read(in);
                }
                if (!BcdMemoryGuard.allowImageDecode(img.getWidth(), img.getHeight())) {
                    BcdMemoryGuard.reportSkip("背景图解码",
                            (long) img.getWidth() * img.getHeight() * 4 / (1024 * 1024));
                    img.close();
                    return;
                }
                final NativeImage finalImg = img;
                final int w = img.getWidth();
                final int h = img.getHeight();
                Minecraft.getInstance().execute(() -> {
                    try {
                        DynamicTexture dyn = new DynamicTexture(finalImg);
                        release();
                        tex = Minecraft.getInstance().getTextureManager().register("bcd_bg_" + (counter++), dyn);
                        texW = w;
                        texH = h;
                        BetterCommandDisplay.LOGGER.info("[BCD] 背景图已加载：{}x{}", texW, texH);
                    } catch (Exception e) {
                        finalImg.close();
                        BetterCommandDisplay.LOGGER.warn("[BCD] 背景图纹理注册失败：{}", e.toString());
                    }
                });
            } catch (Exception e) {
                if (img != null) {
                    img.close();
                }
                BetterCommandDisplay.LOGGER.warn("[BCD] 背景图读取失败：{}", e.toString());
            }
        });
    }
}
