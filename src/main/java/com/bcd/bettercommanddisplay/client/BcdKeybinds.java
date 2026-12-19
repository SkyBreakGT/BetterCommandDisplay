package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class BcdKeybinds {
    private static final String CATEGORY = "key.categories.bcd";

    public static final KeyMapping RELOAD = new KeyMapping("key.bcd.reload", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, CATEGORY);
    public static final KeyMapping SETTINGS = new KeyMapping("key.bcd.settings", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, CATEGORY);
    public static final KeyMapping TOGGLE_ERROR = new KeyMapping("key.bcd.toggle_error", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY);
    public static final KeyMapping TOGGLE_SEARCH = new KeyMapping("key.bcd.toggle_search", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY);
    public static final KeyMapping FORCE_CHAT = new KeyMapping("key.bcd.force_chat", KeyConflictContext.UNIVERSAL,
            KeyModifier.NONE, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, CATEGORY);
    public static final KeyMapping TEXTIFY = new KeyMapping("key.bcd.textify", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_T, CATEGORY);
    public static final KeyMapping MACROS = new KeyMapping("key.bcd.macros", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, CATEGORY);

    private BcdKeybinds() {
    }

    public static boolean triggered(KeyMapping mapping, int keyCode, int scanCode) {
        return mapping.isActiveAndMatches(InputConstants.getKey(keyCode, scanCode));
    }

    private static final KeyMapping[] HOTKEYS = {
            RELOAD, SETTINGS, TOGGLE_ERROR, TOGGLE_SEARCH, FORCE_CHAT, TEXTIFY, MACROS
    };

    public static boolean swallowHotkeyChar(char c) {
        int code = Character.toUpperCase(c);
        if (code >= 0xFF21 && code <= 0xFF3A) {
            code -= 0xFEE0;
        }
        if (code < GLFW.GLFW_KEY_A || code > GLFW.GLFW_KEY_Z) {
            return false;
        }
        boolean ctrl = Screen.hasControlDown();
        boolean shift = Screen.hasShiftDown();
        boolean alt = Screen.hasAltDown();
        for (KeyMapping mapping : HOTKEYS) {
            if (mapping.getKey().getType() != InputConstants.Type.KEYSYM
                    || mapping.getKey().getValue() != code) {
                continue;
            }
            KeyModifier mod = mapping.getKeyModifier();
            boolean active = mod == KeyModifier.ALT ? alt
                    : mod == KeyModifier.CONTROL ? ctrl
                    : mod == KeyModifier.SHIFT ? shift
                    : !ctrl && !shift && !alt;
            if (active) {
                return true;
            }
        }
        return false;
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(RELOAD);
        event.register(SETTINGS);
        event.register(TOGGLE_ERROR);
        event.register(TOGGLE_SEARCH);
        event.register(FORCE_CHAT);
        event.register(TEXTIFY);
        event.register(MACROS);
    }

    private static void openChat() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        Screen prev = mc.screen;
        Screen back = prev instanceof ChatScreen ? null : prev;
        String initial = BcdConfig.FORCE_CHAT_COMMAND.get() ? "/" : "";
        try {
            mc.setScreen(null);
            mc.setScreen(back != null ? new BcdChatScreen(initial, back) : new ChatScreen(initial));
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：强制唤出聊天输入栏{}", back != null ? "（可返回来源界面）" : "");
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 强制唤出聊天失败：{}", e.toString());
        }
    }

    @Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static final class Runtime {
        private static boolean migrated = false;

        private Runtime() {
        }

        private static void migrateOldDefaults() {
            migrated = true;
            remapIfDefault(RELOAD, GLFW.GLFW_KEY_R, GLFW.GLFW_KEY_R);
            remapIfDefault(SETTINGS, GLFW.GLFW_KEY_O, GLFW.GLFW_KEY_O);
            remapIfDefault(TOGGLE_ERROR, GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_G);
            remapIfDefault(TOGGLE_SEARCH, GLFW.GLFW_KEY_B, GLFW.GLFW_KEY_B);
        }

        private static void remapIfDefault(KeyMapping mapping, int oldKey, int newKey) {
            if (mapping.getKeyModifier() != KeyModifier.CONTROL
                    || mapping.getKey().getType() != InputConstants.Type.KEYSYM
                    || mapping.getKey().getValue() != oldKey) {
                return;
            }
            mapping.setKeyModifierAndCode(KeyModifier.ALT, InputConstants.Type.KEYSYM.getOrCreate(newKey));
            BetterCommandDisplay.LOGGER.info("[BCD] 旧默认快捷键 {} 已迁移为 Alt 组合", mapping.getName());
        }

        @SubscribeEvent
        public static void onTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) {
                return;
            }
            try {
                if (!migrated) {
                    migrateOldDefaults();
                }
                while (FORCE_CHAT.consumeClick()) {
                    openChat();
                }
                while (SETTINGS.consumeClick()) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.screen == null && mc.player != null) {
                        mc.setScreen(new BcdConfigScreen(null));
                    }
                }
                while (MACROS.consumeClick()) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.screen == null && mc.player != null) {
                        mc.setScreen(new BcdMacroScreen(null));
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        @SubscribeEvent
        public static void onScreenKey(ScreenEvent.KeyPressed.Pre event) {
            if (triggered(RELOAD, event.getKeyCode(), event.getScanCode())) {
                BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：重载词库（界面 {}）",
                        Minecraft.getInstance().screen == null ? "无"
                                : Minecraft.getInstance().screen.getClass().getSimpleName());
                Thread t = new Thread(() -> {
                    LexiconManager.reload();
                    int count = LexiconManager.snapshot().size();
                    Minecraft client = Minecraft.getInstance();
                    client.execute(() -> {
                        if (client.player != null) {
                            client.player.displayClientMessage(
                                    Component.translatable("message.bcd.reloaded", count), false);
                        }
                    });
                }, "BCD-Relic");
                t.setDaemon(true);
                t.start();
                event.setCanceled(true);
                return;
            }
            if (triggered(SETTINGS, event.getKeyCode(), event.getScanCode())) {
                Minecraft mc = Minecraft.getInstance();
                if (!(mc.screen instanceof BcdConfigScreen)) {
                    BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：打开设置界面（界面 {}）",
                            mc.screen == null ? "无" : mc.screen.getClass().getSimpleName());
                    mc.setScreen(new BcdConfigScreen(mc.screen));
                }
                event.setCanceled(true);
                return;
            }
            if (triggered(FORCE_CHAT, event.getKeyCode(), event.getScanCode())) {
                openChat();
                event.setCanceled(true);
                return;
            }
            if (triggered(MACROS, event.getKeyCode(), event.getScanCode())) {
                Minecraft mc = Minecraft.getInstance();
                if (!(mc.screen instanceof BcdMacroScreen)) {
                    mc.setScreen(new BcdMacroScreen(mc.screen));
                }
                event.setCanceled(true);
                return;
            }
            if (triggered(TEXTIFY, event.getKeyCode(), event.getScanCode())) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.screen instanceof ChatScreenAccessor a) {
                    EditBox box = a.bcd$input();
                    if (box != null) {
                        String text = box.getValue();
                        if (text != null && !text.isBlank()) {
                            MutableComponent comp = Component.literal(text)
                                    .setStyle(Style.EMPTY
                                            .withColor(0x55FFFF)
                                            .withUnderlined(true)
                                            .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, text)));
                            if (mc.player != null) {
                                mc.player.displayClientMessage(comp, false);
                            }
                            event.setCanceled(true);
                        }
                    }
                }
            }
        }
    }
}
