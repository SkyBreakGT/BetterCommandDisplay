package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 词库释义编辑器：列出所选词库中未翻译词条，逐条填写后写回原 .json 文件
public class BcdLexiconEditorScreen extends Screen {
    private static final int ROW = 16;
    // 会话内记忆的选中词库与滚动位置
    private static String selected = null;

    private final Screen parent;
    private final Map<String, String> edits = new HashMap<>();
    private final List<String> mods = new ArrayList<>();
    private EditBox[] boxes = new EditBox[0];
    private final List<LexiconEntry> bound = new ArrayList<>();
    private Button fileBtn, exportBtn, uploadBtn, saveBtn, closeBtn;
    private boolean dragging = false;
    private int dragOffX, dragOffY;
    private int scroll = 0;
    private int px, py, panelW, panelH;
    private int listX, listY, listW, listH, maxRows;

    public BcdLexiconEditorScreen(Screen parent) {
        super(Component.translatable("screen.bcd.editor.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        mods.clear();
        mods.addAll(LexiconManager.files().keySet().stream().sorted().toList());
        String serverFile = serverFile();
        if (selected == null || !mods.contains(selected)) {
            selected = serverFile != null ? serverFile : (mods.isEmpty() ? null : mods.get(0));
        }
        int idx = mods.indexOf(selected);
        if (idx >= 0) {
            selected = mods.get(idx);
        }

        // 面板宽度跟随屏幕，避免窄屏（320 GUI 宽）把保存按钮切掉
        panelW = Math.min(380, Math.max(240, this.width - 4));
        panelH = Math.max(160, Math.min(this.height - 100, 300));
        px = Math.max(2, (this.width - panelW) / 2);
        py = Math.max(2, (this.height - panelH) / 2 - 10);

        // 顶部三个按钮按面板宽度均分：固定 150/108/108 在窄屏上会把保存按钮顶出面板
        int bw = topButtonW();
        fileBtn = Button.builder(fileLabel(), b -> {
                    if (!mods.isEmpty()) {
                        selected = mods.get((mods.indexOf(selected) + 1) % mods.size());
                        b.setMessage(fileLabel());
                        scroll = 0;
                        edits.clear();
                        rebind();
                    }
                }).bounds(px + 3, py + 17, bw, 16).build();

        exportBtn = Button.builder(Component.translatable("screen.bcd.editor.export"), b -> doExport())
                .bounds(px + 7 + bw, py + 17, bw, 16).build();
        uploadBtn = Button.builder(Component.translatable("screen.bcd.editor.upload"), b -> doUpload())
                .bounds(px + 11 + bw * 2, py + 17, bw, 16).build();
        saveBtn = Button.builder(Component.translatable("screen.bcd.editor.save"), b -> save())
                .bounds(px + 15 + bw * 3, py + 17, bw, 16).build();
        closeBtn = Button.builder(Component.literal("X"), b -> onClose())
                .bounds(px + panelW - 16, py + 1, 14, 13).build();
        addRenderableWidget(fileBtn);
        addRenderableWidget(exportBtn);
        addRenderableWidget(uploadBtn);
        addRenderableWidget(saveBtn);
        addRenderableWidget(closeBtn);

        listX = px + 3;
        listY = py + 44;
        listW = panelW - 6;
        listH = panelH - 56;
        maxRows = Math.max(1, listH / ROW);
        bound.clear();
        for (int i = 0; i < maxRows; i++) {
            bound.add(null);
        }
        boxes = new EditBox[maxRows];
        for (int i = 0; i < maxRows; i++) {
            int row = i;
            EditBox box = new EditBox(BcdFont.get(), 0, 0, 10, 14, Component.empty());
            box.setMaxLength(256);
            box.setVisible(false);
            box.setResponder(s -> {
                LexiconEntry e = bound.get(row);
                if (e != null) {
                    edits.put(e.key(), s);
                }
            });
            boxes[row] = box;
            addRenderableWidget(box);
        }
        rebind();
    }

    private Component fileLabel() {
        if (selected == null) {
            return Component.translatable("screen.bcd.editor.file", "-");
        }
        LexiconLoader.LexiconFile f = LexiconManager.files().get(selected);
        String name = f != null && !f.cname().isBlank() ? f.cname() : selected;
        return Component.translatable("screen.bcd.editor.file", name);
    }

    // 当前服务器的词库文件（server-<地址>），单机或未生成时为 null
    private static String serverFile() {
        String tag = LexiconExporter.currentServerTag();
        return tag != null ? "server-" + tag : null;
    }

    // 待翻译列表每帧都要用：同一个词库 + 词库版本不变时复用，避免逐帧排序整份词库
    private String cacheSel = null;
    private int cacheRev = -1;
    private List<LexiconEntry> cacheList = List.of();

    private List<LexiconEntry> untranslated() {
        if (selected == null) {
            return List.of();
        }
        int rev = LexiconManager.version();
        if (selected.equals(cacheSel) && rev == cacheRev) {
            return cacheList;
        }
        LexiconLoader.LexiconFile f = LexiconManager.files().get(selected);
        if (f == null) {
            cacheSel = selected;
            cacheRev = rev;
            cacheList = List.of();
            return cacheList;
        }
        List<LexiconEntry> out = new ArrayList<>();
        for (LexiconEntry e : f.entries()) {
            if (e.value().isEmpty()) {
                out.add(e);
            }
        }
        out.sort(Comparator.comparing(LexiconEntry::key));
        cacheSel = selected;
        cacheRev = rev;
        cacheList = out;
        return out;
    }

    // 滚动或换文件后重新绑定可见行的输入框
    private void rebind() {
        List<LexiconEntry> list = untranslated();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - maxRows)));
        for (int i = 0; i < maxRows; i++) {
            LexiconEntry e = i + scroll < list.size() ? list.get(i + scroll) : null;
            bound.set(i, e);
            EditBox box = boxes[i];
            box.setVisible(e != null);
            if (e != null) {
                box.setPosition(listX + 130, listY + i * ROW + 1);
                box.setWidth(listW - 134);
                box.setValue(edits.getOrDefault(e.key(), ""));
            }
        }
    }

    private void save() {
        if (selected == null) {
            return;
        }
        LexiconLoader.LexiconFile f = LexiconManager.files().get(selected);
        if (f == null) {
            return;
        }
        // 只允许写回词库目录内的文件：mod_id 来自词库文件头，不能被当成路径片段
        Path src = LexiconManager.sourceFileOf(selected, f.style());
        if (src == null) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 标识非法，已拒绝写回", selected);
            toast(Component.translatable("screen.bcd.editor.no_zip"));
            return;
        }
        if (!Files.exists(src)) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 来自 zip 包，不支持写回", selected);
            toast(Component.translatable("screen.bcd.editor.no_zip"));
            return;
        }
        // 只按 key 回填已编辑的释义，防止保存前的重载造成条目失配
        List<LexiconEntry> updated = new ArrayList<>();
        for (LexiconEntry e : f.entries()) {
            String v = edits.get(e.key());
            updated.add(v != null ? new LexiconEntry(e.key(), v, e.type(), e.nbtSchema(), e.idSegments(), e.detail()) : e);
        }
        try {
            LexiconExporter.writeTo(src, f.modId(), f.cname(), updated, f.author());
        } catch (Exception ex) {
            BetterCommandDisplay.LOGGER.warn("[BCD] 词库 {} 保存失败：{}", selected, ex.toString());
            toast(Component.translatable("screen.bcd.export_fail"));
            return;
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 词库 {} 保存完成，共 {} 条，重载词库", selected, updated.size());
        edits.clear();
        LexiconManager.reload();
        toast(Component.translatable("screen.bcd.editor.saved"));
        rebind();
    }

    private void doUpload() {
        if (selected == null) {
            return;
        }
        uploadBtn.setMessage(Component.translatable("screen.bcd.editor.uploading"));
        BcdLexiconUploader.uploadAsync(selected, r -> {
            uploadBtn.setMessage(Component.translatable("screen.bcd.editor.upload"));
            toast(Component.literal(r.message()));
        });
    }

    private void doExport() {
        if (selected == null) {
            return;
        }
        toast(Component.translatable("screen.bcd.exporting"));
        LexiconExporter.exportAsync(selected,
                file -> toast(Component.translatable("message.bcd.exported_path", file.toString())),
                err -> {
                    BetterCommandDisplay.LOGGER.warn("[BCD] 导出词库 {} 失败：{}", selected, err.toString());
                    toast(Component.translatable("screen.bcd.export_fail"));
                });
    }

    private void toast(Component msg) {
        if (this.minecraft != null && this.minecraft.player != null) {
            this.minecraft.player.displayClientMessage(msg, false);
        }
    }

    // 条目身份定位所属词库文件（zip 来源同样返回，写回时再拒绝）
    // 词库重载会整体换一批新对象，引用比较会失效，再按内容相等兜底
    public static LexiconLoader.LexiconFile ownerOf(LexiconEntry entry) {
        if (entry == null) {
            return null;
        }
        for (var kv : LexiconManager.files().entrySet()) {
            for (LexiconEntry e : kv.getValue().entries()) {
                if (e == entry) {
                    return kv.getValue();
                }
            }
        }
        for (var kv : LexiconManager.files().entrySet()) {
            for (LexiconEntry e : kv.getValue().entries()) {
                if (e.equals(entry)) {
                    return kv.getValue();
                }
            }
        }
        return null;
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        // 浮动面板，不做全屏暗化
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(px, py, px + panelW, py + panelH, 0xB0000000);
        boolean onBar = mouseY >= py && mouseY <= py + 15 && mouseX >= px && mouseX <= px + panelW - 16;
        g.fill(px, py, px + panelW, py + 15, onBar ? 0x60506090 : 0x40405070);
        g.drawString(BcdFont.get(), this.title, px + 5, py + 4, 0xFFFFFF, false);
        g.drawString(BcdFont.get(), "[X]", px + panelW - 15, py + 4, 0xFF9090, false);

        List<LexiconEntry> list = untranslated();
        g.drawString(BcdFont.get(), BcdTextCache.get("screen.bcd.editor.count", list.size()),
                px + 3, py + 35, 0x808080, false);
        g.fill(listX, listY, listX + listW, listY + listH, 0x40000000);
        if (list.isEmpty()) {
            g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.editor.empty"),
                    listX + listW / 2, listY + listH / 2 - 4, 0x808080);
        }
        for (int i = 0; i < maxRows && i + scroll < list.size(); i++) {
            LexiconEntry e = list.get(i + scroll);
            int y = listY + i * ROW;
            boolean hover = mouseX >= listX && mouseX <= listX + listW && mouseY >= y && mouseY < y + ROW;
            if (hover) {
                g.fill(listX, y, listX + listW, y + ROW, 0x30FFFFFF);
            }
            g.drawString(BcdFont.get(), clip(e.key(), 124), listX + 4, y + 4, 0xFFFFFF, false);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    // 顶部三按钮等分宽度（左右各 3px、按钮间 4px）
    private int topButtonW() {
        return (panelW - 18) / 4;
    }

    private void relayout() {
        int bw = topButtonW();
        fileBtn.setPosition(px + 3, py + 17);
        fileBtn.setWidth(bw);
        exportBtn.setPosition(px + 7 + bw, py + 17);
        exportBtn.setWidth(bw);
        uploadBtn.setPosition(px + 11 + bw * 2, py + 17);
        uploadBtn.setWidth(bw);
        saveBtn.setPosition(px + 15 + bw * 3, py + 17);
        saveBtn.setWidth(bw);
        closeBtn.setPosition(px + panelW - 16, py + 1);
        listX = px + 3;
        listY = py + 44;
        rebind();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseY >= py && mouseY <= py + 15
                && mouseX >= px && mouseX <= px + panelW - 16) {
            dragging = true;
            dragOffX = (int) (mouseX - px);
            dragOffY = (int) (mouseY - py);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging) {
            px = Math.max(2, Math.min(this.width - panelW - 2, (int) mouseX - dragOffX));
            py = Math.max(2, Math.min(this.height - panelH - 2, (int) mouseY - dragOffY));
            for (AbstractWidget w : new AbstractWidget[]{fileBtn, exportBtn, saveBtn, closeBtn}) {
                if (w != null) {
                    w.setFocused(false);
                }
            }
            relayout();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragging = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseY >= listY && mouseY <= listY + listH && mouseX >= listX && mouseX <= listX + listW) {
            scroll -= (int) delta;
            rebind();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private String clip(String s, int width) {
        if (BcdFont.get().width(s) <= width) {
            return s;
        }
        int keep = (width - 10) / 6;
        return s.length() > keep ? s.substring(0, keep) + "..." : s;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }
}
