package com.bcd.bettercommanddisplay.client;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.api.BcdApi;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.bcd.bettercommanddisplay.mixin.ChatComponentAccessor;
import com.bcd.bettercommanddisplay.mixin.ChatComponentInvoker;
import com.bcd.bettercommanddisplay.mixin.ChatScreenAccessor;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Style;
import net.minecraft.client.StringSplitter;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;

import java.util.List;

public final class BcdChatSelection {
    private static boolean dragging = false;
    private static boolean hasSelection = false;
    private static int anchorLine = -1;
    private static int anchorChar;
    private static int focusLine = -1;
    private static int focusChar;

    private BcdChatSelection() {
    }

    public static boolean isDragging() {
        return dragging;
    }

    public static boolean hasSelection() {
        return hasSelection && anchorLine >= 0 && focusLine >= 0;
    }

    public static void clear() {
        dragging = false;
        hasSelection = false;
        anchorLine = focusLine = -1;
    }

    public static void begin(ChatComponent chat, double mx, double my) {
        // 原版补全建议列表正在显示且按压点在其矩形内：让位给原版建议的点击交互，
        // 本次不启动选区（临时禁用复制），拖动建议条目不会高亮聊天文本
        Rect2i sug = BcdVanillaSuggestions.current();
        if (sug != null && mx >= sug.getX() && mx < sug.getX() + sug.getWidth()
                && my >= sug.getY() && my < sug.getY() + sug.getHeight()) {
            clear();
            return;
        }
        ChatComponentInvoker inv = (ChatComponentInvoker) chat;
        int line = inv.bcd$lineIndexAt(inv.bcd$chatX(mx), inv.bcd$chatRow(my));
        if (line < 0) {
            clear();
            return;
        }
        FormattedCharSequence fcs = line(chat, line);
        anchorLine = line;
        anchorChar = charIndexAtWidth(fcs, (float) inv.bcd$chatX(mx));
        focusLine = anchorLine;
        focusChar = anchorChar;
        dragging = true;
        hasSelection = true;
    }

    public static void pollDrag(ChatComponent chat, boolean leftPressed, double mx, double my) {
        if (dragging && !leftPressed) {
            dragging = false;
            return;
        }
        if (!dragging || !leftPressed) {
            return;
        }
        ChatComponentAccessor acc = (ChatComponentAccessor) chat;
        ChatComponentInvoker inv = (ChatComponentInvoker) chat;
        List<GuiMessage.Line> lines = acc.bcd$trimmed();
        if (lines.isEmpty()) {
            return;
        }
        double row = inv.bcd$chatRow(my);
        double cx = inv.bcd$chatX(mx);
        int line;
        int ch;
        if (row < 0) {
            line = Math.min(acc.bcd$scrollPos(), lines.size() - 1);
            ch = lineLength(chat, line);
        } else if (row >= inv.bcd$linesPerPage()) {
            line = Math.min(acc.bcd$scrollPos() + inv.bcd$linesPerPage() - 1, lines.size() - 1);
            ch = lineLength(chat, line);
        } else {
            line = inv.bcd$lineIndexAt(cx, row);
            if (line < 0) {
                return;
            }
            ch = charIndexAtWidth(line(chat, line), (float) cx);
        }
        focusLine = line;
        focusChar = ch;
        hasSelection = true;
    }

    private static FormattedCharSequence line(ChatComponent chat, int index) {
        List<GuiMessage.Line> lines = ((ChatComponentAccessor) chat).bcd$trimmed();
        return index >= 0 && index < lines.size() ? lines.get(index).content() : FormattedCharSequence.EMPTY;
    }

    private static int lineLength(ChatComponent chat, int index) {
        int[] n = {0};
        line(chat, index).accept((i, s, cp) -> {
            n[0] = i + 1;
            return true;
        });
        return n[0];
    }

    private static int charIndexAtWidth(FormattedCharSequence fcs, float width) {
        StringSplitter sp = BcdFont.get().getSplitter();
        float[] w = {0.0F};
        int[] idx = {0};
        fcs.accept((i, style, cp) -> {
            w[0] += sp.stringWidth((FormattedCharSequence) sink -> sink.accept(0, style, cp));
            if (w[0] > width) {
                idx[0] = i;
                return false;
            }
            idx[0] = i + 1;
            return true;
        });
        return idx[0];
    }

