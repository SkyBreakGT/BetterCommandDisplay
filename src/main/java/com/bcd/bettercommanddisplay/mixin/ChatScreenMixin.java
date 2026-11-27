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
    // 上一次单击填入的条目：填入后候选列表会刷新，双击按此兜底执行第一次点击的条目
    private static String lastClickKey = null;
    // 面板条目按下的挂起点击：释放时未拖动才当作单击/双击，拖走的当作聊天选区
    private static String pendingClickKey = null;
    private static double pendingClickX, pendingClickY;
    // 实时语法检查去重：输入变化才重新解析，避免每帧解析指令树
    private static String lastLiveParseInput = null;
    // 自动保存草稿：关闭聊天时未发送的输入存这里，下次打开恢复；成功发送的消息不留草稿
    private static String savedDraft = "";
    private static boolean draftSent = false;
    // FCL/安卓长按右键：触摸按下时间与位置，超过 500ms 且位移小则当作右键呼出菜单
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
            // 打开聊天时两个浮动框默认显示
            BcdFloatPanels.onChatOpen();
            // 突破原版 256 字上限（须先于草稿恢复，避免长草稿被截断）
            this.input.setMaxLength(BcdConfig.INPUT_MAX_LENGTH.get());
            // 恢复上次未发出的草稿；按 / 打开且草稿不是指令时不覆盖命令模式意图
            if (BcdConfig.DRAFT_PERSIST.get() && !savedDraft.isEmpty()) {
                String cur = this.input.getValue();
                if (cur.isEmpty() || (cur.equals("/") && savedDraft.startsWith("/"))) {
                    this.input.setValue(savedDraft);
                    this.input.setCursorPosition(savedDraft.length());
                    this.input.setHighlightPos(savedDraft.length());
                    BetterCommandDisplay.LOGGER.info("[BCD] 恢复聊天草稿（{} 字符）", savedDraft.length());
                }
            }
            // 输入框默认贴屏底时整体上移，腾出正下方一行给翻译条（原版建议/报错条经
            // CommandSuggestionsMixin 同步跟随，保持贴输入框上方）；其它聊天模组（如更好的聊天框）
            // 已移动过输入框时尊重现状，不叠加位移。渲染帧还会再强制校正一次，防止被其它模组覆盖
            int beforeY = this.input.getY();
            if (BcdConfig.INPUT_LIFT.get() && beforeY >= this.height - 12) {
                this.input.setY(this.height - 12 - BcdHudOverlay.INPUT_LIFT);
            }
            BcdHudOverlay.resetLayerLog();
            BetterCommandDisplay.LOGGER.info("[BCD] 聊天界面初始化：输入框 Y {} -> {}，界面高 {}，翻译条开关 {}",
                    beforeY, this.input.getY(), this.height, BcdConfig.ENABLE_HINTS.get());
        } catch (Throwable e) {
            // 附加初始化失败时保留原版聊天界面，不影响打字
            BetterCommandDisplay.LOGGER.warn("[BCD] 聊天界面附加初始化失败（已跳过）：{}", e.toString());
        }
    }

    @Inject(method = "removed", at = @At("HEAD"))
    private void bcd$onRemoved(CallbackInfo ci) {
        pendingClickKey = null;
        lastLiveParseInput = null;
        touchDownTime = 0;
        longPressTriggered = false;
        // 关闭瞬间留草稿：成功发送的消息不恢复；空输入清掉旧草稿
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

    // 消息成功发送（含指令）后标记，removed 时不再把已发送内容存成草稿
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
            // 服务器会把以 / 开头的聊天当指令执行，改写为全角斜杠才能作为纯文本发出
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

    // 强制功能：默认关。开了 FORCE_EXECUTE 时直接向服务器发指令包，
    // 绕过其它模组对 ClientChatEvent 的取消拦截
    @Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
    private void bcd$forceExecute(String message, boolean sendMessage, CallbackInfoReturnable<Boolean> cir) {
        if (!sendMessage || message == null || message.isEmpty()) {
            return;
        }
        // 客户端指令：只拦截 #bcd ...，其它 # 前缀（Baritone 等）完全放行
        String trimmed = message.trim();
        if (trimmed.regionMatches(true, 0, "#bcd", 0, 4)
                && (trimmed.length() == 4 || trimmed.charAt(4) == ' ')) {
            bcd$handleClientCommand(trimmed.substring(4).trim());
            this.minecraft.setScreen(null);
            cir.setReturnValue(true);
            return;
        }
        // 宏录制：记录玩家正常发送的指令（普通聊天在录制器内部被过滤）
        BcdMacroRecorder.record(message);
        boolean force = BcdConfig.FORCE_EXECUTE.get();
        if (!force) {
            return;
        }
        // 走原版 sendCommand / sendChat：不经过 Forge 的 ClientChatEvent，其它模组无法取消，
        // 同时自动处理聊天签名，不会出现手写包字段缺失的越界异常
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

    // #bcd 客户端指令：不发给服务器；#bcd reset 重置浮动框位置，#bcd ui <码> 导入主题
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

    // /kill 衍生已移除：原版 `/kill @e` 本身就能做到，客户端不需要再代理这条指令

    @Inject(method = "keyPressed(III)Z", at = @At("HEAD"), cancellable = true)
    private void bcd$onKey(int key, int scan, int mod, CallbackInfoReturnable<Boolean> cir) {
        // 过滤行聚焦时按键优先交给搜索浮动框（退格删词、回车/ESC 取焦），不透传聊天输入框
        if (BcdFloatPanels.filterKey(key)) {
            cir.setReturnValue(true);
            return;
        }
        // Ctrl+Enter：呼出专注模式多行编辑器（v7.0 §3.4）。
        // 提交时把多行压缩成单行写回输入框，不改变原版发送路径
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
        // 粘贴清洗：剔除零宽字符/换行、全角斜杠转半角；只有确实清洗过才接管，否则走原版粘贴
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
                // 剪贴板不可用时交给原版
            }
        }
        // Alt+Enter：不管其它模组怎么拦截回车，直接把当前输入按原始指令包发出去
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
            // 解析词库是磁盘活，交给统一的后台单线程池执行：
            // 连按快捷键时不会堆积一串线程，也不会让聊天界面卡这一下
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
                    // 游戏正在关闭时 execute 会失败，忽略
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
        // 有选区时优先复制选区，否则走输入框原版行为。
        // 只有聊天输入框持有焦点时才处理：ChatScreen 子类（第三方聊天增强）可能有自己的输入组件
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
        // Ctrl+N：打开图形化 NBT 生成器（只填最常用的名称/附魔，复杂 NBT 仍可手写）
        if (Screen.hasControlDown() && key == GLFW.GLFW_KEY_N
                && this.input.isFocused() && !BcdFloatPanels.isFilterFocused()) {
            BetterCommandDisplay.LOGGER.info("[BCD] 快捷键：打开 NBT 生成器");
            this.minecraft.setScreen(new BcdNbtGeneratorScreen(this));
            cir.setReturnValue(true);
            return;
        }
        // # 指令的方向键导航（在 TAB 之前处理，避免方向键被输入框吃掉）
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
            // # 指令优先用自定义建议列表的选中项，没有再退回首个候选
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
                // 只有指令输入下补出的候选才保证 / 前缀，普通聊天词不允许被变成指令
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
        // 聊天左上角「宏/收藏」按钮：打开宏列表（原版 ChatScreen 不渲染子控件，所以自绘自判点击）
        if (mx >= 4 && mx < 60 && my >= 4 && my < 20) {
            this.minecraft.setScreen(new com.bcd.bettercommanddisplay.client.BcdMacroScreen(
                    com.bcd.bettercommanddisplay.client.BcdChatScreen.restore((ChatScreen) (Object) this)));
            cir.setReturnValue(true);
            return;
        }
        // 点击 # 建议列表中的条目：直接填入输入框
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
        // 左键点击翻译条 = 点击复制：清洗后写剪贴板并给音效/Toast（PC 与安卓触屏一致）
        if (BcdHudOverlay.translateBarHit(mx, my)) {
            String v = this.input.getValue().trim();
            if (!v.isEmpty()) {
                BcdCopy.copy(v, true);
                cir.setReturnValue(true);
                return;
            }
        }
        // FCL/安卓触摸按下：记录起点供长按右键判定（PC 端不启用，避免误触）
        if (BcdPerf.isAndroid()) {
            touchDownTime = System.currentTimeMillis();
            touchDownX = mx;
            touchDownY = my;
            longPressTriggered = false;
        }
        // 双击判定基于两次"释放落定"的时间与位置（落定时才更新 lastClick*，见 resolvePendingClick）
        boolean doubleClick = System.currentTimeMillis() - lastClickTime < 350
                && Math.abs(mx - lastClickX) < 6 && Math.abs(my - lastClickY) < 6;

        // 浮动框（搜索/报错）层级最高，优先消费点击：标题栏拖拽、关闭、条目
        if (BcdFloatPanels.handleClick(mx, my, button, this.input)) {
            cir.setReturnValue(true);
            return;
        }

        // NBT 结构面板：点击标签把 Tag: 插入输入框末尾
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

        // 面板条目按下只记录挂起点击：原点释放才算单击填入/双击执行，
        // 按住拖走的按聊天选区处理——复制聊天文字不会再误触填入而打断指令补全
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

        // 带链接的消息交给原版处理，不进选区
        var style = this.minecraft.gui.getChat().getClickedComponentStyleAt(mx, my);
        if (style != null && style.getClickEvent() != null) {
            BcdChatSelection.clear();
            return;
        }
        // 第三方聊天界面（ChatScreen 子类）追加的按钮/输入框优先：点在其上不启动聊天选区
        if (bcd$otherWidgetAt(mx, my)) {
            return;
        }
        // 只记录选区起点供拖拽，不吞掉按压事件：原版指令建议面板叠在聊天文本区上方，
        // 吞按压会导致原版建议无法点击；拖拽选区由渲染帧 pollDrag 物理按键完成，不依赖吞事件
        if (BcdConfig.DRAG_SELECT_COPY.get()) {
            BcdChatSelection.begin(this.minecraft.gui.getChat(), mx, my);
        }
    }

    private void fillToken(String key) {
        BcdFloatPanels.fillToken(this.input, key);
    }

    // 右键菜单入口：翻译条给运行/复制项，搜索框条目给快捷编辑，其余给跟随内容的通用菜单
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
        // 第三方 ChatScreen 子类追加的控件优先响应右键，避免把它们的按钮点击吞成我们的菜单
        if (bcd$otherWidgetAt(mx, my)) {
            return false;
        }
        this.minecraft.setScreen(new BcdContextMenu(this, this.input.getValue(),
                (int) mx, (int) my, BcdHudOverlay.hitTest(mx, my)));
        return true;
    }

    // 当前坐标是否落在聊天输入框以外的子控件上（第三方聊天增强常用追加按钮/搜索框）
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
            // 取不到子控件列表时按“不是第三方控件”处理，保持原行为
        }
        return false;
    }

    // FCL/安卓长按右键检测：按下超过 500ms 且位移小于 12px 时呼出右键菜单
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

    // 翻译条与浮动框画在聊天界面渲染完成之后：保证盖在聊天记录、输入框与原版补全面板之上
    @Inject(method = "render", at = @At("TAIL"))
    private void bcd$renderOverlay(GuiGraphics g, int mx, int my, float pt, CallbackInfo ci) {
        try {
            // # 指令建议列表：输入以 # 开头时从词库取候选并渲染（原版不支持 # 补全）
            String inp = this.input.getValue();
            BcdHashSuggestions.refresh(inp);
            if (BcdHashSuggestions.isOpen()) {
                BcdHashSuggestions.render(g, (ChatScreen) (Object) this);
            }
            BcdHudOverlay.renderChatLayer(g);
            bcd$macroButton(g, mx, my);
            BcdMacroRecorder.renderHud(g);
            bcd$dangerHover(g, mx, my);
            bcd$resolvePendingClick(mx, my);
            bcd$checkLongPress(mx, my);
            bcd$liveParseCheck();
        } catch (Throwable e) {
            // 附加覆盖层出错不能中断原版聊天渲染，否则整局游戏会被打成崩溃
            BetterCommandDisplay.LOGGER.warn("[BCD] 聊天覆盖层渲染失败（已跳过本帧）：{}", e.toString());
        } finally {
            // 本帧原版建议矩形已消费完毕，清理避免残留到建议隐藏后的帧
            BcdVanillaSuggestions.endFrame();
        }
    }

    // 聊天界面左上角的「宏/收藏」按钮：自绘，保证叠在聊天文本之上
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
            // 绘制失败只影响按钮外观
        }
    }

    // 危险点击事件悬停警告：网页链接与“点击执行指令”类消息在鼠标旁红字提示，
    // 防止在公共服误点他人消息里的 ClickEvent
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
            // 悬停警告失败不能影响聊天渲染
        }
    }

    // 实时语法检查：输入以 / 开头时用客户端指令树解析当前输入（与原版补全同源），
    // 用原版 getParseException 取最佳报错并按原版本地化格式生成文本（与红条完全同文本、随游戏语言），
    // 实时进入报错面板；输入未变化不重复解析，语法修复或离开指令模式时移除实时条目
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
            // 原版同款：单异常直取、多异常按上下文合成未知指令/未知参数，输入完整解析时返回 null
            CommandSyntaxException error = Commands.getParseException(parse);
            if (error != null) {
                // 复刻原版 CommandSuggestions.getExceptionMessage 的本地化格式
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
            // 解析失败不影响聊天输入
        }
    }

    // 挂起点击落定：鼠标松开时未拖动才算单击/双击（渲染帧轮询物理按键，聊天界面收不到 mouseReleased）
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
            // 按住拖走的：选区已由拖拽更新，保留高亮供 Ctrl+C，不当作点击
            return;
        }
        // 双击执行关掉时，双击等同单击
        if (doubleClick && BcdConfig.DOUBLE_CLICK_EXECUTE.get()) {
            lastClickKey = null;
            if (BcdMacroExecutor.isMacroKey(key)) {
                if (BcdMacroExecutor.executeByKey(key)) {
                    this.minecraft.setScreen(null);
                    return;
                }
            } else if (key.startsWith("/") && !key.contains("<")
                    && this.minecraft.player != null) {
                // 只有 <...> 是词库模板占位符；@s 等是选择器，属于可执行指令，不能拦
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
            // 单击只填入，不收起
        }
        BcdChatSelection.clear();
    }

    // 原版那条深色底栏是写死画在屏底（height-14 ~ height-2）的，与输入框坐标无关。
    // 只挪输入框会看到文字悬空、底栏留在原处，看起来像"输入栏位置没变"。
    // 这里把底栏整条抬高（上沿和下沿都改），否则只有上沿移动会让底栏越拉越高，
    // 屏幕底部留下一整条黑边，翻译条也会落在这条黑边上，看起来像"黑框 + 错位"。
    // 用 @ModifyArg 只改 y：@Redirect 是独占注入，与其它聊天模组重定向同一处会启动崩溃
    @ModifyArg(method = "render", index = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V"))
    private int bcd$liftInputBackground(int y1) {
        if (!BcdConfig.INPUT_LIFT.get()) {
            return y1;
        }
        int lift = Math.max(0, (this.height - 12) - this.input.getY());
        // 只抬底栏那一次（上沿正好等于原版写死的 height-14），其它 fill 原样绘制
        return lift > 0 && y1 == this.height - 14 ? y1 - lift : y1;
    }

    // 与上一条配对：底栏下沿（height-2）同步抬高，整条底栏跟着输入框一起上移
    @ModifyArg(method = "render", index = 3, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V"))
    private int bcd$liftInputBackgroundBottom(int y2) {
        if (!BcdConfig.INPUT_LIFT.get()) {
            return y2;
        }
        int lift = Math.max(0, (this.height - 12) - this.input.getY());
        return lift > 0 && y2 == this.height - 2 ? y2 - lift : y2;
    }

    // 鼠标悬停在浮动框上时屏蔽原版补全面板的悬浮提示（把传给它的 X 坐标改到屏幕外即可脱离所有条目）
    // 不用 @ModifyArgs：该注入器会生成 synthetic Args 类，在 mixin-booster / Connector 环境下会触发
    // NoClassDefFoundError: org/spongepowered/asm/synthetic/args/Args$N 导致游戏崩溃
    @ModifyArg(method = "render", index = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions;render(Lnet/minecraft/client/gui/GuiGraphics;II)V"))
    private int bcd$maskVanillaHover(int mouseX) {
        return BcdFloatPanels.blocksVanillaHoverNow() ? -1 : mouseX;
    }
}
