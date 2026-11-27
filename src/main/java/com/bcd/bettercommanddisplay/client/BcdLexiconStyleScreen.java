package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconLoader;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 自定义词库子页面：给同一模组挑风格词库，并允许把单条指令映射到别的词库
public class BcdLexiconStyleScreen extends Screen {
    private static final int ROW = 18;
    private final Screen parent;
    // mod_id -> 该模组可用的风格列表（首位是默认版本）
    private final Map<String, List<LexiconLoader.LexiconFile>> variants = new LinkedHashMap<>();
    private final List<String> modIds = new ArrayList<>();
    private final List<String> overrides = new ArrayList<>();
    private int scroll = 0;
    private int listX, listY, listW, listH;
    private EditBox overrideBox;

    public BcdLexiconStyleScreen(Screen parent) {
        super(Component.translatable("screen.bcd.style.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        variants.clear();
        modIds.clear();
        for (LexiconLoader.LexiconFile f : LexiconManager.candidates()) {
            variants.computeIfAbsent(f.modId(), k -> new ArrayList<>()).add(f);
        }
        modIds.addAll(variants.keySet());
        modIds.sort(String::compareToIgnoreCase);
        overrides.clear();
        try {
            overrides.addAll(BcdConfig.COMMAND_OVERRIDE.get());
        } catch (Exception ignored) {
        }

        listX = this.width / 2 - 155;
        listY = 44;
        listW = 310;
        listH = this.height - listY - 74;

        overrideBox = new EditBox(BcdFont.get(), listX, this.height - 62, 232, 18,
                Component.translatable("screen.bcd.style.override_hint"));
        overrideBox.setMaxLength(160);
        overrideBox.setHint(Component.translatable("screen.bcd.style.override_hint"));
        addRenderableWidget(overrideBox);
        addRenderableWidget(Button.builder(Component.translatable("screen.bcd.style.add"), b -> addOverride())
                .bounds(listX + 236, this.height - 62, 74, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> {
            BcdConfig.SPEC.save();
            LexiconManager.reload();
            this.minecraft.setScreen(parent);
        }).bounds(listX, this.height - 38, 310, 18).build());
    }

    // 当前给该 mod_id 选中的风格；未配置返回 ""
    private String currentStyle(String modId) {
        for (String s : safeStyles()) {
            int eq = s.indexOf('=');
            if (eq > 0 && s.substring(0, eq).trim().equalsIgnoreCase(modId)) {
                return s.substring(eq + 1).trim();
            }
        }
        return "";
    }

    private List<String> safeStyles() {
        try {
            return new ArrayList<>(BcdConfig.LEXICON_STYLE.get());
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    // 点一行：在"默认 → 各风格 → 回到默认"之间循环
    private void cycleStyle(String modId) {
        List<LexiconLoader.LexiconFile> list = variants.get(modId);
        if (list == null || list.isEmpty()) {
            return;
        }
        List<String> styles = new ArrayList<>();
        for (LexiconLoader.LexiconFile f : list) {
            String st = f.style() == null ? "" : f.style().trim();
            if (!st.isEmpty() && !styles.contains(st)) {
                styles.add(st);
            }
        }
        if (styles.isEmpty()) {
            return;
        }
        String cur = currentStyle(modId);
        String next;
        int idx = styles.indexOf(cur);
        if (idx < 0) {
            next = styles.get(0);
        } else if (idx + 1 >= styles.size()) {
            next = "";
        } else {
            next = styles.get(idx + 1);
        }
        List<String> out = new ArrayList<>();
        for (String s : safeStyles()) {
            int eq = s.indexOf('=');
            if (eq > 0 && s.substring(0, eq).trim().equalsIgnoreCase(modId)) {
                continue;
            }
            out.add(s);
        }
        if (!next.isEmpty()) {
            out.add(modId + "=" + next);
        }
        BcdConfig.LEXICON_STYLE.set(out);
        BetterCommandDisplay.LOGGER.info("[BCD] 词库 {} 风格改为 {}", modId, next.isEmpty() ? "默认" : next);
    }

    private void addOverride() {
        String text = overrideBox.getValue().trim();
        if (text.isEmpty() || !text.contains("=")) {
            overrideBox.setValue("");
            return;
        }
        String key = text.substring(0, text.indexOf('=')).trim();
        if (!key.startsWith("/")) {
            key = "/" + key;
        }
        String pair = key + "=" + text.substring(text.indexOf('=') + 1).trim();
        List<String> out = new ArrayList<>(overrides);
        for (String s : overrides) {
            if (s.substring(0, Math.max(0, s.indexOf('='))).trim().equalsIgnoreCase(key)) {
                out.remove(s);
            }
        }
        out.add(pair);
        overrides.clear();
        overrides.addAll(out);
        BcdConfig.COMMAND_OVERRIDE.set(new ArrayList<>(overrides));
        overrideBox.setValue("");
        BetterCommandDisplay.LOGGER.info("[BCD] 新增指令映射：{}", pair);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(BcdFont.get(), this.title, this.width / 2, 16, 0xFFFFFF);
        g.drawCenteredString(BcdFont.get(), BcdTextCache.get("screen.bcd.style.hint"),
                this.width / 2, 30, 0xA0A0A0);

        g.fill(listX, listY, listX + listW, listY + listH, 0x80101018);
        g.renderOutline(listX, listY, listW, listH, 0xFF3C3C50);

        int rows = Math.max(1, listH / ROW);
        int maxScroll = Math.max(0, modIds.size() - rows);
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        for (int i = 0; i < rows && i + scroll < modIds.size(); i++) {
            String modId = modIds.get(i + scroll);
            int y = listY + i * ROW;
            boolean hover = mouseX >= listX && mouseX <= listX + listW && mouseY >= y && mouseY < y + ROW;
            if (hover) {
                g.fill(listX + 1, y, listX + listW - 1, y + ROW - 1, 0x30FFFFFF);
            }
            List<LexiconLoader.LexiconFile> list = variants.get(modId);
            String name = LexiconManager.modDisplayName(modId);
            List<String> styles = new ArrayList<>();
            for (LexiconLoader.LexiconFile f : list) {
                if (f.style() != null && !f.style().isBlank() && !styles.contains(f.style())) {
                    styles.add(f.style());
                }
            }
            String chosen = currentStyle(modId);
            String right = styles.isEmpty()
                    ? BcdTextCache.get("screen.bcd.style.no_style")
                    : (chosen.isEmpty() ? styles.get(0) : chosen) + "  (" + styles.size() + ")";
            g.drawString(BcdFont.get(), name + "  " + modId, listX + 6, y + 5, 0xE0E0E0, false);
            int rightW = BcdFont.get().width(right);
            g.drawString(BcdFont.get(), right, listX + listW - 8 - rightW, y + 5,
                    chosen.isEmpty() ? 0x909090 : 0x60E060, false);
        }

        // 指令映射区：列在列表下方的输入框上方
        int oy = this.height - 88;
        g.drawString(BcdFont.get(), BcdTextCache.get("screen.bcd.style.override_title"),
                listX, oy, 0xFFFF55, false);
        StringBuilder sb = new StringBuilder();
        for (String s : overrides) {
            if (sb.length() > 0) {
                sb.append("  ");
            }
            sb.append(s);
        }
        g.drawString(BcdFont.get(), sb.length() == 0
                        ? BcdTextCache.get("screen.bcd.style.override_empty") : sb.toString(),
                listX + 80, oy, 0x909090, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        // 列表行：循环切换风格
        if (mouseX >= listX && mouseX <= listX + listW && mouseY >= listY && mouseY < listY + listH) {
            int idx = (int) ((mouseY - listY) / ROW) + scroll;
            if (idx >= 0 && idx < modIds.size()) {
                cycleStyle(modIds.get(idx));
                return true;
            }
        }
        // 映射行：点一下删掉
        int oy = this.height - 88;
        if (mouseY >= oy - 2 && mouseY <= oy + 10 && mouseX >= listX + 80) {
            if (!overrides.isEmpty()) {
                overrides.remove(overrides.size() - 1);
                BcdConfig.COMMAND_OVERRIDE.set(new ArrayList<>(overrides));
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int rows = Math.max(1, listH / ROW);
        int maxScroll = Math.max(0, modIds.size() - rows);
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(delta) * 2));
        return true;
    }

    @Override
    public void onClose() {
        BcdConfig.SPEC.save();
        this.minecraft.setScreen(parent);
    }
}