    private static float widthUpTo(FormattedCharSequence fcs, int n) {
        StringSplitter sp = BcdFont.get().getSplitter();
        float[] w = {0.0F};
        fcs.accept((i, style, cp) -> {
            if (i >= n) {
                return false;
            }
            w[0] += sp.stringWidth((FormattedCharSequence) sink -> sink.accept(0, style, cp));
            return true;
        });
        return w[0];
    }

    // 原版 trimmedMessages 的索引 0 是屏幕最下面一行（最新），索引越大越靠上；
    // 同一条消息内部也是"最低索引 = 最后一行"。因此正确的阅读顺序是索引从大到小，
    // 之前按小到大拼接，复制出来就是整段倒着的
    public static String selectedText(ChatComponent chat) {
        if (!hasSelection()) {
            return "";
        }
        int from = Math.min(anchorLine, focusLine);
        int to = Math.max(anchorLine, focusLine);
        StringBuilder sb = new StringBuilder();
        boolean keepFmt = BcdConfig.COPY_KEEP_FORMATTING.get();
        for (int i = to; i >= from; i--) {
            FormattedCharSequence fcs = line(chat, i);
            // 选区的起止字符只落在按下/松开的那两行上，其余行整行取
            int start = i == anchorLine ? anchorChar : 0;
            int end = i == focusLine ? focusChar : Integer.MAX_VALUE;
            appendRange(sb, fcs, start, end, keepFmt);
            if (i > from) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    public static String messageAt(ChatComponent chat, int hitLine) {
        List<GuiMessage.Line> lines = ((ChatComponentAccessor) chat).bcd$trimmed();
        if (hitLine < 0 || hitLine >= lines.size()) {
            return "";
        }
        // endOfEntry 标在消息组的最后一行，也就是该组的最低索引：向下扫到它即为组尾
        int start = hitLine;
        while (start > 0 && !lines.get(start).endOfEntry()) {
            start--;
        }
        // 向上扫到上一组的 endOfEntry 之前；判断的是当前行是否为组尾，不能看下一行
        int end = hitLine;
        while (end + 1 < lines.size() && !lines.get(end).endOfEntry()) {
            end++;
        }
        StringBuilder sb = new StringBuilder();
        boolean keepFmt = BcdConfig.COPY_KEEP_FORMATTING.get();
        // 组内索引大 = 视觉靠上，所以从 end 往 start 才是阅读顺序
        for (int i = end; i >= start; i--) {
            appendRange(sb, line(chat, i), 0, Integer.MAX_VALUE, keepFmt);
            if (i > start) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    // keepFmt 开启时按样式变化输出 § 格式码（颜色仅支持 16 色，RGB 色跳过）
    private static void appendRange(StringBuilder sb, FormattedCharSequence fcs, int start, int end, boolean keepFmt) {
        Style[] cur = {Style.EMPTY};
        fcs.accept((idx, style, cp) -> {
            if (idx >= start && idx < end) {
                if (keepFmt) {
                    Style next = style == null ? Style.EMPTY : style;
                    emitStyle(sb, cur[0], next);
                    cur[0] = next;
                }
                sb.appendCodePoint(cp);
            }
            return true;
        });
    }

    private static void emitStyle(StringBuilder sb, Style prev, Style next) {
        if (prev.equals(next)) {
            return;
        }
        if (next.isEmpty()) {
            sb.append("§r");
            return;
        }
        // § 颜色码会顺带清掉修饰符，统一直接重置后完整重写，保证结果与界面显示一致
        sb.append("§r");
        if (next.getColor() != null) {
            ChatFormatting cf = legacyColor(next.getColor().getValue());
            if (cf != null) {
                sb.append('§').append(cf.getChar());
            }
        }
        if (next.isBold()) {
            sb.append("§l");
        }
        if (next.isItalic()) {
            sb.append("§o");
        }
        if (next.isUnderlined()) {
            sb.append("§n");
        }
        if (next.isStrikethrough()) {
            sb.append("§m");
        }
        if (next.isObfuscated()) {
            sb.append("§k");
        }
    }

    private static ChatFormatting legacyColor(int rgb) {
        for (ChatFormatting cf : ChatFormatting.values()) {
            if (cf.isColor() && cf.getColor() != null && cf.getColor() == rgb) {
                return cf;
            }
        }
        return null;
    }

    public static String latestMessage(ChatComponent chat) {
        List<GuiMessage.Line> lines = ((ChatComponentAccessor) chat).bcd$trimmed();
        // 最新一条在索引 0 那一侧（原版 add(0, ...)），之前从末尾往前扫，取到的是最旧的一条
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).endOfEntry()) {
                return messageAt(chat, i);
            }
        }
        return "";
    }

    // 复制动作核心语义是进系统剪贴板；COPY_TARGET 只决定是否同时追加到输入框
    public static void copy(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        writeCopy(text);
        clear();
    }

    public static void copyPublic(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        writeCopy(text);
    }

    // 统一纯剪贴板入口：按配置剥前导 * 号后写入系统剪贴板
    public static void clipboard(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        String out = stripAsterisk(text);
        out = BcdInputSanitizer.cleanMultiline(out);
        if (out.isEmpty() || !BcdApi.safeCopyToClipboard(out)) {
            return;
        }
        BcdCopy.feedback(out);
        BetterCommandDisplay.LOGGER.info("[BCD] 复制到剪贴板（{} 字符）", out.length());
    }

    private static String stripAsterisk(String text) {
        if (!BcdConfig.COPY_STRIP_ASTERISK.get()) {
            return text;
        }
        return text.replaceAll("(?m)^((?:§[0-9A-FK-ORa-fk-or])*)\\*+\\s?", "$1");
    }

    private static void writeCopy(String text) {
        text = stripAsterisk(text);
        // 聊天内容可能来自服务端：写剪贴板前统一剔除零宽/控制符，换行保留（多行记录要能整段粘贴）
        String clip = BcdInputSanitizer.cleanMultiline(text);
        if (clip.isEmpty()) {
            return;
        }
        int mode = BcdConfig.COPY_TARGET.get();
        Minecraft mc = Minecraft.getInstance();
        if (!BcdApi.safeCopyToClipboard(clip)) {
            return;
        }
        BcdCopy.feedback(clip);
        if (mode == 0 || mode == 2) {
            if (mc.screen instanceof ChatScreenAccessor a) {
                var box = a.bcd$input();
                if (box != null) {
                    // 输入框只能放单行：同一套清洗规则换成单行版本
                    box.setValue(box.getValue() + BcdInputSanitizer.clean(text));
                }
            }
        }
        BetterCommandDisplay.LOGGER.info("[BCD] 复制到剪贴板（{} 字符，同时追加输入框：{}）",
                clip.length(), mode != 1);
    }

    public static void renderHighlight(GuiGraphics g, int guiHeight, List<GuiMessage.Line> lines,
                                       int scrollPos, float scale, int lineHeight) {
        if (!hasSelection || lines.isEmpty()) {
            return;
        }
        int from = Math.min(anchorLine, focusLine);
        int to = Math.max(anchorLine, focusLine);
        boolean forward = focusLine >= anchorLine;
        int firstOnPage = Math.max(from, scrollPos);
        int lastOnPage = Math.min(to, scrollPos + Math.max(1, guiHeight / lineHeight) - 1);
        if (firstOnPage > lastOnPage) {
            return;
        }
        // TAIL 注入时原版 pose 已还原，这里自建缩放位姿
        g.pose().pushPose();
        g.pose().translate(0, 0, 50);
        g.pose().scale(scale, scale, 1f);
        int bottom = Math.floorDiv((int) ((guiHeight - 40)), (int) scale);
        for (int line = firstOnPage; line <= lastOnPage; line++) {
            GuiMessage.Line l = lines.get(line);
            int pageIdx = line - scrollPos;
            int yBottom = bottom - pageIdx * lineHeight;
            float x1, x2;
            if (line == anchorLine && line == focusLine) {
                float wa = widthUpTo(l.content(), forward ? anchorChar : focusChar);
                float wb = widthUpTo(l.content(), forward ? focusChar : anchorChar);
                x1 = Math.min(wa, wb);
                x2 = Math.max(wa, wb);
            } else if (line == from) {
                x1 = widthUpTo(l.content(), forward ? anchorChar : focusChar);
                x2 = widthUpTo(l.content(), Integer.MAX_VALUE);
            } else if (line == to) {
                x1 = 0.0F;
                x2 = widthUpTo(l.content(), forward ? focusChar : anchorChar);
            } else {
                x1 = 0.0F;
                x2 = widthUpTo(l.content(), Integer.MAX_VALUE);
            }
            if (x2 > x1) {
                g.fill((int) x1 + 4, yBottom - lineHeight, (int) x2 + 4, yBottom, 0x50FFFFFF);
            }
        }
        g.pose().popPose();
    }
}
