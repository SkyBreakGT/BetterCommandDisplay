package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// 宏管理界面：指令宏与按钮宏共用一套编辑器。
// 列表页：新建指令宏 / 新建按钮宏 / 录制宏；选中后可执行、编辑、删除、重命名（F2）。
// 编辑页：单条 / 复合模式，复合模式才有 "+" 添加指令；每条指令可单独设置执行前的延时间隔；
// 指令框下方实时显示词库释义（翻译显示框）；底部保存。
// 录制页：只负责开始/停止录制并落盘，与旧版的 BcdMacroRecorder 完全兼容。
public final class BcdMacroScreen extends Screen {

    private enum View {LIST, EDIT, RECORD}

    private static final int ROW_H = 22;
    private static final int CONTENT_TOP = 56;

    private final Screen parent;
    private View view = View.LIST;
    // 列表状态
    private String selected = null;
    private String status = "";
    private boolean renameMode = false;
    private EditBox renameBox;
    // 编辑状态
    private boolean editButton;
    private boolean compound;
    private boolean editExisting;
    private String originalName = "";
    private final List<StepDraft> draft = new ArrayList<>();
    private final List<RowWidgets> rows = new ArrayList<>();
    private int rowOffset = 0;
    private EditBox nameBox;
    private String draftName = null;
    private String translation = "";
    private String editError = "";
    // 宏的写盘是异步的：保存/删除后延迟一点强制重建列表，避免界面读到旧快照
    // （玩家会看到"保存成功但列表没有新条目"的假象）
    private boolean refreshPending = false;
    private long refreshAt = 0;

    private static final class StepDraft {
        String command = "";
        int delayMs = 0;
    }

    private record RowWidgets(EditBox command, EditBox delay) {
    }

