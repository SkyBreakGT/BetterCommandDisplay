package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import javax.imageio.ImageIO;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;

public final class BcdBackgroundPicker {
    private BcdBackgroundPicker() {
    }

    public static void pick() {
        if (BcdPerf.isAndroid()) {
            notify(Component.translatable("message.bcd.bg_android"));
            BcdPlatform.openFolder(BcdBackground.file().getParent());
            return;
        }
        Thread t = new Thread(BcdBackgroundPicker::pickOnDesktop, "BCD-BgPicker");
        t.setDaemon(true);
        t.start();
    }

    private static void pickOnDesktop() {
        try {
            FileDialog dialog = new FileDialog((Frame) null, "选择背景图", FileDialog.LOAD);
            dialog.setFilenameFilter((dir, name) -> {
                String n = name.toLowerCase(java.util.Locale.ROOT);
                return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg");
            });
            dialog.setVisible(true);
            String dir = dialog.getDirectory();
            String name = dialog.getFile();
            dialog.dispose();
            if (dir == null || name == null) {
                return;
            }
            File src = new File(dir, name);
            if (!sizeOk(src)) {
                notify(Component.translatable("message.bcd.bg_failed"));
                return;
            }
            BufferedImage img = ImageIO.read(src);
            if (img == null) {
                notify(Component.translatable("message.bcd.bg_failed"));
                return;
            }
            Files.createDirectories(BcdBackground.file().getParent());
            ImageIO.write(img, "png", BcdBackground.file().toFile());
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                BcdConfig.BACKGROUND_IMAGE.set(true);
                BcdConfig.SPEC.save();
                BcdBackground.invalidate();
                notify(Component.translatable("message.bcd.bg_set"));
                BetterCommandDisplay.LOGGER.info("[BCD] 背景图已替换：{}x{}", img.getWidth(), img.getHeight());
            });
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 选择背景图失败：{}", e.toString());
            notify(Component.translatable("message.bcd.bg_failed"));
        }
    }

    private static final int MAX_EDGE = 8192;
    private static final long MAX_PIXELS = 16_000_000L;

    private static boolean sizeOk(File src) {
        try (javax.imageio.stream.ImageInputStream iis = ImageIO.createImageInputStream(src)) {
            if (iis == null) {
                return false;
            }
            java.util.Iterator<javax.imageio.ImageReader> it = ImageIO.getImageReaders(iis);
            if (!it.hasNext()) {
                return false;
            }
            javax.imageio.ImageReader reader = it.next();
            try {
                reader.setInput(iis, true, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                return w > 0 && h > 0 && w <= MAX_EDGE && h <= MAX_EDGE && (long) w * h <= MAX_PIXELS;
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 背景图尺寸检查失败：{}", e.toString());
            return false;
        }
    }

    private static void notify(Component msg) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.displayClientMessage(msg, false);
            }
        });
    }
}
