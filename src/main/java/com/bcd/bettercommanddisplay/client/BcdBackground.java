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

// 浮动框自定义背景图：读取 config/bettercommanddisplay/background.png（开关 backgroundImage）。
// 惰性加载并缓存；invalidate() 丢弃缓存下次重新读盘
public final class BcdBackground {
    private static final Path FILE = FMLPaths.CONFIGDIR.get()
            .resolve("bettercommanddisplay").resolve("background.png");
    private static ResourceLocation tex = null;
    private static int texW = 0, texH = 0;
    private static boolean attempted = false;
    private static int counter = 0;

    private BcdBackground() {
    }

    // 可用时返回纹理（及尺寸），未开启/文件缺失/读取失败返回 null
    public static ResourceLocation texture() {
        if (!BcdConfig.BACKGROUND_IMAGE.get()) {
            return null;
        }
        return forceTexture();
    }

    // 忽略 backgroundImage 开关直接取图：配置界面用 configBgImage 独立开关
    public static ResourceLocation forceTexture() {
        // 低配/安卓：背景图占显存又拖慢每帧 blit，性能模式下直接不加载
        if (BcdPerf.lowEnd()) {
            return null;
        }
        // 渲染管线被替换（Sodium/Rubidium/VulkanMod 等）时，自定义纹理 blit
        // 在少数驱动/着色器组合下会花屏，渲染兼容模式下直接关闭背景图
        if (BcdCompat.useRenderSafeMode()) {
            return null;
        }
        if (!attempted) {
            attempted = true;
            // 图片解码（NativeImage.read）是 CPU 密集操作，放后台线程；
            // 解码完成后再切回主线程注册纹理，渲染线程期间拿到 null 即无背景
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
        // 旧纹理不释放会一直占显存，换图/重载配置后越积越多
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
                // 读流必须关闭；DynamicTexture 接管的是 NativeImage，不是这个流
                try (java.io.InputStream in = Files.newInputStream(FILE)) {
                    img = NativeImage.read(in);
                }
                // 内存红线：位图占 宽*高*4 字节，解码后再检查一次，不够就释放
                if (!BcdMemoryGuard.allowImageDecode(img.getWidth(), img.getHeight())) {
                    BcdMemoryGuard.reportSkip("背景图解码",
                            (long) img.getWidth() * img.getHeight() * 4 / (1024 * 1024));
                    img.close();
                    return;
                }
                final NativeImage finalImg = img;
                final int w = img.getWidth();
                final int h = img.getHeight();
                // 纹理注册必须在主线程（渲染线程）做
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
