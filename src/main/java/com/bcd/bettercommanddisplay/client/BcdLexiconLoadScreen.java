package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

// 词库加载选择：列出 lexicons 目录全部词库（含被禁用的），点击切换启用/禁用，立即重载生效
public class BcdLexiconLoadScreen extends Screen {
    private static final int ROW = 24;

    private final Screen parent;
    private final List<Row> rows = new ArrayList<>();
    private int scroll = 0;
    private int listX, listY, listW, listH;
    private Component dropStatus;
    private long dropStatusAt;
    private boolean dropOk;
    // 词库更新状态：点击「检查更新」后显示进度/结果
    private Component updateStatus;
    private long updateStatusAt;
    private boolean updateOk;
    // 词库更新清单 URL 输入框
    private EditBox urlBox;
    private String urlText = "";

    // 一行 = 一个词库（zip 内含多个词库时各占一行）
    private record Row(String modId, String cname, int count, String source) {
    }

    public BcdLexiconLoadScreen(Screen parent) {
        super(Component.translatable("screen.bcd.loadlist.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        rows.clear();
        for (Path p : LexiconManager.lexiconFiles()) {
            String n = p.getFileName().toString();
            try {
                if (n.endsWith(".zip")) {
                    for (LexiconLoader.LexiconFile f : LexiconLoader.loadZip(p)) {
                        rows.add(new Row(f.modId(), f.cname(), f.entries().size(), n));
                    }
                } else {
                    LexiconLoader.LexiconFile f = LexiconLoader.load(p);
                    rows.add(new Row(f.modId(), f.cname(), f.entries().size(), n));
                }
            } catch (Exception e) {
                BetterCommandDisplay.LOGGER.warn("[BCD] 词库加载选择：{} 读取失败：{}", n, e.toString());
            }
        }

        int panelW = Math.min(380, this.width - 20);
        listX = (this.width - panelW) / 2;
        listY = 40;
        listW = panelW;
        listH = this.height - 120;
        String cfg = BcdConfig.LEXICON_UPDATE_URL.get();
        urlText = cfg == null ? "" : cfg;
        relayout();
    }

    private void relayout() {
        clearWidgets();
        int maxRows = Math.max(1, listH / ROW);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, rows.size() - maxRows)));
        for (int i = 0; i < maxRows && i + scroll < rows.size(); i++) {
            Row r = rows.get(i + scroll);
            boolean enabled = !disabled().contains(r.modId().toLowerCase(Locale.ROOT));
            int y = listY + i * ROW;
            addRenderableWidget(Button.builder(
                            Component.translatable(enabled ? "screen.bcd.on" : "screen.bcd.off")
                                    .withStyle(enabled ? ChatFormatting.GREEN : ChatFormatting.RED),
                            b -> toggle(r.modId()))
                    .bounds(listX + listW - 64, y, 62, 18).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(this.width / 2 - 100, this.height - 32, 200, 20).build());
        // URL 输入框 + 检查更新按钮：始终显示，用户粘贴清单地址后点按钮即可联网更新
        urlBox = new EditBox(BcdFont.get(), this.width / 2 - 155, this.height - 60, 240, 18,
                Component.literal("词库更新清单 URL"));
        urlBox.setMaxLength(300);
        urlBox.setValue(urlText);
        urlBox.setResponder(v -> urlText = v);
        addRenderableWidget(urlBox);
        addRenderableWidget(Button.builder(Component.literal("检查更新"), b -> runUpdate())
                .bounds(this.width / 2 + 90, this.height - 60, 65, 18).build());
    }