    public BcdMacroScreen(Screen parent) {
        super(Component.literal("宏与收藏"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        this.clearWidgets();
        rows.clear();
        switch (view) {
            case LIST -> initList();
            case EDIT -> initEdit();
            case RECORD -> initRecord();
            default -> {
            }
        }
    }

    // ── 列表页 ──
    private void initList() {
        int left = this.width / 2 - 155;
        List<BcdMacroStore.Macro> macros = BcdMacroStore.list();
        if (selected != null && macros.stream().noneMatch(m -> m.name().equalsIgnoreCase(selected))) {
            selected = null;
            renameMode = false;
        }
        int perPage = Math.max(3, (this.height - CONTENT_TOP - 92) / ROW_H);
        int maxOffset = Math.max(0, macros.size() - perPage);
        if (rowOffset > maxOffset) {
            rowOffset = maxOffset;
        }
        int shown = 0;
        for (int i = rowOffset; i < macros.size() && shown < perPage; i++, shown++) {
            BcdMacroStore.Macro m = macros.get(i);
            String label = (m.button() ? "[按钮] " : "[指令] ") + BcdMacroStore.displayName(m.name())
                    + " · " + m.commandCount() + " 条";
            Button b = Button.builder(Component.literal(label), btn -> {
                selected = m.name();
                rebuildWidgets();
            }).bounds(left, CONTENT_TOP + shown * ROW_H, 310, 18).build();
            addRenderableWidget(b);
        }
        if (macros.isEmpty()) {
            Button empty = Button.builder(Component.literal("还没有宏，点下面新建或录制一个"), b -> {
            }).bounds(left, CONTENT_TOP, 310, 18).build();
            empty.active = false;
            addRenderableWidget(empty);
        }
        int by = this.height - 78;
        addRenderableWidget(Button.builder(Component.literal("新建指令宏"), b -> {
            startNew(false);
        }).bounds(left, by, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("新建按钮宏"), b -> {
            startNew(true);
        }).bounds(left + 105, by, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("录制宏"), b -> {
            view = View.RECORD;
            status = "";
            rebuildWidgets();
        }).bounds(left + 210, by, 100, 20).build());

        boolean has = selected != null;
        int ay = this.height - 54;
        addRenderableWidget(Button.builder(Component.literal("执行"), b -> {
            if (selected != null) {
                BcdMacroExecutor.executeByKey(selected);
                BetterCommandDisplay.LOGGER.info("[BCD] 宏界面执行：{}", selected);
                this.minecraft.setScreen(null);
            }
        }).bounds(left, ay, 72, 20).build()).active = has;
        addRenderableWidget(Button.builder(Component.literal("编辑"), b -> {
            if (selected != null) {
                openEditor(selected);
            }
        }).bounds(left + 78, ay, 72, 20).build()).active = has;
        addRenderableWidget(Button.builder(Component.literal("删除"), b -> {
            if (selected != null) {
                BcdMacroStore.delete(selected);
                scheduleRefresh();
                status = "已删除 " + BcdMacroStore.displayName(selected);
                selected = null;
                renameMode = false;
                rebuildWidgets();
            }
        }).bounds(left + 156, ay, 72, 20).build()).active = has;
        addRenderableWidget(Button.builder(Component.literal("重命名 (F2)"), b -> {
            if (selected != null) {
                renameMode = true;
                rebuildWidgets();
            }
        }).bounds(left + 234, ay, 76, 20).build()).active = has;

        if (renameMode && selected != null) {
            renameBox = new EditBox(this.font, left, this.height - 30, 210, 18,
                    Component.literal("新名称"));
            renameBox.setMaxLength(48);
            renameBox.setValue(BcdMacroStore.displayName(selected));
            addRenderableWidget(renameBox);
            addRenderableWidget(Button.builder(Component.literal("保存名称"), b -> {
                if (renameBox != null && BcdMacroStore.rename(selected, renameBox.getValue())) {
                    selected = renameBox.getValue().trim().startsWith("#")
                            ? renameBox.getValue().trim() : "#" + renameBox.getValue().trim();
                    status = "已重命名";
                    scheduleRefresh();
                } else {
                    status = "重命名失败：名称为空或不存在";
                }
                renameMode = false;
                rebuildWidgets();
            }).bounds(left + 216, this.height - 30, 94, 18).build());
        } else {
            addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
                    .bounds(this.width / 2 - 40, this.height - 30, 80, 18).build());
        }
    }

    private void scheduleRefresh() {
        refreshPending = true;
        refreshAt = System.currentTimeMillis() + 250;
    }

    private void startNew(boolean button) {
        editButton = button;
        compound = false;
        editExisting = false;
        originalName = "";
        draftName = "";
        draft.clear();
        StepDraft first = new StepDraft();
        draft.add(first);
        rowOffset = 0;
        translation = "";
        editError = "";
        view = View.EDIT;
        rebuildWidgets();
    }

    private void openEditor(String name) {
        for (BcdMacroStore.Macro m : BcdMacroStore.list()) {
            if (!m.name().equalsIgnoreCase(name)) {
                continue;
            }
            editButton = m.button();
            originalName = m.name();
            editExisting = true;
            draftName = BcdMacroStore.displayName(m.name());
            editError = "";
            translation = "";
            draft.clear();
            for (BcdMacroStore.Step s : m.steps()) {
                StepDraft d = new StepDraft();
                d.command = s.command();
                d.delayMs = s.delayMs();
                draft.add(d);
            }
            if (draft.isEmpty()) {
                draft.add(new StepDraft());
            }
            compound = draft.size() > 1;
            rowOffset = 0;
            view = View.EDIT;
            rebuildWidgets();
            return;
        }
    }

    // ── 编辑页 ──
    private void initEdit() {
        int left = this.width / 2 - 155;
        nameBox = new EditBox(this.font, left, CONTENT_TOP - 24, 200, 18, Component.literal("宏名称"));
        nameBox.setMaxLength(48);
        nameBox.setValue(draftName != null ? draftName
                : editExisting ? BcdMacroStore.displayName(originalName) : "");
        nameBox.setResponder(s -> draftName = s);
        addRenderableWidget(nameBox);

        int kindX = left + 206;
        addRenderableWidget(Button.builder(
                Component.literal(editButton ? "按钮宏" : "指令宏"), b -> {
                    syncRows();
                    draftName = nameBox == null ? draftName : nameBox.getValue();
                    editButton = !editButton;
                    rebuildWidgets();
                }).bounds(kindX, CONTENT_TOP - 24, 104, 18).build());

        int modeY = CONTENT_TOP - 2;
        addRenderableWidget(Button.builder(
                Component.literal(compound ? "模式: 复合" : "模式: 单条"), b -> {
                    syncRows();
                    draftName = nameBox == null ? draftName : nameBox.getValue();
                    compound = !compound;
                    if (!compound && draft.size() > 1) {
                        // 切回单条只保留第一条，避免保存出与界面不一致的内容
                        StepDraft first = draft.get(0);
                        draft.clear();
                        draft.add(first);
                        rowOffset = 0;
                    }
                    rebuildWidgets();
                }).bounds(left, modeY, 104, 18).build());

        int rowsTop = CONTENT_TOP + 20;
        int perPage = Math.max(1, (this.height - rowsTop - 96) / ROW_H);
        int maxOffset = Math.max(0, draft.size() - perPage);
        if (rowOffset > maxOffset) {
            rowOffset = maxOffset;
        }
        int shown = 0;
        for (int i = rowOffset; i < draft.size() && shown < perPage; i++, shown++) {
            final int idx = i;
            StepDraft d = draft.get(i);
            int y = rowsTop + shown * ROW_H;
            EditBox cmd = new EditBox(this.font, left, y, 214, 18, Component.literal("指令"));
            cmd.setMaxLength(1024);
            cmd.setValue(d.command);
            cmd.setResponder(s -> {
                d.command = s;
                updateTranslation(s);
            });
            addRenderableWidget(cmd);
            EditBox delay = new EditBox(this.font, left + 218, y, 56, 18, Component.literal("延时"));
            delay.setMaxLength(6);
            delay.setValue(d.delayMs > 0 ? String.valueOf(d.delayMs) : "");
            delay.setResponder(s -> d.delayMs = parseDelay(s));
            addRenderableWidget(delay);
            Button minus = Button.builder(Component.literal("-"), b -> {
                syncRows();
                if (draft.size() > 1) {
                    draft.remove(idx);
                } else if (!draft.isEmpty()) {
                    draft.get(0).command = "";
                    draft.get(0).delayMs = 0;
                }
                rebuildWidgets();
            }).bounds(left + 278, y, 20, 18).build();
            addRenderableWidget(minus);
            rows.add(new RowWidgets(cmd, delay));
        }
        if (translation.isEmpty() && !draft.isEmpty()) {
            updateTranslation(draft.get(0).command);
        }
        // "+" 只在复合模式出现，且最多 32 条（防止一次粘贴出几百条把界面撑爆）
        if (compound) {
            int addY = Math.min(this.height - 112, rowsTop + shown * ROW_H + 2);
            Button plus = Button.builder(Component.literal("+ 添加指令"), b -> {
                syncRows();
                if (draft.size() < 32) {
                    draft.add(new StepDraft());
                    int per = Math.max(1, (this.height - rowsTop - 96) / ROW_H);
                    rowOffset = Math.max(0, draft.size() - per);
                }
                rebuildWidgets();
            }).bounds(left, addY, 104, 18).build();
            addRenderableWidget(plus);
        }
        if (draft.size() > perPage) {
            // 简易翻页：滚轮在编辑区滚动，避免引入额外滚动条
            int pageY = this.height - 112;
            addRenderableWidget(Button.builder(Component.literal("上一页"), b -> {
                syncRows();
                rowOffset = Math.max(0, rowOffset - perPage);
                rebuildWidgets();
            }).bounds(left + 110, pageY, 60, 18).build());
            addRenderableWidget(Button.builder(Component.literal("下一页"), b -> {
                syncRows();
                rowOffset = Math.min(draft.size() - 1, rowOffset + perPage);
                rebuildWidgets();
            }).bounds(left + 174, pageY, 60, 18).build());
        }

        int by = this.height - 54;
        addRenderableWidget(Button.builder(Component.literal("保存"), b -> save())
                .bounds(left, by, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("试跑"), b -> testRun())
                .bounds(left + 105, by, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("取消"), b -> {
            view = View.LIST;
            rebuildWidgets();
        }).bounds(left + 210, by, 100, 20).build());
    }

    // 不落盘直接执行当前草稿内容，用于录制后立即验证效果
    private void testRun() {
        syncRows();
        List<BcdMacroStore.Step> steps = new ArrayList<>();
        for (StepDraft d : draft) {
            if (d.command == null || d.command.isBlank()) {
                continue;
            }
            steps.add(new BcdMacroStore.Step(d.command.trim(), Math.max(0, d.delayMs)));
        }
        if (steps.isEmpty()) {
            editError = "至少填写一条内容才能试跑";
            return;
        }
        BcdMacroExecutor.execute(BcdMacroStore.toContent(steps));
        BetterCommandDisplay.LOGGER.info("[BCD] 宏试跑（{} 段）", steps.size());
        editError = "";
        status = "正在试跑，可关闭本界面查看效果";
    }

    private void save() {
        syncRows();
        String name = draftName != null ? draftName.trim()
                : nameBox == null ? "" : nameBox.getValue().trim();
        if (name.isEmpty()) {
            editError = "请先填写宏名称";
            return;
        }
        // 新建（非编辑已有）时禁止覆盖同名宏
        if (!editExisting && BcdMacroStore.hasKey(name.startsWith("#") ? name : "#" + name)) {
            editError = "名称已存在，请换一个名称";
            return;
        }
        List<BcdMacroStore.Step> steps = new ArrayList<>();
        for (StepDraft d : draft) {
            if (d.command == null || d.command.isBlank()) {
                continue;
            }
            steps.add(new BcdMacroStore.Step(d.command.trim(), Math.max(0, d.delayMs)));
            if (!compound) {
                break;
            }
        }
        if (steps.isEmpty()) {
            editError = "至少填写一条指令";
            return;
        }
        // 重命名式保存：新旧名字在同一次写盘里替换，不经过"先删后写"
        if (!BcdMacroStore.save(name, editButton, steps, editExisting ? originalName : null)) {
            editError = "保存失败（名称或内容为空）";
            return;
        }
        selected = name.startsWith("#") ? name : "#" + name;
        status = "已保存 " + BcdMacroStore.displayName(selected);
        scheduleRefresh();
        view = View.LIST;
        rowOffset = 0;
        rebuildWidgets();
    }

    // 把当前控件里的值写回草稿（重建控件前必须调用）
    private void syncRows() {
        int perPage = Math.max(1, (this.height - (CONTENT_TOP + 20) - 96) / ROW_H);
        for (int r = 0; r < rows.size(); r++) {
            int idx = rowOffset + r;
            if (idx < 0 || idx >= draft.size()) {
                continue;
            }
            RowWidgets w = rows.get(r);
            draft.get(idx).command = w.command().getValue();
            draft.get(idx).delayMs = parseDelay(w.delay().getValue());
            if (idx >= rowOffset + perPage) {
                break;
            }
        }
    }

    private static int parseDelay(String s) {
        if (s == null || s.isBlank()) {
            return 0;
        }
        try {
            int v = Integer.parseInt(s.trim());
            return Math.max(0, Math.min(60000, v));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // 指令框下方的翻译显示：取第一个词在词库里的释义
    private void updateTranslation(String text) {
        if (text == null || text.isBlank()) {
            translation = "";
            return;
        }
        try {
            String t = text.trim();
            if (t.startsWith("/")) {
                t = t.substring(1).trim();
            }
            int sp = t.indexOf(' ');
            String head = sp > 0 ? t.substring(0, sp) : t;
            String key = head.toLowerCase(Locale.ROOT);
            LexiconEntry e = LexiconManager.lookup(key);
            if (e == null && !key.startsWith("#")) {
                // 词库条目多以 / 开头；宏编辑框允许省略斜杠
                e = LexiconManager.lookup("/" + key);
            }
            translation = e == null ? "" : e.value();
        } catch (Throwable t) {
            translation = "";
        }
    }

    // ── 录制页 ──
    private void initRecord() {
        int left = this.width / 2 - 155;
        boolean recording = BcdMacroRecorder.isRecording();
        boolean paused = BcdMacroRecorder.isPaused();

        Component mainLabel = !recording ? Component.literal("● 开始录制")
                : paused ? Component.literal("▶ 继续录制") : Component.literal("❚❚ 暂停录制");
        addRenderableWidget(Button.builder(mainLabel, b -> {
            if (!BcdMacroRecorder.isRecording()) {
                BcdMacroRecorder.start();
                status = "录制中：正常发送指令/聊天即可，回来点「停止并编辑」";
            } else if (BcdMacroRecorder.isPaused()) {
                BcdMacroRecorder.resume();
            } else {
                BcdMacroRecorder.pause();
            }
            rebuildWidgets();
        }).bounds(left, CONTENT_TOP + 24, 150, 20).build());

        boolean chat = BcdMacroRecorder.recordChatEnabled();
        addRenderableWidget(Button.builder(
                Component.literal(chat ? "记录聊天: 开" : "记录聊天: 关"), b -> {
                    BcdMacroRecorder.setRecordChat(!BcdMacroRecorder.recordChatEnabled());
                    rebuildWidgets();
                }).bounds(left + 158, CONTENT_TOP + 24, 152, 20).build());

        Button stopBtn = Button.builder(Component.literal("■ 停止并编辑"), b -> stopIntoEditor())
                .bounds(left, CONTENT_TOP + 50, 150, 20).build();
        stopBtn.active = recording;
        addRenderableWidget(stopBtn);

        Button cancelBtn = Button.builder(Component.literal("取消录制"), b -> {
            BcdMacroRecorder.cancel();
            status = "已取消录制";
            view = View.LIST;
            rebuildWidgets();
        }).bounds(left + 158, CONTENT_TOP + 50, 152, 20).build();
        cancelBtn.active = recording;
        addRenderableWidget(cancelBtn);

        Button waitBtn = Button.builder(Component.literal("插入延时 (#wait:500)"), b -> {
            BcdMacroRecorder.insertStep("#wait: 500");
            rebuildWidgets();
        }).bounds(left, CONTENT_TOP + 76, 150, 20).build();
        waitBtn.active = recording;
        addRenderableWidget(waitBtn);

        Button coordBtn = Button.builder(Component.literal("记录当前位置"), b -> {
            BcdMacroRecorder.insertCoord();
            rebuildWidgets();
        }).bounds(left + 158, CONTENT_TOP + 76, 152, 20).build();
        coordBtn.active = recording;
        addRenderableWidget(coordBtn);

        addRenderableWidget(Button.builder(Component.literal("返回"), b -> {
            view = View.LIST;
            rebuildWidgets();
        }).bounds(left, CONTENT_TOP + 110, 310, 20).build());
    }

    // 停止录制并把步骤载入编辑页，命名查重后进入可视化编辑
    private void stopIntoEditor() {
        if (!BcdMacroRecorder.isRecording()) {
            status = "当前没有在录制";
            return;
        }
        List<BcdMacroStore.Step> steps = BcdMacroRecorder.stop();
        if (steps.isEmpty()) {
            status = "没有录到内容";
            view = View.LIST;
            rebuildWidgets();
            return;
        }
        editButton = false;
        editExisting = false;
        originalName = "";
        editError = "";
        translation = "";
        // 生成不重名的建议名，避免两次录制在同一秒撞名
        String base = BcdMacroStore.displayName(BcdMacroRecorder.suggestedName());
        String name = base;
        int i = 1;
        while (BcdMacroStore.hasKey("#" + name)) {
            name = base + "-" + (i++);
        }
        draftName = name;
        draft.clear();
        for (BcdMacroStore.Step s : steps) {
            StepDraft d = new StepDraft();
            d.command = s.command();
            d.delayMs = s.delayMs();
            draft.add(d);
        }
        compound = draft.size() > 1;
        rowOffset = 0;
        view = View.EDIT;
        rebuildWidgets();
    }

    // ── 渲染 ──
    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 异步写盘完成后刷新一次当前页，保证列表与实际文件一致
        if (refreshPending && System.currentTimeMillis() >= refreshAt) {
            refreshPending = false;
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen == this) {
                // 推迟到当前渲染帧之后重建，避免在 render 中途替换控件
                mc.execute(() -> {
                    if (mc.screen == this) {
                        rebuildWidgets();
                    }
                });
            }
        }
        this.renderBackground(g);
        g.drawCenteredString(this.font, this.title, this.width / 2, 20, 0xFFFFFF);
        switch (view) {
            case LIST -> {
                String hint = "选择一条宏后可执行/编辑/删除，F2 重命名";
                g.drawCenteredString(this.font, hint, this.width / 2, 36, 0xAAAAAA);
                if (!status.isEmpty()) {
                    g.drawCenteredString(this.font, status, this.width / 2, this.height - 92, 0x80FF80);
                }
            }
            case EDIT -> {
                g.drawCenteredString(this.font,
                        editButton ? "按钮宏：绑定到界面按钮后按顺序执行" : "指令宏：可保存多条指令按顺序执行",
                        this.width / 2, 36, 0xAAAAAA);
                String tr = translation.isEmpty() ? "（词库未收录该指令释义）" : translation;
                g.drawString(this.font, "释义: " + tr, this.width / 2 - 155, this.height - 74,
                        translation.isEmpty() ? 0x808080 : 0x60E060, false);
                if (!editError.isEmpty()) {
                    g.drawString(this.font, editError, this.width / 2 - 155, this.height - 86, 0xFF6060, false);
                }
                g.drawString(this.font, "延时单位毫秒，仅复合模式逐条生效", this.width / 2 - 155,
                        this.height - 64, 0x707070, false);
            }
            case RECORD -> {
                g.drawCenteredString(this.font, "录制会记录 / 指令与普通聊天，间隔自动写成延时",
                        this.width / 2, 36, 0xAAAAAA);
                if (BcdMacroRecorder.isRecording()) {
                    long s = BcdMacroRecorder.elapsedMs() / 1000;
                    String live = BcdMacroRecorder.isPaused() ? "已暂停" : "已录时长";
                    g.drawCenteredString(this.font,
                            "● " + live + " " + String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60)
                                    + " · " + BcdMacroRecorder.stepCount() + " 步",
                            this.width / 2, CONTENT_TOP - 6, 0xFF8080);
                }
                if (!status.isEmpty()) {
                    g.drawCenteredString(this.font, status, this.width / 2, this.height - 96, 0xFFFF80);
                }
            }
            default -> {
            }
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    // 点击行时把焦点从别的输入框移走，避免两个 EditBox 同时吞字符
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (view == View.EDIT) {
            syncRows();
            int perPage = Math.max(1, (this.height - (CONTENT_TOP + 20) - 96) / ROW_H);
            if (draft.size() > perPage) {
                rowOffset = Math.max(0, Math.min(draft.size() - 1,
                        rowOffset - (int) Math.signum(delta)));
                rebuildWidgets();
                return true;
            }
        } else if (view == View.LIST) {
            int perPage = Math.max(3, (this.height - CONTENT_TOP - 92) / ROW_H);
            int max = Math.max(0, BcdMacroStore.list().size() - perPage);
            if (max > 0) {
                rowOffset = Math.max(0, Math.min(max, rowOffset - (int) Math.signum(delta)));
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mod) {
        if (view == View.LIST && key == GLFW.GLFW_KEY_F2 && selected != null) {
            renameMode = true;
            rebuildWidgets();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (view == View.EDIT) {
                view = View.LIST;
                rebuildWidgets();
                return true;
            }
            if (view == View.RECORD) {
                view = View.LIST;
                rebuildWidgets();
                return true;
            }
        }
        return super.keyPressed(key, scan, mod);
    }

    @Override
    public void onClose() {
        Minecraft mc = this.minecraft != null ? this.minecraft : Minecraft.getInstance();
        mc.setScreen(parent);
    }
}
