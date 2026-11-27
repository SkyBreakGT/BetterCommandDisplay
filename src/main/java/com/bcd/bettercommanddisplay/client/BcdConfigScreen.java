package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class BcdConfigScreen extends Screen {
    private static int exportIndex = 0;
    // 重制模板级别：0=升级合并（保留释义） 1=重建原版词库 2=重建全部（含服务器快照）
    private static int regenLevel = 0;
    // 释义颜色预设色板，点击即生效
    private static final int[] PALETTE = {0x60E060, 0x55FF55, 0xFFFF55, 0xFFAA00, 0xFF5555, 0xFF55FF,
            0xAA00AA, 0x5555FF, 0x55FFFF, 0x00AAAA, 0x80C8FF, 0xFFFFFF, 0xAAAAAA};
    private final Screen parent;
    // 控件较多，小窗口放不下：控件整体可滚（完成按钮、标题与底部说明固定）
    private final List<AbstractWidget> scrollWidgets = new ArrayList<>();
    private final List<Integer> baseY = new ArrayList<>();
    private double scroll;
    private int top;
    private Button doneButton;
    // 拖拽导入结果：显示几秒后自动消失
    private Component dropStatus;
    private long dropStatusAt;
    private boolean dropOk;

    public BcdConfigScreen(Screen parent) {
        super(Component.translatable("screen.bcd.config.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        scrollWidgets.clear();
        baseY.clear();
        int cx = this.width / 2;
        // 内容区起始 Y：自适应屏幕高度。矮屏（横屏手机）至少 32 保证不顶到标题；
        // 高屏（4K）封顶 64，避免顶部留一大段空白、内容被挤到画面下方
        top = Math.max(32, Math.min(this.height / 4, 64));

        // ── 翻译条 ──
        header("screen.bcd.section_display", cx - 155, top);
        addScroll(toggleButton("screen.bcd.enable_hints", BcdConfig.ENABLE_HINTS.get(), b -> {
            boolean v = !BcdConfig.ENABLE_HINTS.get();
            BcdConfig.ENABLE_HINTS.set(v);
            b.setMessage(label("screen.bcd.enable_hints", v));
        }).bounds(cx - 155, top + 16, 150, 20).build());
        addScroll(new AbstractSliderButton(cx + 5, top + 16, 150, 20,
                Component.empty(), (BcdConfig.HUD_ALPHA.get() - 64) / 191.0) {
            {
                updateMessage();
            }

            @Override
            protected void updateMessage() {
                setMessage(Component.translatable("screen.bcd.alpha", (int) Math.round(this.value * 100)));
            }

            @Override
            protected void applyValue() {
                BcdConfig.HUD_ALPHA.set(64 + (int) Math.round(this.value * 191));
            }
        });
        addScroll(new ColorPreview(cx - 155, top + 40, 310, 16));
        addSwatches(cx, top + 60);

        // ── 指令补全 ──
        header("screen.bcd.section_completion", cx - 155, top + 80);
        addScroll(toggleButton("screen.bcd.suggestion_gloss", BcdConfig.SUGGESTION_GLOSS.get(), b -> {
            boolean v = !BcdConfig.SUGGESTION_GLOSS.get();
            BcdConfig.SUGGESTION_GLOSS.set(v);
            b.setMessage(label("screen.bcd.suggestion_gloss", v));
        }).bounds(cx - 155, top + 96, 150, 20).build());
        addScroll(toggleButton("screen.bcd.client_fallback", BcdConfig.CLIENT_FALLBACK.get(), b -> {
            boolean v = !BcdConfig.CLIENT_FALLBACK.get();
            BcdConfig.CLIENT_FALLBACK.set(v);
            b.setMessage(label("screen.bcd.client_fallback", v));
        }).bounds(cx + 5, top + 96, 150, 20).build());
        int[] maxTiers = {4, 8, 12, 16};
        addScroll(Button.builder(Component.translatable("screen.bcd.max_suggestions", BcdConfig.MAX_SUGGESTIONS.get()), b -> {
            int cur = BcdConfig.MAX_SUGGESTIONS.get();
            int idx = 0;
            for (int i = 0; i < maxTiers.length; i++) {
                if (maxTiers[i] == cur) {
                    idx = i;
                    break;
                }
            }
            int next = maxTiers[(idx + 1) % maxTiers.length];
            BcdConfig.MAX_SUGGESTIONS.set(next);
            b.setMessage(Component.translatable("screen.bcd.max_suggestions", next));
        }).bounds(cx - 155, top + 120, 150, 20).build());
        addToggle("screen.bcd.show_hidden_entities", BcdConfig.SHOW_HIDDEN_ENTITIES, cx + 5, top + 120);

        // ── 搜索 ──
        header("screen.bcd.section_search", cx - 155, top + 146);
        addScroll(toggleButton("screen.bcd.smart_search", BcdConfig.SMART_SEARCH.get(), b -> {
            boolean v = !BcdConfig.SMART_SEARCH.get();
            BcdConfig.SMART_SEARCH.set(v);
            b.setMessage(label("screen.bcd.smart_search", v));
        }).bounds(cx - 155, top + 162, 150, 20).build());
        addScroll(Button.builder(weightModeLabel(), b -> {
            int next = (com.bcd.bettercommanddisplay.suggest.BcdSearchWeights.mode() + 1) % 3;
            BcdConfig.SEARCH_WEIGHT_MODE.set(next);
            // 兼容旧开关：非"匹配度"模式都需要读取权重文件
            BcdConfig.SEARCH_CLICK_WEIGHT.set(next != 0);
            b.setMessage(weightModeLabel());
        }).bounds(cx + 5, top + 162, 150, 20).build());
        addScroll(toggleButton("screen.bcd.panel_anim", BcdConfig.PANEL_ANIMATION.get(), b -> {
            boolean v = !BcdConfig.PANEL_ANIMATION.get();
            BcdConfig.PANEL_ANIMATION.set(v);
            b.setMessage(label("screen.bcd.panel_anim", v));
        }).bounds(cx - 155, top + 186, 150, 20).build());
        addScroll(toggleButton("screen.bcd.bg_image", BcdConfig.BACKGROUND_IMAGE.get(), b -> {
            boolean v = !BcdConfig.BACKGROUND_IMAGE.get();
            BcdConfig.BACKGROUND_IMAGE.set(v);
            BcdBackground.invalidate();
            b.setMessage(label("screen.bcd.bg_image", v));
        }).bounds(cx + 5, top + 186, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.open_background"), b -> {
            BcdPlatform.openFolder(BcdBackground.file().getParent());
        }).bounds(cx + 5, top + 210, 150, 20).build());
        // 原生系统选图：PC 弹文件框，自动转 PNG 并热重载；安卓回退为打开目录提示
        addScroll(Button.builder(Component.translatable("screen.bcd.pick_background"), b ->
                        BcdBackgroundPicker.pick())
                .bounds(cx - 155, top + 210, 150, 20).build());

        // ── 复制 ──
        header("screen.bcd.section_copy", cx - 155, top + 236);
        addScroll(toggleButton("screen.bcd.copy_formatting", BcdConfig.COPY_KEEP_FORMATTING.get(), b -> {
            boolean v = !BcdConfig.COPY_KEEP_FORMATTING.get();
            BcdConfig.COPY_KEEP_FORMATTING.set(v);
            b.setMessage(label("screen.bcd.copy_formatting", v));
        }).bounds(cx - 155, top + 252, 150, 20).build());
        addScroll(toggleButton("screen.bcd.copy_strip_asterisk", BcdConfig.COPY_STRIP_ASTERISK.get(), b -> {
            boolean v = !BcdConfig.COPY_STRIP_ASTERISK.get();
            BcdConfig.COPY_STRIP_ASTERISK.set(v);
            b.setMessage(label("screen.bcd.copy_strip_asterisk", v));
        }).bounds(cx + 5, top + 252, 150, 20).build());
        addScroll(Button.builder(copyTargetLabel(), b -> {
            int v = (BcdConfig.COPY_TARGET.get() + 1) % 3;
            BcdConfig.COPY_TARGET.set(v);
            b.setMessage(copyTargetLabel());
        }).bounds(cx - 155, top + 276, 150, 20).build());

        // ── 聊天 ──
        header("screen.bcd.section_chat", cx - 155, top + 302);
        addScroll(toggleButton("screen.bcd.escape", BcdConfig.ESCAPE_ASTERISK.get(), b -> {
            boolean v = !BcdConfig.ESCAPE_ASTERISK.get();
            BcdConfig.ESCAPE_ASTERISK.set(v);
            b.setMessage(label("screen.bcd.escape", v));
        }).bounds(cx - 155, top + 318, 150, 20).build());
        addScroll(toggleButton("screen.bcd.spam_collapse", BcdConfig.SPAM_COLLAPSE.get(), b -> {
            boolean v = !BcdConfig.SPAM_COLLAPSE.get();
            BcdConfig.SPAM_COLLAPSE.set(v);
            b.setMessage(label("screen.bcd.spam_collapse", v));
        }).bounds(cx + 5, top + 318, 150, 20).build());
        addScroll(toggleButton("screen.bcd.draft_persist", BcdConfig.DRAFT_PERSIST.get(), b -> {
            boolean v = !BcdConfig.DRAFT_PERSIST.get();
            BcdConfig.DRAFT_PERSIST.set(v);
            b.setMessage(label("screen.bcd.draft_persist", v));
        }).bounds(cx - 155, top + 342, 150, 20).build());
        int[] limits = {256, 512, 1024, 2048, 4096};
        addScroll(Button.builder(Component.translatable("screen.bcd.input_max", BcdConfig.INPUT_MAX_LENGTH.get()), b -> {
            int cur = BcdConfig.INPUT_MAX_LENGTH.get();
            int idx = 0;
            for (int i = 0; i < limits.length; i++) {
                if (limits[i] == cur) {
                    idx = i;
                    break;
                }
            }
            int next = limits[(idx + 1) % limits.length];
            BcdConfig.INPUT_MAX_LENGTH.set(next);
            b.setMessage(Component.translatable("screen.bcd.input_max", next));
        }).bounds(cx + 5, top + 342, 150, 20).build());

        // ── 强制功能（默认全关）──
        header("screen.bcd.section_force", cx - 155, top + 368);
        addScroll(toggleButton("screen.bcd.force_execute", BcdConfig.FORCE_EXECUTE.get(), b -> {
            boolean v = !BcdConfig.FORCE_EXECUTE.get();
            BcdConfig.FORCE_EXECUTE.set(v);
            b.setMessage(label("screen.bcd.force_execute", v));
        }).bounds(cx - 155, top + 384, 150, 20).build());
        addScroll(toggleButton("screen.bcd.force_chat_command", BcdConfig.FORCE_CHAT_COMMAND.get(), b -> {
            boolean v = !BcdConfig.FORCE_CHAT_COMMAND.get();
            BcdConfig.FORCE_CHAT_COMMAND.set(v);
            b.setMessage(label("screen.bcd.force_chat_command", v));
        }).bounds(cx + 5, top + 384, 150, 20).build());

        // ── 词库与工具 ──
        header("screen.bcd.section_lexicon", cx - 155, top + 412);
        addScroll(Button.builder(Component.translatable("screen.bcd.reload"), b -> {
            LexiconManager.reload();
            b.setMessage(Component.translatable("screen.bcd.done", LexiconManager.snapshot().size()));
        }).bounds(cx - 155, top + 428, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.browse"), b ->
                        this.minecraft.setScreen(new BcdBrowserScreen(this)))
                .bounds(cx + 5, top + 428, 150, 20).build());

        List<String> targets = LexiconExporter.targets();
        if (exportIndex >= targets.size()) {
            exportIndex = 0;
        }
        addScroll(Button.builder(
                        Component.translatable("screen.bcd.export_target", LexiconExporter.targetName(targets.get(exportIndex))),
                        b -> {
                            exportIndex = (exportIndex + 1) % targets.size();
                            b.setMessage(Component.translatable("screen.bcd.export_target",
                                    LexiconExporter.targetName(targets.get(exportIndex))));
                        })
                .bounds(cx - 155, top + 452, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.export"), b -> {
            String target = targets.get(exportIndex);
            b.setMessage(Component.translatable("screen.bcd.exporting"));
            LexiconExporter.exportAsync(target,
                    file -> {
                        b.setMessage(Component.translatable("screen.bcd.exported", file.getFileName().toString()));
                        if (this.minecraft.player != null) {
                            this.minecraft.player.displayClientMessage(
                                    Component.translatable("message.bcd.exported_path", file.toString()), false);
                        }
                    },
                    err -> b.setMessage(Component.translatable("screen.bcd.export_fail")));
        }).bounds(cx + 5, top + 452, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.export_zip"), b -> {
            b.setMessage(Component.translatable("screen.bcd.exporting"));
            LexiconExporter.exportZipAsync(
                    zip -> {
                        b.setMessage(Component.translatable("screen.bcd.exported", zip.getFileName().toString()));
                        BcdPlatform.openFolder(LexiconExporter.exportsDir());
                    },
                    err -> {
                        BetterCommandDisplay.LOGGER.warn("[BCD] 打包导出失败：{}", err.toString());
                        b.setMessage(Component.translatable("screen.bcd.export_fail"));
                    });
        }).bounds(cx - 155, top + 476, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.open_lexicons"), b ->
                BcdPlatform.openFolder(LexiconManager.lexiconDir()))
                .bounds(cx + 5, top + 476, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.open_editor"), b ->
                        this.minecraft.setScreen(new BcdLexiconEditorScreen(this)))
                .bounds(cx - 155, top + 500, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.error.title"), b ->
                        this.minecraft.setScreen(new BcdErrorScreen(this)))
                .bounds(cx + 5, top + 500, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.lexicon_load"), b ->
                        this.minecraft.setScreen(new BcdLexiconLoadScreen(this)))
                .bounds(cx - 155, top + 524, 150, 20).build());
        addScroll(Button.builder(regenLabel(), b -> {
            regenLevel = (regenLevel + 1) % 3;
            b.setMessage(regenLabel());
        }).bounds(cx + 5, top + 524, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.regen_run"), b -> {
            BcdTemplateGenerator.regenerate(regenLevel);
            if (this.minecraft.player == null) {
                b.setMessage(Component.translatable("screen.bcd.regen_need_world"));
            }
        }).bounds(cx - 155, top + 548, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.style_btn"), b ->
                        this.minecraft.setScreen(new BcdLexiconStyleScreen(this)))
                .bounds(cx + 5, top + 548, 150, 20).build());
        // 开发者诊断：实时查看词库加载/搜索/GC/内存指标；左侧进宏列表
        addScroll(Button.builder(Component.literal("宏列表"), b ->
                        this.minecraft.setScreen(new BcdMacroScreen(this)))
                .bounds(cx - 155, top + 572, 150, 20).build());
        addScroll(Button.builder(Component.literal("开发者诊断"), b ->
                        this.minecraft.setScreen(new BcdDiagnosticsScreen(this)))
                .bounds(cx + 5, top + 572, 150, 20).build());

        // ── 独立开关：每个功能都能单独关掉，互不影响 ──
        int tg = top + 600;
        header("screen.bcd.section_toggles", cx - 155, tg);
        addToggle("screen.bcd.search_panel", BcdConfig.ENABLE_SEARCH_PANEL, cx - 155, tg + 16);
        addToggle("screen.bcd.error_panel", BcdConfig.ENABLE_ERROR_PANEL, cx + 5, tg + 16);
        addToggle("screen.bcd.live_syntax", BcdConfig.LIVE_SYNTAX_CHECK, cx - 155, tg + 40);
        addToggle("screen.bcd.nbt_panel", BcdConfig.ENABLE_NBT_PANEL, cx + 5, tg + 40);
        addToggle("screen.bcd.double_click", BcdConfig.DOUBLE_CLICK_EXECUTE, cx - 155, tg + 64);
        addToggle("screen.bcd.drag_select", BcdConfig.DRAG_SELECT_COPY, cx + 5, tg + 64);
        addToggle("screen.bcd.context_menu", BcdConfig.CONTEXT_MENU, cx - 155, tg + 88);
        addToggle("screen.bcd.tab_complete", BcdConfig.TAB_COMPLETE, cx + 5, tg + 88);
        addToggle("screen.bcd.input_lift", BcdConfig.INPUT_LIFT, cx - 155, tg + 112);
        addScroll(Button.builder(perfLabel(), b -> {
            BcdConfig.PERF_MODE.set((BcdConfig.PERF_MODE.get() + 1) % 3);
            b.setMessage(perfLabel());
        }).bounds(cx + 5, tg + 112, 150, 20).build());
        // 翻译条背景是否跟随原版输入栏（beta33 新配置，之前只能改 toml）
        addToggle("screen.bcd.bar_match_input", BcdConfig.BAR_MATCH_INPUT, cx - 155, tg + 136);
        // 日志脱敏：默认关，latest.log 只记指令根节点与长度
        addToggle("screen.bcd.log_command", BcdConfig.LOG_COMMAND_CONTENT, cx + 5, tg + 136);

        // ── 平台与界面 ──
        header("screen.bcd.section_platform", cx - 155, tg + 160);
        addScroll(Button.builder(platformLabel(), b -> {
            BcdConfig.PLATFORM_MODE.set((BcdConfig.PLATFORM_MODE.get() + 1) % 3);
            b.setMessage(platformLabel());
        }).bounds(cx - 155, tg + 176, 150, 20).build());
        addScroll(new AbstractSliderButton(cx + 5, tg + 176, 150, 20,
                Component.empty(), BcdConfig.CONFIG_BG_ALPHA.get() / 255.0) {
            {
                updateMessage();
            }

            @Override
            protected void updateMessage() {
                setMessage(Component.translatable("screen.bcd.config_alpha",
                        (int) Math.round(this.value * 255)));
            }

            @Override
            protected void applyValue() {
                BcdConfig.CONFIG_BG_ALPHA.set((int) Math.round(this.value * 255));
            }
        });
        addToggle("screen.bcd.config_bg_image", BcdConfig.CONFIG_BG_IMAGE, cx - 155, tg + 200);
        addToggle("screen.bcd.dense_merge", BcdConfig.DENSE_MERGE, cx + 5, tg + 200);
        addToggle("screen.bcd.dense_show_raw", BcdConfig.DENSE_SHOW_RAW, cx - 155, tg + 224);
        addScroll(new ColorWheel(cx + 5, tg + 224, 62));
        // 宏与录制：打开宏管理界面（含完整录制 / 暂停 / 编辑 / 试跑）
        addScroll(Button.builder(Component.literal("宏与录制…"), b -> {
            this.minecraft.setScreen(new BcdMacroScreen(this));
        }).bounds(cx - 155, tg + 248, 150, 20).build());
        // UI 主题分享码：复制当前配色/透明度，或从剪贴板导入他人主题。
        // 调色环占右列 224~286，这一行必须排在它下面，否则按钮会盖住环的下半圈
        addScroll(Button.builder(Component.translatable("screen.bcd.theme_code"), b -> {
            BcdCopy.copy(BcdThemeShare.encode(), false);
            b.setMessage(Component.translatable("screen.bcd.theme_code_copied"));
        }).bounds(cx - 155, tg + 296, 150, 20).build());
        addScroll(Button.builder(Component.translatable("screen.bcd.theme_import"), b -> {
            boolean ok = BcdThemeShare.importCode(this.minecraft.keyboardHandler.getClipboard());
            b.setMessage(Component.translatable(ok
                    ? "screen.bcd.theme_imported" : "screen.bcd.theme_import_fail"));
        }).bounds(cx + 5, tg + 296, 150, 20).build());
        // 筛选器实体高亮：只在聊天框输入含 type= 的选择器时生效，纯本机渲染
        addToggle("screen.bcd.entity_highlight", BcdConfig.ENTITY_HIGHLIGHT, cx - 155, tg + 320);
        // 字体选择：在所有已加载字体间循环；装了 Modern UI 时由它接管，只剩默认项
        addScroll(Button.builder(fontLabel(), b -> {
            cycleFont();
            b.setMessage(fontLabel());
        }).bounds(cx + 5, tg + 320, 150, 20).build());
        // 渲染兼容模式：检测到 Sodium/Rubidium/VulkanMod 等时自动退回保守渲染
        addToggle("screen.bcd.compat_render", BcdConfig.COMPAT_RENDER_SAFE, cx - 155, tg + 344);
        // 聊天翻译模式：0 关 / 1 他人·留原文 / 2 他人·替换 / 3 自己·发译文
        addScroll(Button.builder(translateLabel(), b -> {
            cycleTranslateMode();
            b.setMessage(translateLabel());
        }).bounds(cx + 5, tg + 344, 150, 20).build());

        // ── 拓展包（v7.0 被动注册机制）──
        // 遍历 BcdApi 注册表动态生成入口；主分支不 import 任何拓展包类。
        // title() 与 openSettings() 都单独 try-catch：某个拓展包崩了只影响它自己的按钮
        header("screen.bcd.section_addons", cx - 155, tg + 368);
        int ay = tg + 384;
        addToggle("screen.bcd.packs_enabled", BcdConfig.PACKS_ENABLED, cx - 155, ay);
        addToggle("screen.bcd.tts_enabled", BcdConfig.TTS_ENABLED, cx + 5, ay);
        ay += 24;
        addToggle("screen.bcd.tts_mention_only", BcdConfig.TTS_MENTION_ONLY, cx - 155, ay);
        addScroll(Button.builder(ttsRateLabel(), b -> {
            cycleTtsRate();
            b.setMessage(ttsRateLabel());
        }).bounds(cx + 5, ay, 150, 20).build());
        ay += 24;
        addToggle("screen.bcd.corpus_enabled", BcdConfig.CORPUS_ENABLED, cx - 155, ay);
        // 拓展包总开关：关掉后 AI 翻译/语义搜索/第三方扩展立即停用，配置界面里的入口仍保留
        addToggle("screen.bcd.addons_enabled", BcdConfig.ADDONS_ENABLED, cx + 5, ay);
        ay += 24;
        List<com.bcd.bettercommanddisplay.api.BcdSettingsProvider> addons =
                com.bcd.bettercommanddisplay.api.BcdApi.settingsProviders();
        if (addons.isEmpty()) {
            Button none = Button.builder(Component.translatable("screen.bcd.addons_none"), b -> {
            }).bounds(cx - 155, ay, 310, 20).build();
            none.active = false;
            addScroll(none);
        } else {
            for (com.bcd.bettercommanddisplay.api.BcdSettingsProvider provider : addons) {
                Component title;
                try {
                    title = provider.title();
                } catch (Throwable t) {
                    title = Component.literal("BCD 拓展");
                    BetterCommandDisplay.LOGGER.warn("[BCD] 拓展包标题读取失败：{}", t.toString());
                }
                addScroll(Button.builder(title, b -> {
                    try {
                        provider.openSettings(this);
                    } catch (Throwable t) {
                        BetterCommandDisplay.LOGGER.warn("[BCD] 拓展包设置界面打开失败：{}", t.toString());
                    }
                }).bounds(cx - 155, ay, 310, 20).build());
                ay += 24;
            }
        }

        // 完成按钮：保存配置并返回上一级（与 ESC 一致）；从游戏内直接打开时返回游戏
        doneButton = addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(cx - 155, this.height - 30, 310, 20).build());
        applyScroll();
    }

    // 语音播报语速按钮文案：带正负号更直观
    private static Component ttsRateLabel() {
        int v = BcdConfig.TTS_RATE.get();
        return Component.translatable("screen.bcd.tts_rate", v > 0 ? "+" + v : String.valueOf(v));
    }

    // 语速按 +2 循环：-10 → -8 → … → 10 → -10
    private static void cycleTtsRate() {
        int v = BcdConfig.TTS_RATE.get() + 2;
        if (v > 10) {
            v = -10;
        }
        BcdConfig.TTS_RATE.set(v);
    }

    // 字体选择按钮的当前文案
    private Component fontLabel() {
        String cur = BcdConfig.FONT_LOCATION.get();
        if (cur == null || cur.isEmpty()) {
            cur = "default";
        }
        // 资源地址可能很长，截断以免顶出按钮
        if (cur.length() > 22) {
            cur = cur.substring(0, 21) + "…";
        }
        return Component.translatable("screen.bcd.font", cur);
    }

    // 聊天翻译模式按钮：0 关 / 1 他人·留原文 / 2 他人·替换 / 3 自己·发译文
    private Component translateLabel() {
        int m = BcdConfig.CHAT_TRANSLATE_MODE.get();
        return Component.translatable("screen.bcd.chat_translate",
                Component.translatable("screen.bcd.chat_translate.m" + m));
    }

    private void cycleTranslateMode() {
        int m = BcdConfig.CHAT_TRANSLATE_MODE.get();
        BcdConfig.CHAT_TRANSLATE_MODE.set((m + 1) % BcdChatTranslate.MODE_COUNT);
    }

    // 在所有已加载字体间循环：默认 → 资源包提供的平滑字体 → uniform → 默认。
    // 切换后立即清字体缓存，下一帧就用新字体渲染
    private void cycleFont() {
        java.util.List<String> all = BcdFont.listFonts();
        String cur = BcdConfig.FONT_LOCATION.get();
        if (cur == null || cur.isEmpty()) {
            cur = "default";
        }
        int idx = all.indexOf(cur);
        String next = all.get((idx + 1) % all.size());
        BcdConfig.FONT_LOCATION.set(next);
        BcdFont.invalidate();
    }

    // 悬停解释：从控件文案的翻译键推导 tip 键，未注册（翻译结果等于键名）就当作没有解释
    private Component hoverTip(int mouseX, int mouseY) {
        int bottom = this.height - 48;
        for (AbstractWidget w : scrollWidgets) {
            if (!w.visible || mouseX < w.getX() || mouseX >= w.getX() + w.getWidth()
                    || mouseY < w.getY() || mouseY >= w.getY() + w.getHeight()) {
                continue;
            }
            if (w.getY() < top - 4 || w.getY() + w.getHeight() > bottom) {
                continue;
            }
            Component msg = w.getMessage();
            if (!(msg.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc)) {
                continue;
            }
            // 提示键去掉了控件键的 screen.bcd. 前缀：screen.bcd.tip.reload 对应 screen.bcd.reload
            String shortKey = tc.getKey().startsWith("screen.bcd.")
                    ? tc.getKey().substring("screen.bcd.".length()) : tc.getKey();
            String key = "screen.bcd.tip." + shortKey;
            String text = Component.translatable(key).getString();
            if (text.equals(key)) {
                continue;
            }
            return Component.translatable(key);
        }
        return null;
    }

    private void header(String key, int x, int y) {
        addScroll(new HeaderRow(x, y, 310, Component.translatable(key)));
    }

    private void addSwatches(int cx, int y) {
        int size = 14, gap = 8;
        int totalW = PALETTE.length * size + (PALETTE.length - 1) * gap;
        int x = cx - 155 + (310 - totalW) / 2;
        for (int rgb : PALETTE) {
            addScroll(new ColorSwatch(x, y, rgb));
            x += size + gap;
        }
    }

    // 可滚控件统一登记；基坐标固定，滚动时只改 y
    private <T extends AbstractWidget> T addScroll(T widget) {
        scrollWidgets.add(widget);
        baseY.add(widget.getY());
        return addRenderableWidget(widget);
    }

    private void applyScroll() {
        int content = 0;
        for (int i = 0; i < scrollWidgets.size(); i++) {
            content = Math.max(content, baseY.get(i) + scrollWidgets.get(i).getHeight());
        }
        int view = this.height - 48 - top;
        scroll = Math.max(0, Math.min(scroll, Math.max(0, content - view)));
        for (int i = 0; i < scrollWidgets.size(); i++) {
            scrollWidgets.get(i).setY(baseY.get(i) - (int) scroll);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!scrollWidgets.isEmpty()) {
            scroll -= delta * 24;
            applyScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private static String hex6(int rgb) {
        return String.format("%06x", rgb & 0xFFFFFF);
    }

    private static Component copyTargetLabel() {        return Component.translatable("screen.bcd.copy_target",
                Component.translatable("screen.bcd.copy_target." + BcdConfig.COPY_TARGET.get()));
    }

    // 搜索排序权重模式：匹配度 / 使用频率 / 混合
    private static Component weightModeLabel() {
        int mode = com.bcd.bettercommanddisplay.suggest.BcdSearchWeights.mode();
        String name = switch (mode) {
            case 0 -> "匹配度";
            case 1 -> "使用频率";
            default -> "混合";
        };
        return Component.literal("排序权重: " + name);
    }

    private static Component perfLabel() {        return Component.translatable("screen.bcd.perf_mode",
                Component.translatable("screen.bcd.perf_mode." + BcdConfig.PERF_MODE.get()));
    }

    private static Component platformLabel() {
        return Component.translatable("screen.bcd.platform_mode",
                Component.translatable("screen.bcd.platform_mode." + BcdConfig.PLATFORM_MODE.get()));
    }

    private static Component regenLabel() {
        return Component.translatable("screen.bcd.regen_level",
                Component.translatable("screen.bcd.regen." + regenLevel));
    }

    private static Button.Builder toggleButton(String key, boolean current, Button.OnPress onPress) {
        return Button.builder(label(key, current), onPress);
    }

    // 布尔配置项通用开关按钮：点击取反、立即写入、刷新文案
    private void addToggle(String key, net.minecraftforge.common.ForgeConfigSpec.BooleanValue value, int x, int y) {
        addScroll(Button.builder(label(key, value.get()), b -> {
            boolean v = !value.get();
            value.set(v);
            b.setMessage(label(key, v));
            if ("screen.bcd.search_panel".equals(key) || "screen.bcd.error_panel".equals(key)) {
                // 面板总开关改动后立即同步显示状态，不必退出设置再重进聊天
                BcdFloatPanels.syncPanelSwitches();
            }
        }).bounds(x, y, 150, 20).build());
    }

    // 开关状态着色：开绿关红，一眼可辨
    private static Component label(String key, boolean current) {
        return Component.translatable(key, Component.translatable(current ? "screen.bcd.on" : "screen.bcd.off")
                .withStyle(current ? ChatFormatting.GREEN : ChatFormatting.RED));
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        super.renderBackground(g);
        int alpha = BcdConfig.CONFIG_BG_ALPHA.get();
        // 自定义背景图：与浮动框共用 background.png，读不到就退回纯色底
        if (BcdConfig.CONFIG_BG_IMAGE.get()) {
            var tex = BcdBackground.forceTexture();
            if (tex != null) {
                g.blit(tex, 0, 0, 0f, 0f, this.width, this.height, this.width, this.height);
            }
        }
        // 深色遮罩隔离聊天记录/世界画面，透明度由玩家自定
        g.fill(0, 0, this.width, this.height, (alpha & 0xFF) << 24 | 0x101014);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(BcdFont.get(), this.title, this.width / 2, 12, 0xFFFFFF);
        // 快捷键提示固定在标题下方，避免与可滚控件重叠
        g.drawCenteredString(BcdFont.get(), BcdTextCache.get("gui.bcd.hint"), this.width / 2, 26, 0xA0A0A0);
        // 内容区裁剪：滚动控件只画在提示行与底部说明之间的区域
        g.enableScissor(0, top - 4, this.width, this.height - 48);
        for (AbstractWidget w : scrollWidgets) {
            w.render(g, mouseX, mouseY, partialTick);
        }
        g.disableScissor();
        // 悬停解释：控件文案的翻译键若注册了 screen.bcd.tip.<key>，就在鼠标旁弹出说明
        Component tip = hoverTip(mouseX, mouseY);
        if (tip != null) {
            g.renderTooltip(BcdFont.get(), tip, mouseX, mouseY);
        }
        g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.config.instant"),
                this.width / 2, this.height - 44, 0x808080);
        doneButton.render(g, mouseX, mouseY, partialTick);
        // 滚动指示条：内容超出可视高度时显示
        int content = 0;
        for (int i = 0; i < scrollWidgets.size(); i++) {
            content = Math.max(content, baseY.get(i) + scrollWidgets.get(i).getHeight());
        }
        int view = this.height - 48 - top;
        if (content > view) {
            int barX = this.width - 6;
            g.fill(barX, top, barX + 2, top + view, 0x30FFFFFF);
            int knob = Math.max(12, view * view / content);
            int maxScroll = content - view;
            int y = top + (int) ((view - knob) * (scroll / Math.max(1, maxScroll)));
            g.fill(barX, y, barX + 2, y + knob, 0x80FFFFFF);
        }
        // 拖拽导入：标题下方一行；导入后 5 秒内用结果（成功绿 / 失败红）替换提示
        if (dropStatus != null && System.currentTimeMillis() - dropStatusAt < 5000) {
            g.drawCenteredString(BcdFont.get(), dropStatus, this.width / 2, 38, dropOk ? 0x55FF55 : 0xFF5555);
        } else {
            g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.drop_hint"),
                    this.width / 2, 38, 0x707070);
        }
    }

    // 把 .json / .txt / .zip 词库直接拖进设置界面即可导入
    @Override
    public void onFilesDrop(List<Path> paths) {
        if (paths == null || paths.isEmpty()) {
            return;
        }
        java.util.concurrent.atomic.AtomicInteger ok = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger entries = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<String> firstErr = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger(paths.size());
        for (Path p : paths) {
            LexiconManager.importFileAsync(p,
                    r -> {
                        ok.incrementAndGet();
                        entries.addAndGet(r.entries());
                        pending.decrementAndGet();
                    },
                    e -> {
                        firstErr.compareAndSet(null, e.getMessage() == null ? e.toString() : e.getMessage());
                        BetterCommandDisplay.LOGGER.warn("[BCD] 拖拽导入 {} 失败：{}", p.getFileName(), e.toString());
                        pending.decrementAndGet();
                    });
        }
        // 异步导入期间先显示"导入中"，全部完成后再汇总（在主线程更新 UI 状态）
        dropStatusAt = System.currentTimeMillis();
        dropOk = true;
        dropStatus = Component.translatable("screen.bcd.importing", paths.size());
        net.minecraft.client.Minecraft.getInstance().execute(() -> {
            // 轮询等待全部完成（最多等 30 秒），避免阻塞渲染线程
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            Thread waiter = new Thread(() -> {
                long deadline = System.currentTimeMillis() + 30000;
                while (pending.get() > 0 && System.currentTimeMillis() < deadline) {
                    try { Thread.sleep(50); } catch (InterruptedException e) { break; }
                }
                mc.execute(() -> {
                    dropStatusAt = System.currentTimeMillis();
                    if (ok.get() > 0) {
                        dropOk = true;
                        dropStatus = Component.translatable("screen.bcd.drop_ok", ok.get(), entries.get());
                        if (this.minecraft != null && this.minecraft.player != null) {
                            this.minecraft.player.displayClientMessage(dropStatus, false);
                        }
                    } else {
                        dropOk = false;
                        dropStatus = Component.translatable("screen.bcd.drop_fail",
                                firstErr.get() == null ? "" : firstErr.get());
                    }
                });
            }, "BCD-DropImport-Wait");
            // 守护线程：玩家在导入等待期间直接退出游戏时不能拖住 JVM 关闭
            waiter.setDaemon(true);
            waiter.start();
        });
    }

    @Override
    public void onClose() {
        BcdConfig.SPEC.save();
        // 来源若是聊天屏，恢复输入内容；其它界面原样返回
        this.minecraft.setScreen(BcdChatScreen.restore(parent));
    }

    // 分区标题行：只绘制不交互，随内容区一起滚动
    private class HeaderRow extends AbstractWidget {
        HeaderRow(int x, int y, int w, Component text) {
            super(x, y, w, 16, text);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            g.drawString(BcdFont.get(), getMessage(), getX(), getY() + 4, 0xFFFF55);
            int lineX = getX() + BcdFont.get().width(getMessage()) + 6;
            if (lineX < getX() + getWidth()) {
                g.fill(lineX, getY() + 7, getX() + getWidth(), getY() + 8, 0x40FFFFFF);
            }
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
        }
    }

    // 当前释义颜色预览条：填充实时读取配置，点击色块后立即反映
    private class ColorPreview extends AbstractWidget {
        ColorPreview(int x, int y, int w, int h) {
            super(x, y, w, h, Component.empty());
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int rgb = BcdHudOverlay.parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060);
            g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), 0xFF000000 | rgb);
            int lum = (((rgb >> 16) & 0xFF) * 299 + ((rgb >> 8) & 0xFF) * 587 + (rgb & 0xFF) * 114) / 1000;
            // 预览条本身是亮色块，带阴影居中会糊成双影，这里按无阴影居中绘制
            String label = Component.translatable("screen.bcd.color_current", hex6(rgb).toUpperCase()).getString();
            g.drawString(BcdFont.get(), label,
                    getX() + (getWidth() - BcdFont.get().width(label)) / 2, getY() + 4,
                    lum > 128 ? 0x202020 : 0xFFFFFF, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
        }
    }

    // 预设色块：点击一次直接写入配置，当前色带白色边框
    private class ColorSwatch extends AbstractWidget {
        private final int rgb;

        ColorSwatch(int x, int y, int rgb) {
            super(x, y, 14, 14, Component.empty());
            this.rgb = rgb;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            g.fill(getX(), getY(), getX() + 14, getY() + 14, 0xFF000000 | rgb);
            int cur = BcdHudOverlay.parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060);
            if (cur == rgb) {
                border(g, 0xFFFFFFFF);
            } else if (this.isHovered()) {
                border(g, 0x80FFFFFF);
            }
        }

        private void border(GuiGraphics g, int argb) {
            g.fill(getX(), getY(), getX() + 14, getY() + 1, argb);
            g.fill(getX(), getY() + 13, getX() + 14, getY() + 14, argb);
            g.fill(getX(), getY() + 1, getX() + 1, getY() + 13, argb);
            g.fill(getX() + 13, getY() + 1, getX() + 14, getY() + 13, argb);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 0 && this.visible && mouseX >= getX() && mouseX < getX() + 14
                    && mouseY >= getY() && mouseY < getY() + 14) {
                BcdConfig.COLOR_VALUE.set(hex6(rgb));
                // 调色环取色会同时写主题色，预设色块必须一致，否则分享码/环标记会停留在旧色
                BcdConfig.THEME_COLOR.set(hex6(rgb));
                BetterCommandDisplay.LOGGER.info("[BCD] 设置：释义颜色改为 #{}", hex6(rgb));
                return true;
            }
            return false;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
        }
    }

    // 调色环：外环按角度取色相，内圈直接显示当前主题色；点击或拖动即时写入配置
    private class ColorWheel extends AbstractWidget {
        private static final int TEX = 62;
        private static final double R_OUT = 30.0;
        private static final double R_IN = 23.0;
        private static net.minecraft.resources.ResourceLocation ringTex = null;

        ColorWheel(int x, int y, int size) {
            super(x, y, size, size, Component.empty());
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            ensureRing();
            if (ringTex != null) {
                g.blit(ringTex, getX(), getY(), 0f, 0f, TEX, TEX, TEX, TEX);
            }
            int cx = getX() + TEX / 2;
            int cy = getY() + TEX / 2;
            int cur = BcdHudOverlay.parseHex(BcdConfig.THEME_COLOR.get(), 0x60E060);
            g.fill(cx - 11, cy - 11, cx + 11, cy + 11, 0xFF000000 | cur);
            // 当前色相在环上标一个白点，玩家能看出现在选的是哪一段
            double ang = hueOf(cur) * Math.PI * 2;
            int px = cx + (int) Math.round(Math.cos(ang) * (R_IN + R_OUT) / 2);
            int py = cy + (int) Math.round(Math.sin(ang) * (R_IN + R_OUT) / 2);
            g.fill(px - 2, py - 2, px + 3, py + 3, 0xFFFFFFFF);
            if (isHovered()) {
                g.fill(getX(), getY(), getX() + TEX, getY() + 1, 0x40FFFFFF);
                g.fill(getX(), getY() + TEX - 1, getX() + TEX, getY() + TEX, 0x40FFFFFF);
            }
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return pick(mouseX, mouseY, button);
        }

        @Override
        public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            return pick(mouseX, mouseY, button);
        }

        // 只有落在环带上的点击才改色，点内圈不动（避免误触把当前色清掉）
        private boolean pick(double mouseX, double mouseY, int button) {
            if (button != 0 || !this.visible) {
                return false;
            }
            double cx = getX() + TEX / 2.0;
            double cy = getY() + TEX / 2.0;
            double dx = mouseX - cx;
            double dy = mouseY - cy;
            double r = Math.sqrt(dx * dx + dy * dy);
            if (r < R_IN - 2 || r > R_OUT + 3) {
                return false;
            }
            float hue = (float) (Math.atan2(dy, dx) / (Math.PI * 2));
            if (hue < 0) {
                hue += 1f;
            }
            int rgb = hsvToRgb(hue, 1f, 1f);
            BcdConfig.THEME_COLOR.set(hex6(rgb));
            BcdConfig.COLOR_VALUE.set(hex6(rgb));
            BetterCommandDisplay.LOGGER.info("[BCD] 设置：调色环选色 #{}", hex6(rgb));
            return true;
        }

        // 环纹理只生成一次：逐像素画环带，比每帧用几百个 fill 拼便宜得多
        private void ensureRing() {
            if (ringTex != null) {
                return;
            }
            try {
                var img = new com.mojang.blaze3d.platform.NativeImage(
                        com.mojang.blaze3d.platform.NativeImage.Format.RGBA, TEX, TEX, false);
                double c = (TEX - 1) / 2.0;
                for (int y = 0; y < TEX; y++) {
                    for (int x = 0; x < TEX; x++) {
                        double dx = x - c;
                        double dy = y - c;
                        double r = Math.sqrt(dx * dx + dy * dy);
                        if (r < R_IN || r > R_OUT) {
                            continue;
                        }
                        float hue = (float) (Math.atan2(dy, dx) / (Math.PI * 2));
                        if (hue < 0) {
                            hue += 1f;
                        }
                        int rgb = hsvToRgb(hue, 1f, 1f);
                        // NativeImage 的像素字是 ABGR，红蓝分量要倒着塞
                        img.setPixelRGBA(x, y, 0xFF000000
                                | ((rgb & 0xFF) << 16) | (rgb & 0xFF00) | ((rgb >> 16) & 0xFF));
                    }
                }
                ringTex = net.minecraft.client.Minecraft.getInstance().getTextureManager()
                        .register("bcd_wheel", new net.minecraft.client.renderer.texture.DynamicTexture(img));
            } catch (Throwable e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 调色环纹理生成失败：{}", e.toString());
            }
        }

        private static float hueOf(int rgb) {
            int r = (rgb >> 16) & 0xFF;
            int g = (rgb >> 8) & 0xFF;
            int b = rgb & 0xFF;
            float max = Math.max(r, Math.max(g, b));
            float min = Math.min(r, Math.min(g, b));
            if (max == min) {
                return 0f;
            }
            float h;
            if (max == r) {
                h = (g - b) / (max - min);
            } else if (max == g) {
                h = 2 + (b - r) / (max - min);
            } else {
                h = 4 + (r - g) / (max - min);
            }
            h /= 6f;
            return h < 0 ? h + 1f : h;
        }

        private static int hsvToRgb(float h, float s, float v) {
            int i = (int) (h * 6f);
            float f = h * 6f - i;
            int p = (int) ((v * (1 - s)) * 255);
            int q = (int) ((v * (1 - f * s)) * 255);
            int t = (int) ((v * (1 - (1 - f) * s)) * 255);
            int vv = (int) (v * 255);
            return switch (i % 6) {
                case 0 -> (vv << 16) | (t << 8) | p;
                case 1 -> (q << 16) | (vv << 8) | p;
                case 2 -> (p << 16) | (vv << 8) | t;
                case 3 -> (p << 16) | (q << 8) | vv;
                case 4 -> (t << 16) | (p << 8) | vv;
                default -> (vv << 16) | (p << 8) | q;
            };
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
        }
    }
}