    private static Set<String> disabled() {
        Set<String> out = new HashSet<>();
        try {
            for (String id : BcdConfig.LEXICON_DISABLED.get()) {
                out.add(id.toLowerCase(Locale.ROOT));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void toggle(String modId) {
        List<String> cur = new ArrayList<>(BcdConfig.LEXICON_DISABLED.get());
        boolean nowEnabled = cur.removeIf(id -> id.equalsIgnoreCase(modId));
        if (!nowEnabled) {
            cur.add(modId);
        }
        BcdConfig.LEXICON_DISABLED.set(cur);
        BetterCommandDisplay.LOGGER.info("[BCD] 词库 {} {}", modId, nowEnabled ? "已启用" : "已禁用");
        LexiconManager.reload();
        relayout();
    }

    // 一键检查并下载更新：联网在 IO 线程，UI 状态在主线程更新
    private void runUpdate() {
        // 先把输入框里的 URL 写入配置，BcdLexiconUpdater 从配置读取
        String url = urlText == null ? "" : urlText.trim();
        if (url.isEmpty()) {
            updateStatus = Component.literal("请先填写词库更新清单 URL");
            updateStatusAt = System.currentTimeMillis();
            updateOk = false;
            return;
        }
        BcdConfig.LEXICON_UPDATE_URL.set(url);
        BcdConfig.SPEC.save();
        updateStatus = Component.literal("检查更新中…");
        updateStatusAt = System.currentTimeMillis();
        updateOk = true;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        BcdLexiconUpdater.checkAndUpdateAsync(
                r -> mc.execute(() -> {
                    updateStatusAt = System.currentTimeMillis();
                    if (r.failed() == 0) {
                        updateOk = true;
                        updateStatus = Component.literal(
                                r.updated() > 0 ? "已更新 " + r.updated() + " 个词库" : "已是最新版本");
                    } else {
                        updateOk = false;
                        updateStatus = Component.literal(
                                "更新 " + r.updated() + " 成功 / " + r.failed() + " 失败");
                    }
                    rebuildWidgets();
                }),
                e -> mc.execute(() -> {
                    updateStatusAt = System.currentTimeMillis();
                    updateOk = false;
                    updateStatus = Component.literal("更新失败：" + (e.getMessage() == null ? e.toString() : e.getMessage()));
                }));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= listX && mouseX <= listX + listW && mouseY >= listY && mouseY <= listY + listH) {
            scroll -= (int) delta;
            relayout();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
        super.renderBackground(g);
        // 世界内只画半透明渐变底，聊天记录会透上来压住列表文字，补一层深色底隔离
        g.fill(0, 0, this.width, this.height, 0xE0101014);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(BcdFont.get(), this.title, this.width / 2, 12, 0xFFFFFF);
        g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.loadlist.hint"),
                this.width / 2, 26, 0xA0A0A0);
        g.fill(listX - 2, listY - 2, listX + listW + 2, listY + Math.max(1, listH / ROW) * ROW + 2, 0x60000000);
        int maxRows = Math.max(1, listH / ROW);
        for (int i = 0; i < maxRows && i + scroll < rows.size(); i++) {
            Row r = rows.get(i + scroll);
            int y = listY + i * ROW;
            boolean enabled = !disabled().contains(r.modId().toLowerCase(Locale.ROOT));
            String name = (r.cname().isBlank() ? r.modId() : r.cname()) + "（" + r.count() + " 条）";
            int color = enabled ? 0xFFFFFF : 0x707070;
            g.drawString(BcdFont.get(), clip(name, listW - 80), listX + 4, y + 5, color, false);
            g.drawString(BcdFont.get(), clip(r.source(), listW - 80), listX + 4, y + 14, 0x606060, false);
        }
        if (rows.isEmpty()) {
            g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.browser.empty"),
                    this.width / 2, listY + 20, 0x808080);
        }
        // 底部状态行：优先显示词库更新结果（5 秒内），否则显示拖拽导入状态/提示
        long now = System.currentTimeMillis();
        if (updateStatus != null && now - updateStatusAt < 5000) {
            g.drawCenteredString(BcdFont.get(), updateStatus, this.width / 2, this.height - 78,
                    updateOk ? 0x55FF55 : 0xFF5555);
        } else if (dropStatus != null && now - dropStatusAt < 5000) {
            g.drawCenteredString(BcdFont.get(), dropStatus, this.width / 2, this.height - 78,
                    dropOk ? 0x55FF55 : 0xFF5555);
        } else {
            g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.drop_hint"),
                    this.width / 2, this.height - 78, 0x707070);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    // 词库列表页同样支持拖拽导入，导入后立即刷新列表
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
        dropStatusAt = System.currentTimeMillis();
        dropOk = true;
        dropStatus = Component.translatable("screen.bcd.importing", paths.size());
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        new Thread(() -> {
            long deadline = System.currentTimeMillis() + 30000;
            while (pending.get() > 0 && System.currentTimeMillis() < deadline) {
                try { Thread.sleep(50); } catch (InterruptedException e) { break; }
            }
            mc.execute(() -> {
                dropStatusAt = System.currentTimeMillis();
                if (ok.get() > 0) {
                    dropOk = true;
                    dropStatus = Component.translatable("screen.bcd.drop_ok", ok.get(), entries.get());
                    this.rebuildWidgets();
                } else {
                    dropOk = false;
                    dropStatus = Component.translatable("screen.bcd.drop_fail",
                            firstErr.get() == null ? "" : firstErr.get());
                }
            });
        }, "BCD-DropImport-Wait").start();
    }

    private String clip(String s, int width) {
        if (BcdFont.get().width(s) <= width) {
            return s;
        }
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (BcdFont.get().width(sb + String.valueOf(c) + "..") > width) {
                break;
            }
            sb.append(c);
        }
        return sb + "..";
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }
}
