package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.lexicon.LexiconEntry;
import com.bcd.bettercommanddisplay.lexicon.LexiconManager;
import com.bcd.bettercommanddisplay.suggest.BcdSmartSearch;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class BcdNbtGeneratorScreen extends Screen {
    private static final int W = 300;
    private static final int HEAD = 24;
    private static final int LIST_TOP = 160;
    private static final int H = 238;
    private static final int SUG_VISIBLE = 5;
    private static final int SUG_ROW = 10;
    private static final int SUG_MAX = 80;

    private final Screen parent;
    private EditBox itemBox, countBox, nameBox, enchBox, extraBox;
    private Button genBtn;
    private Component status;
    private int px, py;

    private EditBox sugField;
    private String sugType = "";
    private String sugSig = "";
    private List<LexiconEntry> sugList = List.of();
    private int hoverSug = -1;
    private int sugScroll = 0;

    public BcdNbtGeneratorScreen(Screen parent) {
        super(Component.translatable("screen.bcd.nbtgen.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        px = Math.max(2, (this.width - W) / 2);
        py = Math.max(2, (this.height - H) / 2 - 10);
        itemBox = field(px + 8, py + 26, "screen.bcd.nbtgen.item", "");
        countBox = field(px + 8, py + 54, "screen.bcd.nbtgen.count", "1");
        nameBox = field(px + 8, py + 82, "screen.bcd.nbtgen.name", "");
        enchBox = field(px + 8, py + 110, "screen.bcd.nbtgen.ench", "");
        extraBox = field(px + 8, py + 138, "screen.bcd.nbtgen.extra", "");
        sugSig = "";
        sugField = null;
        sugList = List.of();
        setInitialFocus(itemBox);
        genBtn = Button.builder(Component.translatable("screen.bcd.nbtgen.generate"), b -> generate())
                .bounds(px + 8, py + H - 24, W - 16, 18).build();
        addRenderableWidget(genBtn);
    }

    private EditBox field(int x, int y, String hintKey, String value) {
        EditBox box = new EditBox(BcdFont.get(), x, y, W - 16, 18, Component.empty());
        box.setMaxLength(256);
        box.setHint(Component.translatable(hintKey));
        box.setValue(value);
        addRenderableWidget(box);
        return box;
    }

    private void generate() {
        String item = resolve(itemBox.getValue().trim(), "item");
        if (item.isEmpty()) {
            status = Component.translatable("screen.bcd.nbtgen.need_item");
            setFocused(itemBox);
            return;
        }
        if (!isRegistryId(item)) {
            status = Component.translatable("screen.bcd.nbtgen.bad_item", itemBox.getValue().trim());
            setFocused(itemBox);
            return;
        }
        int count = 1;
        try {
            count = Math.max(1, Math.min(6400, Integer.parseInt(countBox.getValue().trim())));
        } catch (NumberFormatException ignored) {
        }
        StringBuilder nbt = new StringBuilder();
        String name = nameBox.getValue().trim();
        if (!name.isEmpty()) {
            String json = name.replace("\\", "\\\\").replace("\"", "\\\"");
            String snbt = json.replace("\\", "\\\\").replace("'", "\\'");
            nbt.append("display:{Name:'{\"text\":\"").append(snbt).append("\"}'}");
        }
        String ench = enchBox.getValue().trim();
        if (!ench.isEmpty()) {
            StringBuilder list = new StringBuilder();
            for (String part : ench.split("[,，、;；]")) {
                EnchantInput ei = splitEnchant(part);
                if (ei.name().isEmpty()) {
                    continue;
                }
                String id = resolve(ei.name(), "enchantment");
                if (!id.isEmpty() && !id.contains(":") && id.matches("[a-z0-9_.\\-/]+")) {
                    id = "minecraft:" + id;
                }
                if (!isRegistryId(id)) {
                    status = Component.translatable("screen.bcd.nbtgen.bad_ench", ei.name());
                    setFocused(enchBox);
                    return;
                }
                if (list.length() > 0) {
                    list.append(',');
                }
                list.append("{id:\"").append(id).append("\",lvl:").append(ei.level()).append('}');
            }
            if (list.length() > 0) {
                if (nbt.length() > 0) {
                    nbt.append(',');
                }
                nbt.append("Enchantments:[").append(list).append(']');
            }
        }
        String extra = extraBox.getValue().trim();
        if (!extra.isEmpty()) {
            if (extra.startsWith("{")) {
                extra = extra.substring(1);
            }
            if (extra.endsWith("}")) {
                extra = extra.substring(0, extra.length() - 1);
            }
            extra = extra.trim();
            if (!extra.isEmpty()) {
                if (nbt.length() > 0) {
                    nbt.append(',');
                }
                nbt.append(extra);
            }
        }
        String itemArg = item;
        if (nbt.length() > 0) {
            int open = item.indexOf('{');
            if (open >= 0 && item.endsWith("}")) {
                String inside = item.substring(open + 1, item.length() - 1).trim();
                itemArg = item.substring(0, item.length() - 1)
                        + (inside.isEmpty() ? "" : ",") + nbt + "}";
            } else {
                itemArg = item + "{" + nbt + "}";
            }
        }
        String cmd = "/give @s " + itemArg + " " + count;
        BcdLog.command("NBT 生成器", cmd);
        Screen back = parent instanceof BcdChatScreen bcd ? bcd.returnScreen() : null;
        this.minecraft.setScreen(new BcdChatScreen(cmd, back));
    }

    private static boolean isRegistryId(String s) {
        if (s.isEmpty()) {
            return false;
        }
        int brace = s.indexOf('{');
        String head = brace >= 0 ? s.substring(0, brace) : s;
        for (int i = 0; i < head.length(); i++) {
            char c = head.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_'
                    || c == ':' || c == '.' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static String resolve(String raw, String type) {
        if (raw.isEmpty() || raw.contains(":")) {
            return raw;
        }
        String q = raw.toLowerCase(Locale.ROOT);
        List<LexiconEntry> byValue = new ArrayList<>();
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (!type.equals(e.type())) {
                continue;
            }
            String key = LexiconManager.keyLower(e);
            if (key.equals(q) || key.equals("minecraft:" + q)) {
                return e.key();
            }
            if (e.value() != null && e.value().equalsIgnoreCase(raw)) {
                byValue.add(e);
            }
        }
        if (byValue.size() == 1) {
            return byValue.get(0).key();
        }
        LexiconEntry vanilla = null;
        for (LexiconEntry e : byValue) {
            if (!e.key().contains(":")) {
                if (vanilla != null) {
                    return raw;
                }
                vanilla = e;
            }
        }
        return vanilla == null ? raw : vanilla.key();
    }

    private static LexiconEntry uniqueMatch(String raw, String type) {
        String q = raw.toLowerCase(Locale.ROOT);
        LexiconEntry valueHit = null;
        int hits = 0;
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (!type.equals(e.type())) {
                continue;
            }
            String key = LexiconManager.keyLower(e);
            if (key.equals(q) || key.equals("minecraft:" + q)) {
                return e;
            }
            if (e.value() != null && e.value().equalsIgnoreCase(raw)) {
                valueHit = e;
                hits++;
            }
        }
        return hits == 1 ? valueHit : null;
    }

    private record EnchantInput(String name, int level) {
    }

    private static EnchantInput splitEnchant(String raw) {
        String s = raw.replace('\u3000', ' ').replace('\u00A0', ' ').trim();
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) >= '0' && s.charAt(end - 1) <= '9') {
            end--;
        }
        String name = s.substring(0, end).trim();
        int level = 1;
        if (end < s.length()) {
            try {
                level = Math.max(1, Math.min(255, Integer.parseInt(s.substring(end))));
            } catch (NumberFormatException ignored) {
            }
        }
        return new EnchantInput(name, level);
    }

    private String currentSig() {
        if (sugField == null) {
            return "";
        }
        return sugType + '|' + sugQuery(sugField) + '|' + LexiconManager.version();
    }

    private String sugQuery(EditBox box) {
        String q = box.getValue().trim();
        if (box == enchBox) {
            q = splitEnchant(lastEnchPart(q)).name();
        } else if (box == itemBox) {
            int brace = q.indexOf('{');
            if (brace >= 0) {
                q = q.substring(0, brace).trim();
            }
        }
        return q;
    }

    private void updateSuggestions() {
        EditBox box = itemBox.isFocused() ? itemBox : (enchBox.isFocused() ? enchBox : null);
        if (box == null) {
            sugField = null;
            sugList = List.of();
            return;
        }
        sugField = box;
        sugType = box == itemBox ? "item" : "enchantment";
        String sig = currentSig();
        if (sig.equals(sugSig)) {
            return;
        }
        sugSig = sig;
        sugScroll = 0;
        String query = sugQuery(box);
        if (uniqueMatch(query, sugType) != null) {
            sugList = List.of();
            return;
        }
        String q = BcdSmartSearch.normalize(query);
        if (q.isEmpty()) {
            if (box == enchBox) {
                List<LexiconEntry> all = new ArrayList<>();
                for (LexiconEntry e : LexiconManager.snapshot()) {
                    if ("enchantment".equals(e.type())) {
                        all.add(e);
                    }
                }
                all.sort(Comparator.comparing(LexiconEntry::key));
                sugList = all.size() > SUG_MAX ? new ArrayList<>(all.subList(0, SUG_MAX)) : all;
            } else {
                sugList = List.of();
            }
            return;
        }
        List<LexiconEntry> pool = new ArrayList<>();
        for (LexiconEntry e : LexiconManager.snapshot()) {
            if (sugType.equals(e.type())) {
                pool.add(e);
            }
        }
        try {
            sugList = BcdSmartSearch.rank(pool, query, SUG_MAX);
        } catch (Throwable e) {
            List<LexiconEntry> out = new ArrayList<>();
            for (LexiconEntry en : pool) {
                if (LexiconManager.keyLower(en).contains(q)
                        || LexiconManager.valueLower(en).contains(q)) {
                    out.add(en);
                    if (out.size() >= SUG_MAX) {
                        break;
                    }
                }
            }
            sugList = out;
        }
    }

    private static boolean isEnchSep(char c) {
        return c == ',' || c == '，' || c == '、' || c == ';' || c == '；';
    }

    private static int lastEnchCut(String raw) {
        int cut = -1;
        for (int i = 0; i < raw.length(); i++) {
            if (isEnchSep(raw.charAt(i))) {
                cut = i;
            }
        }
        return cut;
    }

    private static String lastEnchPart(String raw) {
        int cut = lastEnchCut(raw);
        return cut < 0 ? raw : raw.substring(cut + 1);
    }

    private static List<String> enchParts(String raw) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i <= raw.length(); i++) {
            if (i == raw.length() || isEnchSep(raw.charAt(i))) {
                String p = raw.substring(start, i).trim();
                if (!p.isEmpty()) {
                    out.add(p);
                }
                start = i + 1;
            }
        }
        return out;
    }

    private static boolean partMatches(String part, LexiconEntry e) {
        EnchantInput ei = splitEnchant(part);
        return ei.name().equalsIgnoreCase(e.key()) || ei.name().equalsIgnoreCase(e.value());
    }

    private static boolean sameId(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT);
        String y = b.toLowerCase(Locale.ROOT);
        return x.equals(y) || x.equals("minecraft:" + y) || y.equals("minecraft:" + x);
    }

    private static boolean enchPicked(String raw, LexiconEntry e) {
        int cut = lastEnchCut(raw);
        if (cut < 0) {
            return false;
        }
        for (String p : enchParts(raw.substring(0, cut + 1))) {
            if (partMatches(p, e)) {
                return true;
            }
        }
        return false;
    }

    private static String unselectEnch(String raw, LexiconEntry e) {
        int cut = lastEnchCut(raw);
        if (cut < 0) {
            return null;
        }
        List<String> parts = enchParts(raw.substring(0, cut + 1));
        StringBuilder sb = new StringBuilder();
        boolean hit = false;
        for (String p : parts) {
            if (partMatches(p, e)) {
                hit = true;
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(p);
        }
        if (!hit) {
            return null;
        }
        return sb.length() == 0 ? "" : sb + ", ";
    }

    private void pickEnch(LexiconEntry entry) {
        String raw = enchBox.getValue();
        String unselected = unselectEnch(raw, entry);
        if (unselected != null) {
            enchBox.setValue(unselected);
            setFocused(enchBox);
            return;
        }
        int cut = lastEnchCut(raw);
        String prefix = cut < 0 ? "" : raw.substring(0, cut + 1);
        String lastText = cut < 0 ? raw : raw.substring(cut + 1);
        EnchantInput last = splitEnchant(lastText);
        int level = last.level();
        String tail = level > 1 ? " " + level : "";
        String base;
        if (last.name().isEmpty()) {
            base = prefix;
        } else if (!isRegistryId(last.name()) || sameId(last.name(), entry.key())) {
            base = prefix;
        } else {
            base = prefix + lastText.trim() + ", ";
        }
        enchBox.setValue(base + entry.key() + tail + ", ");
        setFocused(enchBox);
    }

    private int[] sugRect() {
        if (sugField == null || sugList.isEmpty()) {
            return null;
        }
        return new int[]{px + 8, py + LIST_TOP, W - 16, Math.min(sugList.size(), SUG_VISIBLE)};
    }

    private void applySuggestion(LexiconEntry entry) {
        if (sugField == enchBox) {
            pickEnch(entry);
            return;
        }
        String raw = itemBox.getValue();
        int brace = raw.indexOf('{');
        String tail = brace >= 0 ? raw.substring(brace) : "";
        itemBox.setValue(entry.key() + tail);
        setFocused(itemBox);
        sugSig = currentSig();
        sugList = List.of();
        sugScroll = 0;
    }

    private boolean canQuickPick() {
        return sugField != null && !sugList.isEmpty() && !sugQuery(sugField).isEmpty();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_TAB && canQuickPick()) {
            applySuggestion(sugList.get(Math.min(sugScroll, sugList.size() - 1)));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (canQuickPick()) {
                applySuggestion(sugList.get(Math.min(sugScroll, sugList.size() - 1)));
            } else {
                generate();
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int[] r = sugRect();
        if (r != null && button == 0
                && mouseX >= r[0] && mouseX <= r[0] + r[2]
                && mouseY >= r[1] && mouseY <= r[1] + 2 + r[3] * SUG_ROW) {
            int idx = (int) ((mouseY - r[1] - 1) / SUG_ROW) + sugScroll;
            if (idx >= 0 && idx < sugList.size()) {
                applySuggestion(sugList.get(idx));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int[] r = sugRect();
        if (r != null && sugList.size() > SUG_VISIBLE
                && mouseX >= r[0] && mouseX <= r[0] + r[2]
                && mouseY >= r[1] && mouseY <= r[1] + 2 + r[3] * SUG_ROW) {
            int max = sugList.size() - SUG_VISIBLE;
            int step = delta > 0 ? -1 : 1;
            sugScroll = Math.max(0, Math.min(max, sugScroll + step));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void renderBackground(GuiGraphics g) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(px, py, px + W, py + H, 0xD0101018);
        g.renderOutline(px, py, W, H, 0xFF3C3C50);
        g.fill(px, py, px + W, py + HEAD, 0x40405070);
        g.drawString(BcdFont.get(), this.title, px + 6, py + 4, 0xFFFFFF, false);
        String line = status != null ? status.getString() : BcdTextCache.get("screen.bcd.nbtgen.hint");
        g.drawString(BcdFont.get(), clip(line, W - 12), px + 6, py + 15,
                status != null ? 0xFF6060 : 0x9090A0, false);
        super.render(g, mouseX, mouseY, partialTick);

        updateSuggestions();
        int[] r = sugRect();
        if (r == null) {
            hoverSug = -1;
            return;
        }
        hoverSug = -1;
        int rows = r[3];
        if (mouseX >= r[0] && mouseX <= r[0] + r[2]
                && mouseY >= r[1] + 1 && mouseY < r[1] + 1 + rows * SUG_ROW) {
            int idx = (int) ((mouseY - r[1] - 1) / SUG_ROW) + sugScroll;
            if (idx >= 0 && idx < sugList.size()) {
                hoverSug = idx;
            }
        }
        int bottom = r[1] + 2 + rows * SUG_ROW;
        g.flush();
        g.fill(r[0], r[1], r[0] + r[2], bottom, 0xFF0F0F16);
        g.renderOutline(r[0], r[1], r[2], bottom - r[1], 0xFF3C3C50);
        boolean scrollable = sugList.size() > rows;
        int rightPad = scrollable ? 6 : 3;
        for (int i = 0; i < rows; i++) {
            int idx = sugScroll + i;
            if (idx >= sugList.size()) {
                break;
            }
            LexiconEntry e = sugList.get(idx);
            int ry = r[1] + 1 + i * SUG_ROW;
            if (idx == hoverSug) {
                g.fill(r[0] + 1, ry, r[0] + r[2] - 1, ry + SUG_ROW, 0x40FFFFFF);
            }
            int half = (r[2] - 8 - (scrollable ? 4 : 0)) / 2;
            boolean picked = sugField == enchBox && enchPicked(enchBox.getValue(), e);
            int keyX = r[0] + 3;
            if (picked) {
                g.fill(keyX, ry + 3, keyX + 3, ry + 6, 0x60E060);
                keyX += 6;
            }
            g.drawString(BcdFont.get(), clip(e.key(), half - (picked ? 6 : 0)), keyX, ry + 1,
                    picked ? 0x60E060 : 0xE0E0E0, false);
            if (!e.value().isEmpty()) {
                String v = clip(e.value(), half);
                g.drawString(BcdFont.get(), v, r[0] + r[2] - rightPad - BcdFont.get().width(v), ry + 1,
                        BcdHudOverlay.parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060), false);
            }
        }
        if (scrollable) {
            int tx = r[0] + r[2] - 4;
            int tTop = r[1] + 2;
            int tH = rows * SUG_ROW - 2;
            g.fill(tx, tTop, tx + 2, tTop + tH, 0xFF262630);
            int maxScroll = sugList.size() - rows;
            int thumbH = Math.max(4, tH * rows / sugList.size());
            int thumbY = tTop + (maxScroll == 0 ? 0 : (tH - thumbH) * sugScroll / maxScroll);
            g.fill(tx, thumbY, tx + 2, thumbY + thumbH, 0xFF8080A0);
        }
    }

    private String clip(String s, int width) {
        if (BcdFont.get().width(s) <= width) {
            return s;
        }
        String ell = "..";
        int w = width - BcdFont.get().width(ell);
        if (w < 4) {
            return "";
        }
        int i = s.length();
        while (i > 1 && BcdFont.get().width(s.substring(0, i)) > w) {
            i--;
        }
        return s.substring(0, Math.max(1, i)) + ell;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(BcdChatScreen.restore(parent));
    }
}
