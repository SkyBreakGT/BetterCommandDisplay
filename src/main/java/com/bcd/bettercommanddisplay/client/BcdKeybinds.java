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

// 快捷键都注册在原版"选项→控制→按键绑定"里，玩家可自行改键
@Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class BcdKeybinds {
    private static final String CATEGORY = "key.categories.bcd";

    // 默认修饰键用 Alt：原版冲突检测只比主键位、不看修饰键，Ctrl 会被判成与疾跑冲突、E 与物品栏冲突，
    // 按键绑定界面整排标红。Alt+R/O/G/B 与原版默认键位没有重叠，E 换成 G 也是为此
    public static final KeyMapping RELOAD = new KeyMapping("key.bcd.reload", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, CATEGORY);
    public static final KeyMapping SETTINGS = new KeyMapping("key.bcd.settings", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, CATEGORY);
    public static final KeyMapping TOGGLE_ERROR = new KeyMapping("key.bcd.toggle_error", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY);
    public static final KeyMapping TOGGLE_SEARCH = new KeyMapping("key.bcd.toggle_search", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY);
    // 强制唤出聊天输入栏：默认未绑定；无论当前在哪个界面都直接顶掉，优先级最高
    public static final KeyMapping FORCE_CHAT = new KeyMapping("key.bcd.force_chat", KeyConflictContext.UNIVERSAL,
            KeyModifier.NONE, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, CATEGORY);
    // 指令文本化：把聊天框当前内容转成可点击的富文本发到本地聊天，点击可重新填入输入框
    public static final KeyMapping TEXTIFY = new KeyMapping("key.bcd.textify", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_T, CATEGORY);
    // 宏列表：新建/删除/执行/重命名（列表内 F2 重命名）
    public static final KeyMapping MACROS = new KeyMapping("key.bcd.macros", KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, CATEGORY);

    private BcdKeybinds() {
    }

    // 原版 matches 只比主键位、不看修饰键，聊天里打 r/o/e/b 就会触发快捷键。
    // isActiveAndMatches 会按 KeyConflictContext 校验修饰键是否真的按着。
    public static boolean triggered(KeyMapping mapping, int keyCode, int scanCode) {
        return mapping.isActiveAndMatches(InputConstants.getKey(keyCode, scanCode));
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
        // 先清掉当前界面再开聊天：部分模组会在自己的 Screen 里拦截 setScreen，
        // 先置 null 让清理逻辑跑完再挂载 ChatScreen，能多绕过一层禁用。
        // 记录来源界面：从设置/词库页面强制唤出时，关闭聊天回到原页面而不是直接回游戏
        Screen prev = mc.screen;
        Screen back = prev instanceof ChatScreen ? null : prev;
        // 可配置直接以 / 开头（命令模式），便于唤出后立即输指令
        String initial = BcdConfig.FORCE_CHAT_COMMAND.get() ? "/" : "";
        try {
            mc.setScreen(null);
            mc.setScreen(back != null ? new BcdChatScreen(initial, back) : new ChatScreen(initial));
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：强制唤出聊天输入栏{}", back != null ? "（可返回来源界面）" : "");
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 强制唤出聊天失败：{}", e.toString());
        }
    }

    // 运行时触发：无界面时走每帧轮询；有界面时走界面按键前置事件（最高优先级，直接顶掉当前界面）
    @Mod.EventBusSubscriber(modid = BetterCommandDisplay.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static final class Runtime {
        private static boolean migrated = false;

        private Runtime() {
        }

        // 旧版默认是 Ctrl+R/O/E/B，options.txt 里已存着这四组值，改默认值对老玩家不生效。
        // 只在"仍是旧的默认键"时迁移一次，玩家自己改过的键不动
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
                // 无界面（正常游玩）时 Alt+O 直接打开设置；有界面时由 ScreenEvent 处理，避免重复打开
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
                // 快捷键处理是增强功能，任何异常都不能影响主循环
            }
        }

        @SubscribeEvent
        public static void onScreenKey(ScreenEvent.KeyPressed.Pre event) {
            // 词库和界面无关，任何界面都能重载（设置界面顶部也提示 Alt+R）
            if (triggered(RELOAD, event.getKeyCode(), event.getScanCode())) {
                BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：重载词库（界面 {}）",
                        Minecraft.getInstance().screen == null ? "无"
                                : Minecraft.getInstance().screen.getClass().getSimpleName());
                // 解析词库是磁盘活，后台线程执行，别让主线程卡这一下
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
            // 设置界面任意界面可用：把当前界面记为来源，完成/ESC 后原样返回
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
            // 宏列表：任何界面都能打开，关闭后回到来源界面
            if (triggered(MACROS, event.getKeyCode(), event.getScanCode())) {
                Minecraft mc = Minecraft.getInstance();
                if (!(mc.screen instanceof BcdMacroScreen)) {
                    mc.setScreen(new BcdMacroScreen(mc.screen));
                }
                event.setCanceled(true);
                return;
            }
            // 指令文本化：把聊天框当前内容转成可点击的富文本发到本地聊天（不发给服务器），
            // 点击该文本会用 SUGGEST_COMMAND 把内容重新填回输入框，方便在多人聊天里分享指令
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
