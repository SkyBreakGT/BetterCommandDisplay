package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;

import com.bcd.bettercommanddisplay.client.BcdChatSelection;
import com.bcd.bettercommanddisplay.client.BcdConfigScreen;
import com.bcd.bettercommanddisplay.client.BcdContextMenu;
import com.bcd.bettercommanddisplay.client.BcdCopy;
import com.bcd.bettercommanddisplay.client.BcdErrorPanel;
import com.bcd.bettercommanddisplay.client.BcdExecutors;
import com.bcd.bettercommanddisplay.client.BcdFloatPanels;
import com.bcd.bettercommanddisplay.client.BcdHashSuggestions;
import com.bcd.bettercommanddisplay.client.BcdHudOverlay;
import com.bcd.bettercommanddisplay.client.BcdInputSanitizer;
import com.bcd.bettercommanddisplay.client.BcdKeybinds;
import com.bcd.bettercommanddisplay.client.BcdLog;
import com.bcd.bettercommanddisplay.client.BcdMacroExecutor;
import com.bcd.bettercommanddisplay.client.BcdMacroRecorder;
import com.bcd.bettercommanddisplay.client.BcdNbtPanel;
import com.bcd.bettercommanddisplay.client.BcdNbtGeneratorScreen;
import com.bcd.bettercommanddisplay.client.BcdPerf;
import com.bcd.bettercommanddisplay.client.BcdQuickEditScreen;
import com.bcd.bettercommanddisplay.client.BcdZenScreen;
import com.bcd.bettercommanddisplay.client.BcdVanillaSuggestions;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.client.BcdTextCache;
import com.bcd.bettercommanddisplay.client.BcdThemeShare;
import com.bcd.bettercommanddisplay.suggest.BcdSuggestionEngine;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin extends Screen {
    private static long lastClickTime = 0;
    private static double lastClickX = 0;
    private static double lastClickY = 0;
    private static String lastClickKey = null;
    private static String pendingClickKey = null;
    private static double pendingClickX, pendingClickY;
    private static String lastLiveParseInput = null;
    private static String savedDraft = "";
    private static boolean draftSent = false;
    private static long touchDownTime = 0;
    private static double touchDownX, touchDownY;
    private static boolean longPressTriggered = false;

    @Shadow
    protected EditBox input;

    protected ChatScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void bcd$onInit(CallbackInfo ci) {
        try {
            BcdChatSelection.clear();
            BcdFloatPanels.onChatOpen();
            this.input.setMaxLength(BcdConfig.INPUT_MAX_LENGTH.get());
            if (BcdConfig.DRAFT_PERSIST.get() && !savedDraft.isEmpty()) {
                String cur = this.input.getValue();
                if (cur.isEmpty() || (cur.equals("/") && savedDraft.startsWith("/"))) {
                    this.input.setValue(savedDraft);
                    this.input.setCursorPosition(savedDraft.length());
                    this.input.setHighlightPos(savedDraft.length());
                    BetterCommandDisplay.LOGGER.info("[BCD] 恢复聊天草稿（{} 字符）", savedDraft.length());
                }
            }
            int beforeY = this.input.getY();
            if (BcdConfig.INPUT_LIFT.get() && beforeY >= this.height - 12) {
                this.input.setY(this.height - 12 - BcdHudOverlay.INPUT_LIFT);
            }
            BcdHudOverlay.resetLayerLog();
            BetterCommandDisplay.LOGGER.info("[BCD] 聊天界面初始化：输入框 Y {} -> {}，界面高 {}，翻译条开关 {}",
                    beforeY, this.input.getY(), this.height, BcdConfig.ENABLE_HINTS.get());
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 聊天界面附加初始化失败（已跳过）：{}", e.toString());
        }
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void bcd$onRemoved(CallbackInfo ci) {
        pendingClickKey = null;
        lastLiveParseInput = null;
        touchDownTime = 0;
        longPressTriggered = false;
        if (BcdConfig.DRAFT_PERSIST.get()) {
            if (draftSent) {
                savedDraft = "";
            } else {
                String v = this.input.getValue();
                savedDraft = v == null || v.isEmpty() ? "" : v;
                if (!savedDraft.isEmpty()) {
                    BetterCommandDisplay.LOGGER.info("[BCD] 保存聊天草稿（{} 字符）", savedDraft.length());
                }
            }
        }
        draftSent = false;
        BcdErrorPanel.clearLive();
        BcdChatSelection.clear();
        BcdFloatPanels.onChatClosed();
    }

    @Inject(method = "handleChatInput", at = @At("RETURN"))
    private void bcd$draftOnSent(String message, boolean sendMessage, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) {
            draftSent = true;
        }
    }

    @Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
    private void bcd$escapeAsterisk(String message, boolean sendMessage, CallbackInfoReturnable<Boolean> cir) {
        if (!sendMessage || !BcdConfig.ESCAPE_ASTERISK.get()) {
            return;
        }
        String s = message.trim();
        if (s.startsWith("*/")) {
            BetterCommandDisplay.LOGGER.info("[BCD] 星号转义触发：原输入 {}", s);
            String text = s.substring(1);
            if (text.startsWith("/")) {
                text = "／" + text.substring(1);
            }
            if (!text.isEmpty() && this.minecraft.player != null) {
                this.minecraft.player.connection.sendChat(text);
            }
            draftSent = true;
            this.minecraft.setScreen(null);
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
    private void bcd$forceExecute(String message, boolean sendMessage, CallbackInfoReturnable<Boolean> cir) {
        if (!sendMessage || message == null || message.isEmpty()) {
            return;
        }
        String trimmed = message.trim();
        if (trimmed.regionMatches(true, 0, "#bcd", 0, 4)
                && (trimmed.length() == 4 || trimmed.charAt(4) == ' ')) {
            bcd$handleClientCommand(trimmed.substring(4).trim());
            this.minecraft.setScreen(null);
            cir.setReturnValue(true);
            return;
        }
        BcdMacroRecorder.record(message);
        boolean force = BcdConfig.FORCE_EXECUTE.get();
        if (!force) {
            return;
        }
        try {
            if (trimmed.startsWith("/")) {
                String cmd = trimmed.substring(1);
                this.minecraft.player.connection.sendCommand(cmd);
                BcdLog.command("强制发送指令", cmd);
            } else {
                this.minecraft.player.connection.sendChat(trimmed);
                BcdLog.command("强制发送聊天", trimmed);
            }
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 强制发送失败：{}", e.toString());
        }
        draftSent = true;
        this.minecraft.setScreen(null);
        cir.setReturnValue(true);
    }

    private void bcd$handleClientCommand(String sub) {
        Component msg;
        if (sub.equalsIgnoreCase("reset")) {
            BcdFloatPanels.resetLayout();
            msg = Component.translatable("message.bcd.layout_reset");
        } else if (sub.equalsIgnoreCase("stop")) {
            BcdMacroExecutor.stopAll();
            msg = Component.literal("已停止所有正在执行的宏");
        } else if (sub.regionMatches(true, 0, "ui ", 0, 3)) {
            boolean ok = BcdThemeShare.importCode(sub.substring(3).trim());
            msg = Component.translatable(ok ? "message.bcd.theme_imported" : "message.bcd.theme_import_fail");
        } else {
            msg = Component.translatable("message.bcd.cmd_help");
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 客户端指令 #bcd {} -> {}", sub, BcdLog.masked(msg.getString()));
        if (this.minecraft.player != null) {
            this.minecraft.player.displayClientMessage(msg, false);
        }
    }

    @Inject(method = "keyPressed(III)Z", at = @At("HEAD"), cancellable = true)
    private void bcd$onKey(int key, int scan, int mod, CallbackInfoReturnable<Boolean> cir) {
        if (BcdFloatPanels.filterKey(key)) {
            cir.setReturnValue(true);
            return;
        }
        if (net.minecraft.client.gui.screens.Screen.hasControlDown()
                && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)
                && this.input.isFocused() && BcdConfig.ZEN_MODE.get()) {
            String initial = this.input.getValue();
            this.minecraft.setScreen(new BcdZenScreen(this, initial, v -> {
                this.input.setValue(v);
                this.input.setCursorPosition(v.length());
            }));
            cir.setReturnValue(true);
            return;
        }
        if (net.minecraft.client.gui.screens.Screen.hasControlDown() && key == GLFW.GLFW_KEY_V
                && this.input.isFocused() && !BcdFloatPanels.isFilterFocused()) {
            try {
                String raw = this.minecraft.keyboardHandler.getClipboard();
                String clean = BcdInputSanitizer.clean(raw);
                if (clean != null && !clean.equals(raw)) {
                    this.input.insertText(clean);
                    BetterCommandDisplay.LOGGER.info("[BCD] 粘贴内容已清洗（{} -> {} 字符）", raw.length(), clean.length());
                    cir.setReturnValue(true);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            boolean alt = net.minecraft.client.gui.screens.Screen.hasAltDown();
            if (alt && BcdConfig.FORCE_EXECUTE.get() && this.input.isFocused()) {
                String value = this.input.getValue().trim();
                if (!value.isEmpty() && this.minecraft.player != null) {
                    BcdMacroRecorder.record(value);
                    if (value.startsWith("/")) {
                        this.minecraft.player.connection.sendCommand(value.substring(1));
                        BcdLog.command("Alt+Enter 强制发送", value.substring(1));
                    } else {
                        this.minecraft.player.connection.sendChat(value);
                        BcdLog.command("Alt+Enter 强制发送聊天", value);
                    }
                    this.input.setValue("");
                    draftSent = true;
                    this.minecraft.setScreen(null);
                    cir.setReturnValue(true);
                    return;
                }
            }
        }
        if (BcdKeybinds.triggered(BcdKeybinds.RELOAD, key, scan)) {
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：重载词库");
            BcdExecutors.runLexicon(() -> {
                LexiconManager.reload();
                int count = LexiconManager.snapshot().size();
                Minecraft client = Minecraft.getInstance();
                try {
                    client.execute(() -> {
                        if (client.player != null) {
                            client.player.displayClientMessage(
                                    Component.translatable("message.bcd.reloaded", count), false);
                        }
                    });
                } catch (Throwable ignored) {
                }
            });
            cir.setReturnValue(true);
            return;
        }
        if (BcdKeybinds.triggered(BcdKeybinds.SETTINGS, key, scan)) {
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：打开设置界面");
            this.minecraft.setScreen(new BcdConfigScreen(this));
            cir.setReturnValue(true);
            return;
        }
        if (BcdKeybinds.triggered(BcdKeybinds.TOGGLE_ERROR, key, scan)) {
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：切换报错浮动框");
            BcdFloatPanels.toggleError();
            cir.setReturnValue(true);
            return;
        }
        if (BcdKeybinds.triggered(BcdKeybinds.TOGGLE_SEARCH, key, scan)) {
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：切换搜索浮动框");
            BcdFloatPanels.toggleSearch();
            cir.setReturnValue(true);
            return;
        }
        if (BcdConfig.DRAG_SELECT_COPY.get() && Screen.hasControlDown() && key == GLFW.GLFW_KEY_C
                && this.input.isFocused() && BcdChatSelection.hasSelection()) {
            String text = BcdChatSelection.selectedText(this.minecraft.gui.getChat());
            if (!text.isEmpty()) {
                BetterCommandDisplay.LOGGER.info("[BCD] Ctrl+C 复制选区（{} 字符，终点策略 {}）",
                        text.length(), BcdConfig.COPY_TARGET.get());
                BcdChatSelection.copy(text);
                cir.setReturnValue(true);
                return;
            }
        }
        if (Screen.hasControlDown() && key == GLFW.GLFW_KEY_N
                && this.input.isFocused() && !BcdFloatPanels.isFilterFocused()) {
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：打开 NBT 生成器");
            this.minecraft.setScreen(new BcdNbtGeneratorScreen(this));
            cir.setReturnValue(true);
            return;
        }
        if (this.input.isFocused() && !BcdFloatPanels.isFilterFocused()) {
            String cur = this.input.getValue();
            if (cur.startsWith("#") && BcdHashSuggestions.isOpen()) {
                if (key == GLFW.GLFW_KEY_UP) {
                    BcdHashSuggestions.moveSelection(-1);
                    cir.setReturnValue(true);
                    return;
                }
                if (key == GLFW.GLFW_KEY_DOWN) {
                    BcdHashSuggestions.moveSelection(1);
                    cir.setReturnValue(true);
                    return;
                }
            }
        }
        if (key == GLFW.GLFW_KEY_TAB && BcdConfig.TAB_COMPLETE.get()
                && this.input.isFocused() && !BcdFloatPanels.isFilterFocused()) {
            String value = this.input.getValue();
            String trimmed = value.trim();
            boolean commandInput = trimmed.startsWith("/");
            boolean hashInput = trimmed.startsWith("#");
            if (hashInput && BcdHashSuggestions.isSuppressed()) {
                return;
            }
            if (hashInput && BcdHashSuggestions.isOpen()) {
                String pick = BcdHashSuggestions.acceptSelected();
                if (pick != null) {
                    String completed = BcdSuggestionEngine.applyToken(value, pick);
                    BetterCommandDisplay.LOGGER.info("[BCD] Tab 补全(#)：{} -> {}", value, completed);
                    this.input.setValue(completed);
                    cir.setReturnValue(true);
                    return;
                }
            }
            List<BcdSuggestionEngine.Match> matches = BcdSuggestionEngine.suggest(value);
            if (!matches.isEmpty()) {
                String pick = matches.get(0).key();
                String completed = BcdSuggestionEngine.applyToken(value, pick);
                if (commandInput && !completed.startsWith("/")) {
                    completed = "/" + completed;
                }
                BetterCommandDisplay.LOGGER.info("[BCD] Tab 补全：{} -> {}（候选 {} 条）", value, completed, matches.size());
                this.input.setValue(completed);
                cir.setReturnValue(true);
            }
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void bcd$onMouseClick(double mx, double my, int button, CallbackInfoReturnable<Boolean> cir) {
        if (button == 1) {
            if (!BcdConfig.CONTEXT_MENU.get()) {
                return;
            }
            if (bcd$openContextMenu(mx, my)) {
                cir.setReturnValue(true);
            }
            return;
        }
        if (button != 0) {
            return;
        }
        if (mx >= 4 && mx < 60 && my >= 4 && my < 20) {
            this.minecraft.setScreen(new com.bcd.bettercommanddisplay.client.BcdMacroScreen(
                    com.bcd.bettercommanddisplay.client.BcdChatScreen.restore((ChatScreen) (Object) this)));
            cir.setReturnValue(true);
            return;
        }
        if (this.input.getValue().startsWith("#") && BcdHashSuggestions.isOpen()) {
            int idx = BcdHashSuggestions.hitTest((ChatScreen) (Object) this, mx, my);
            if (idx >= 0) {
                String pick = BcdHashSuggestions.accept(idx);
                if (pick != null) {
                    String completed = BcdSuggestionEngine.applyToken(this.input.getValue(), pick);
                    this.input.setValue(completed);
                    cir.setReturnValue(true);
                    return;
                }
            }
        }
        if (BcdHudOverlay.translateBarHit(mx, my)) {
            String v = this.input.getValue().trim();
            if (!v.isEmpty()) {
                BcdCopy.copy(v, true);
                cir.setReturnValue(true);
                return;
            }
        }
        if (BcdPerf.isAndroid()) {
            touchDownTime = System.currentTimeMillis();
            touchDownX = mx;
            touchDownY = my;
            longPressTriggered = false;
        }
        boolean doubleClick = System.currentTimeMillis() - lastClickTime < 350
                && Math.abs(mx - lastClickX) < 6 && Math.abs(my - lastClickY) < 6;

        if (BcdFloatPanels.handleClick(mx, my, button, this.input)) {
            cir.setReturnValue(true);
            return;
        }

        String tag = BcdConfig.ENABLE_NBT_PANEL.get() ? BcdNbtPanel.hitTag(mx, my) : null;
        if (tag != null) {
            int len = this.input.getValue().length();
            this.input.setCursorPosition(len);
            this.input.setHighlightPos(len);
            this.input.insertText(tag + ":");
            BetterCommandDisplay.LOGGER.info("[BCD] NBT 面板插入标签：{}", tag);
            cir.setReturnValue(true);
            return;
        }

        BcdHudOverlay.RowHit hit = BcdHudOverlay.hitTest(mx, my);
        String pressKey = hit != null && !hit.key().isBlank() ? hit.key()
                : doubleClick && lastClickKey != null && !lastClickKey.isBlank() ? lastClickKey : null;
        if (pressKey != null) {
            pendingClickKey = pressKey;
            pendingClickX = mx;
            pendingClickY = my;
            if (BcdConfig.DRAG_SELECT_COPY.get()) {
                BcdChatSelection.begin(this.minecraft.gui.getChat(), mx, my);
            }
            cir.setReturnValue(true);
            return;
        }

        var style = this.minecraft.gui.getChat().getClickedComponentStyleAt(mx, my);
        if (style != null && style.getClickEvent() != null) {
            BcdChatSelection.clear();
            return;
        }
        if (bcd$otherWidgetAt(mx, my)) {
            return;
        }
        if (BcdConfig.DRAG_SELECT_COPY.get()) {
            BcdChatSelection.begin(this.minecraft.gui.getChat(), mx, my);
        }
    }

    private void fillToken(String key) {
        BcdFloatPanels.fillToken(this.input, key);
    }

    private boolean bcd$openContextMenu(double mx, double my) {
        if (!BcdConfig.CONTEXT_MENU.get()) {
            return false;
        }
        if (BcdHudOverlay.translateBarHit(mx, my)) {
            BetterCommandDisplay.LOGGER.info("[BCD] 右键翻译条：{}", this.input.getValue().trim());
            this.minecraft.setScreen(new BcdContextMenu(this, this.input.getValue(),
                    (int) mx, (int) my, null, this.input.getValue().trim()));
            return true;
        }
        LexiconEntry hitEntry = BcdFloatPanels.searchEntryAt(mx, my);
        if (hitEntry != null) {
            BetterCommandDisplay.LOGGER.info("[BCD] 右键快捷编辑词条：{}", hitEntry.key());
            this.minecraft.setScreen(new BcdQuickEditScreen(this, hitEntry));
            return true;
        }
        if (bcd$otherWidgetAt(mx, my)) {
            return false;
        }
        this.minecraft.setScreen(new BcdContextMenu(this, this.input.getValue(),
                (int) mx, (int) my, BcdHudOverlay.hitTest(mx, my)));
        return true;
    }

    private boolean bcd$otherWidgetAt(double mx, double my) {
        try {
            for (var child : this.children()) {
                if (child == this.input) {
                    continue;
                }
                if (child instanceof net.minecraft.client.gui.components.AbstractWidget w
                        && w.visible
                        && mx >= w.getX() && mx < w.getX() + w.getWidth()
                        && my >= w.getY() && my < w.getY() + w.getHeight()) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void bcd$checkLongPress(int mx, int my) {
        if (!BcdPerf.isAndroid() || touchDownTime == 0 || longPressTriggered) {
            return;
        }
        if (!BcdHudOverlay.isLeftDown()) {
            touchDownTime = 0;
            return;
        }
        long held = System.currentTimeMillis() - touchDownTime;
        double move = Math.hypot(mx - touchDownX, my - touchDownY);
        if (held > 500 && move < 12) {
            longPressTriggered = true;
            touchDownTime = 0;
            BetterCommandDisplay.LOGGER.info("[BCD] 安卓长按呼出右键菜单");
            bcd$openContextMenu(touchDownX, touchDownY);
        }
    }

    @Inject(method = "mouseScrolled(DDD)Z", at = @At("HEAD"), cancellable = true)
    private void bcd$onScroll(double mx, double my, double delta, CallbackInfoReturnable<Boolean> cir) {
        if (this.input.getValue().startsWith("#") && BcdHashSuggestions.isOpen()
                && BcdHashSuggestions.scroll(delta)) {
            cir.setReturnValue(true);
            return;
        }
        if (BcdFloatPanels.handleScroll(mx, my, delta)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void bcd$renderOverlay(GuiGraphics g, int mx, int my, float pt, CallbackInfo ci) {
        try {
            String inp = this.input.getValue();
            if (BcdVanillaSuggestions.current() != null) {
                BcdHashSuggestions.suppressByVanilla();
            } else {
                BcdHashSuggestions.clearSuppressed();
                BcdHashSuggestions.refresh(inp);
                if (BcdHashSuggestions.isOpen()) {
                    BcdHashSuggestions.render(g, (ChatScreen) (Object) this);
                }
            }
            BcdHudOverlay.renderChatLayer(g);
            bcd$macroButton(g, mx, my);
            BcdMacroRecorder.renderHud(g);
            bcd$dangerHover(g, mx, my);
            bcd$resolvePendingClick(mx, my);
            bcd$checkLongPress(mx, my);
            bcd$liveParseCheck();
        } catch (Throwable e) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 聊天覆盖层渲染失败（已跳过本帧）：{}", e.toString());
        } finally {
            BcdVanillaSuggestions.endFrame();
        }
    }

    private void bcd$macroButton(GuiGraphics g, double mx, double my) {
        try {
            int bx = 4;
            int by = 4;
            int bw = 56;
            int bh = 16;
            boolean hover = mx >= bx && mx < bx + bw && my >= by && my < by + bh;
            g.fill(bx, by, bx + bw, by + bh, hover ? 0xCC3A6EA5 : 0xAA1E1E1E);
            g.drawString(com.bcd.bettercommanddisplay.client.BcdFont.get(), "宏/收藏",
                    bx + 4, by + 4, hover ? 0xFFFFFF : 0xD0D0D0, false);
        } catch (Throwable ignored) {
        }
    }

    private void bcd$dangerHover(GuiGraphics g, double mx, double my) {
        try {
            var style = this.minecraft.gui.getChat().getClickedComponentStyleAt(mx, my);
            if (style == null) {
                return;
            }
            var event = style.getClickEvent();
            if (event == null) {
                return;
            }
            String msg;
            if (event.getAction() == net.minecraft.network.chat.ClickEvent.Action.OPEN_URL) {
                msg = BcdTextCache.get("hud.bcd.warn.url");
            } else if (event.getAction() == net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND) {
                msg = BcdTextCache.get("hud.bcd.warn.command");
            } else {
                return;
            }
            int w = com.bcd.bettercommanddisplay.client.BcdFont.get().width(msg) + 8;
            int x = Math.max(2, Math.min((int) mx + 10, this.width - w - 2));
            int y = Math.max(2, Math.min((int) my + 12, this.height - 14));
            g.fill(x, y, x + w, y + 12, 0xC0200000);
            g.drawString(com.bcd.bettercommanddisplay.client.BcdFont.get(), msg, x + 4, y + 2, 0xFF6060, false);
        } catch (Throwable ignored) {
        }
    }

    private void bcd$liveParseCheck() {
        if (!BcdConfig.LIVE_SYNTAX_CHECK.get()) {
            if (lastLiveParseInput != null) {
                lastLiveParseInput = null;
                BcdErrorPanel.clearLive();
            }
            return;
        }
        String text = this.input.getValue().trim();
        if (!text.startsWith("/")) {
            if (lastLiveParseInput != null) {
                lastLiveParseInput = null;
                BcdErrorPanel.clearLive();
            }
            return;
        }
        if (text.equals(lastLiveParseInput)) {
            return;
        }
        lastLiveParseInput = text;
        var conn = this.minecraft.player != null ? this.minecraft.player.connection : null;
        if (conn == null) {
            return;
        }
        try {
            StringReader reader = new StringReader(text);
            reader.skip();
            var parse = conn.getCommands().parse(reader, conn.getSuggestionsProvider());
            CommandSyntaxException error = Commands.getParseException(parse);
            if (error != null) {
                Component comp = ComponentUtils.fromMessage(error.getRawMessage());
                String context = error.getContext();
                String msg = context == null
                        ? comp.getString()
                        : Component.translatable("command.context.parse_error", comp, error.getCursor(), context).getString();
                BcdErrorPanel.addLive(msg, text);
            } else {
                BcdErrorPanel.clearLive();
            }
        } catch (Exception ignored) {
        }
    }

    private void bcd$resolvePendingClick(double mx, double my) {
        if (pendingClickKey == null || BcdHudOverlay.isLeftDown()) {
            return;
        }
        String key = pendingClickKey;
        double px = pendingClickX;
        double py = pendingClickY;
        pendingClickKey = null;
        boolean still = Math.abs(mx - px) < 4 && Math.abs(my - py) < 4;
        long now = System.currentTimeMillis();
        boolean doubleClick = still && now - lastClickTime < 350
                && Math.abs(px - lastClickX) < 6 && Math.abs(py - lastClickY) < 6;
        lastClickTime = now;
        lastClickX = px;
        lastClickY = py;
        if (!still) {
            return;
        }
        if (doubleClick && BcdConfig.DOUBLE_CLICK_EXECUTE.get()) {
            lastClickKey = null;
            if (BcdMacroExecutor.isMacroKey(key)) {
                if (BcdMacroExecutor.executeByKey(key)) {
                    this.minecraft.setScreen(null);
                    return;
                }
            } else if (key.startsWith("/") && !key.contains("<")
                    && this.minecraft.player != null) {
                BetterCommandDisplay.LOGGER.info("[BCD] 双击执行：{}", key);
                this.minecraft.player.connection.sendCommand(key.substring(1));
                this.minecraft.setScreen(null);
            } else {
                BetterCommandDisplay.LOGGER.info("[BCD] 双击填入（含占位符，不可直接执行）：{}", key);
                fillToken(key);
            }
        } else {
            BetterCommandDisplay.LOGGER.debug("[BCD] 单击填入：{}", key);
            fillToken(key);
            lastClickKey = key;
        }
        BcdChatSelection.clear();
    }

    @ModifyArg(method = "render", index = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V"))
    private int bcd$liftInputBackground(int y1) {
        if (!BcdConfig.INPUT_LIFT.get()) {
            return y1;
        }
        int lift = Math.max(0, (this.height - 12) - this.input.getY());
        return lift > 0 && y1 == this.height - 14 ? y1 - lift : y1;
    }

    @ModifyArg(method = "render", index = 3, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V"))
    private int bcd$liftInputBackgroundBottom(int y2) {
        if (!BcdConfig.INPUT_LIFT.get()) {
            return y2;
        }
        int lift = Math.max(0, (this.height - 12) - this.input.getY());
        return lift > 0 && y2 == this.height - 2 ? y2 - lift : y2;
    }

    @ModifyArg(method = "render", index = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions;render(Lnet/minecraft/client/gui/GuiGraphics;II)V"))
    private int bcd$maskVanillaHover(int mouseX) {
        return BcdFloatPanels.blocksVanillaHoverNow() ? -1 : mouseX;
    }
}
