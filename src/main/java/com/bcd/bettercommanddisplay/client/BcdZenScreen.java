package com.bcd.bettercommanddisplay.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;

// 沉浸式专注模式（v7.0 §3.4）。
// 在聊天输入框按 Ctrl+Enter 呼出半屏多行编辑器：长指令、复杂 NBT 可以分多行书写，
// 提交时把换行压缩成单行再写回输入框。纯客户端，不改变任何发送路径。
//
// 编辑器是自绘的（1.20.1 没有 MultiLineEditBox）：维护单个 StringBuilder + 光标索引，
// 渲染时按行切分，附带轻量语法高亮（指令词 / 选择器 / NBT / 字符串）。
public final class BcdZenScreen extends Screen {

    private static final int LINE_H = 10;
    private static final int PAD = 8;
    private static final int MAX_CHARS = 8192;
    private static final int COLOR_CMD = 0xFFE0A0;
    private static final int COLOR_SELECTOR = 0x7FE0E0;
    private static final int COLOR_NBT = 0x8FE08F;
    private static final int COLOR_STRING = 0xC8C8C8;
    private static final int COLOR_TEXT = 0xE0E0E0;
    private static final int COLOR_DIM = 0x808080;

    private final Screen parent;
    private final Consumer<String> onCommit;
    private final StringBuilder text = new StringBuilder();
    private int cursor;
    private int scroll;
    private long caretAt = System.currentTimeMillis();
    // 用户主动滚动后暂停「跟随光标」，直到下一次光标移动
    private boolean followCaret = true;
    // 撤销栈：连续输入 1 秒内合并为一个快照，避免每个字符都占一格
    private final java.util.ArrayDeque<Snapshot> undo = new java.util.ArrayDeque<>();
    private long lastEditAt;
    private boolean lastWasInsert;

    private record Snapshot(String text, int cursor) {
    }

    public BcdZenScreen(Screen parent, String initial, Consumer<String> onCommit) {
        super(Component.literal("专注模式 · 多行指令"));
        this.parent = parent;
        this.onCommit = onCommit;
        if (initial != null) {
            text.append(initial);
        }
        cursor = text.length();
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = this.height - 28;
        addRenderableWidget(Button.builder(Component.literal("提交（Ctrl+Enter）"), b -> commit())
                .bounds(cx - 154, y, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("取消（Esc）"), b -> cancel())
                .bounds(cx + 4, y, 150, 20).build());
    }

    // ── 渲染 ──

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        int left = PAD;
        int top = 24;
        int right = this.width - PAD;
        int bottom = this.height - 40;
        // 半屏编辑区底板
        g.fill(left - 2, top - 2, right + 2, bottom + 2, 0xC0000000);
        g.drawString(this.font, this.title, left, 8, 0xFFFFFF, false);

        int lineCount = lineCount();
        int visible = Math.max(1, (bottom - top) / LINE_H);
        if (followCaret) {
            clampScroll(visible);
        } else {
            // 用户滚轮翻看过内容后，不要每帧把视图拽回光标位置
            scroll = Math.max(0, Math.min(scroll, Math.max(0, lineCount - visible)));
        }
        int caretLine = lineOf(cursor);
        int caretCol = cursor - lineStart(caretLine);

        int y = top;
        for (int i = scroll; i < lineCount && i < scroll + visible; i++) {
            String line = line(i);
            drawHighlighted(g, line, left, y);
            if (i == caretLine && ((System.currentTimeMillis() - caretAt) / 500) % 2 == 0) {
                int cx = left + this.font.width(line.substring(0, Math.min(caretCol, line.length())));
                g.fill(cx, y - 1, cx + 1, y + this.font.lineHeight, 0xFFFFFFFF);
            }
            y += LINE_H;
        }
        // 底部提示：字符数与行数
        String status = text.length() + " 字符 · " + lineCount + " 行 · 提交时自动压缩为单行";
        g.drawString(this.font, status, left, bottom + 4, COLOR_DIM, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    // 轻量语法高亮：指令词黄色、@选择器青色、NBT 括号优先、引号内灰色。
    // 逐字符扫描，单行最多几百字符，渲染开销可忽略
    private void drawHighlighted(GuiGraphics g, String line, int x, int y) {
        int i = 0;
        int n = line.length();
        while (i < n) {
            char c = line.charAt(i);
            int color;
            int start = i;
            if (c == '"' || c == '\'') {
                char quote = c;
                i++;
                while (i < n) {
                    char d = line.charAt(i);
                    i++;
                    if (d == quote && line.charAt(Math.max(0, i - 2)) != '\\') {
                        break;
                    }
                }
                color = COLOR_STRING;
            } else if (i == 0 && c == '/') {
                int j = line.indexOf(' ', 0);
                i = j < 0 ? n : j;
                color = COLOR_CMD;
            } else if (c == '@') {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) {
                    j++;
                }
                i = j;
                color = COLOR_SELECTOR;
            } else if (c == '{' || c == '}' || c == '[' || c == ']') {
                i++;
                color = COLOR_NBT;
            } else {
                i++;
                continue;
            }
            g.drawString(this.font, line.substring(start, i), x + this.font.width(line.substring(0, start)),
                    y, color, false);
        }
    }

    // ── 文本模型 ──

    private int lineCount() {
        int count = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                count++;
            }
        }
        return count;
    }

    private int lineOf(int index) {
        int line = 0;
        for (int i = 0; i < Math.min(index, text.length()); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private int lineStart(int line) {
        int cur = 0;
        int idx = 0;
        while (cur < line) {
            int nl = text.indexOf("\n", idx);
            if (nl < 0) {
                return text.length();
            }
            idx = nl + 1;
            cur++;
        }
        return idx;
    }

    private String line(int line) {
        int start = lineStart(line);
        int nl = text.indexOf("\n", start);
        return nl < 0 ? text.substring(start) : text.substring(start, nl);
    }

    private void clampScroll(int visible) {
        int caretLine = lineOf(cursor);
        if (caretLine < scroll) {
            scroll = caretLine;
        } else if (caretLine >= scroll + visible) {
            scroll = caretLine - visible + 1;
        }
        if (scroll < 0) {
            scroll = 0;
        }
    }

    private void pushUndo(boolean inserting) {
        long now = System.currentTimeMillis();
        // 连续插入合并：1 秒内只留第一个快照，撤销时一次退回一整段输入
        if (inserting && lastWasInsert && now - lastEditAt < 1000) {
            lastEditAt = now;
            return;
        }
        undo.push(new Snapshot(text.toString(), cursor));
        if (undo.size() > 100) {
            undo.removeLast();
        }
        lastWasInsert = inserting;
        lastEditAt = now;
    }

    private void doUndo() {
        Snapshot s = undo.poll();
        if (s == null) {
            return;
        }
        text.setLength(0);
        text.append(s.text());
        cursor = Math.min(s.cursor(), text.length());
        followCaret = true;
        caretAt = System.currentTimeMillis();
        lastWasInsert = false;
    }

    private void setCaret(int pos) {
        cursor = Math.max(0, Math.min(pos, text.length()));
        followCaret = true;
        caretAt = System.currentTimeMillis();
    }

    private void insert(String s) {
        if (s == null || s.isEmpty()) {
            return;
        }
        int room = MAX_CHARS - text.length();
        if (room <= 0) {
            return;
        }
        pushUndo(true);
        String add = s.length() > room ? s.substring(0, room) : s;
        text.insert(cursor, add);
        cursor += add.length();
        caretAt = System.currentTimeMillis();
        followCaret = true;
    }

    private void backspace() {
        if (cursor > 0) {
            pushUndo(false);
            text.deleteCharAt(cursor - 1);
            cursor--;
            caretAt = System.currentTimeMillis();
            followCaret = true;
        }
    }

    private void deleteForward() {
        if (cursor < text.length()) {
            pushUndo(false);
            text.deleteCharAt(cursor);
            caretAt = System.currentTimeMillis();
            followCaret = true;
        }
    }

    // ── 输入 ──

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (Character.isISOControl(codePoint)) {
            return false;
        }
        insert(String.valueOf(codePoint));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        boolean ctrl = Screen.hasControlDown();
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (ctrl || Screen.hasAltDown()) {
                commit();
            } else {
                insert("\n");
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            cancel();
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_A) {
            setCaret(0);
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_E) {
            setCaret(text.length());
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_Z) {
            doUndo();
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_V) {
            try {
                // 专注模式保留换行：这正是它的用途所在
                insert(this.minecraft == null ? ""
                        : this.minecraft.keyboardHandler.getClipboard());
            } catch (Throwable ignored) {
                // 剪贴板不可用时忽略
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            backspace();
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE) {
            deleteForward();
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT) {
            if (cursor > 0) {
                setCaret(cursor - 1);
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            if (cursor < text.length()) {
                setCaret(cursor + 1);
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            moveVertical(key == GLFW.GLFW_KEY_UP ? -1 : 1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME) {
            setCaret(lineStart(lineOf(cursor)));
            return true;
        }
        if (key == GLFW.GLFW_KEY_END) {
            int start = lineStart(lineOf(cursor));
            int nl = text.indexOf("\n", start);
            setCaret(nl < 0 ? text.length() : nl);
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    // 上下移动：保持列号，目标行不够长时落到行尾
    private void moveVertical(int delta) {
        int line = lineOf(cursor);
        int col = cursor - lineStart(line);
        int target = line + delta;
        if (target < 0 || target >= lineCount()) {
            return;
        }
        int start = lineStart(target);
        int nl = text.indexOf("\n", start);
        int len = (nl < 0 ? text.length() : nl) - start;
        setCaret(start + Math.min(col, len));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int left = PAD;
        int top = 24;
        if (mouseX >= left && mouseY >= top) {
            int line = scroll + (int) ((mouseY - top) / LINE_H);
            int max = lineCount();
            if (line >= 0 && line < max) {
                int start = lineStart(line);
                String s = line(line);
                int col = 0;
                while (col < s.length() && this.font.width(s.substring(0, col + 1)) <= mouseX - left) {
                    col++;
                }
                setCaret(start + col);
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    // 鼠标滚轮滚动长文本：滚动后暂停跟随光标，避免下一次重绘又跳回光标处
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int visible = Math.max(1, (this.height - 24 - PAD) / LINE_H);
        int maxScroll = Math.max(0, lineCount() - visible);
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(delta) * 3));
        followCaret = false;
        return true;
    }

    // ── 提交 / 取消 ──

    // 压缩规则：换行变空格、连续空白合并、首尾去空白。
    // 只在提交时做一次，编辑过程中保留用户的原始排版
    private void commit() {
        String flat = text.toString().replace('\n', ' ').replace('\r', ' ')
                .replaceAll("\\s{2,}", " ").trim();
        if (onCommit != null) {
            try {
                onCommit.accept(flat);
            } catch (Throwable ignored) {
                // 回调异常不能把界面卡住
            }
        }
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }

    private void cancel() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }

    @Override
    public void onClose() {
        cancel();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
