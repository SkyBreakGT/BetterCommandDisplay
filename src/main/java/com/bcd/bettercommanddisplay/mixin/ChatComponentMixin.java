package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.client.BcdChatSelection;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.GuiMessageTag;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.regex.Pattern;

@Mixin(ChatComponent.class)
public class ChatComponentMixin {
    // 刷屏折叠：去掉时间戳/格式符/不可见字符后内容相同的消息不再新增行，只在原行尾更新灰色 ×N
    private static final Pattern BCD_TIME_PREFIX =
            Pattern.compile("^\\s*\\[?\\d{1,2}:\\d{2}(:\\d{2})?\\s*(?i:(am|pm))?\\]?\\s*");
    private static final Pattern BCD_COUNT_SUFFIX = Pattern.compile("\\s*×\\d+$");
    // § 格式符：§c / §l / §x§F§F§0§0§0§0 逐段剥掉，插件直接写进文本的颜色码不再影响判重
    private static final Pattern BCD_FORMAT = Pattern.compile("(?i)\\u00a7[0-9a-fk-orx]");
    // 控制符、零宽字符、私用区字形（乱码方块）与替换符：只影响观感，判重时一律忽略
    private static final Pattern BCD_GARBAGE =
            Pattern.compile("[\\p{Cc}\\u200b-\\u200f\\u202a-\\u202e\\u2060\\ufeff\\ue000-\\uf8ff\\ufffd]");
    private static final Pattern BCD_SPACES = Pattern.compile("\\s+");
    // 超长消息只留长度+哈希当 key，避免每条重复消息都持有整段大字符串
    private static final int MAX_KEY_CHARS = 512;

    @Unique
    private String bcd$spamKey;
    @Unique
    private Component bcd$spamBase;
    @Unique
    private int bcd$spamCount;
    // 最新行是否是我们改写的 ×N 行：能区分“模组加的计数”和消息本身以 ×N 结尾
    @Unique
    private boolean bcd$spamMerged;

    @Shadow
    @Final
    private List<GuiMessage.Line> trimmedMessages;

    @Shadow
    @Final
    private List<GuiMessage> allMessages;

    @Shadow
    private int chatScrollbarPos;

    @Shadow
    private double getScale() {
        throw new AssertionError();
    }

    @Shadow
    private int getLineHeight() {
        throw new AssertionError();
    }

    @Shadow
    private void refreshTrimmedMessage() {
        throw new AssertionError();
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void bcd$selectionHighlight(GuiGraphics g, int tick, int mouseX, int mouseY, CallbackInfo ci) {
        try {
            BcdChatSelection.renderHighlight(g, g.guiHeight(), this.trimmedMessages, this.chatScrollbarPos,
                    (float) this.getScale(), this.getLineHeight());
        } catch (Throwable ignored) {
            // 选区高亮是附加层，出错不能影响聊天记录本身
        }
    }

    @Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;ILnet/minecraft/client/GuiMessageTag;Z)V",
            at = @At("HEAD"), cancellable = true)
    private void bcd$collapseSpam(Component message, MessageSignature signature, int ticks, GuiMessageTag tag,
                                  boolean onlyTrim, CallbackInfo ci) {
        // 原版 §k 混淆文本：每帧都在滚动随机字形，是聊天栏里最常见的"乱码"刷屏
        boolean mergeOn = BcdConfig.DENSE_MERGE.get();
        boolean spamOn = BcdConfig.SPAM_COLLAPSE.get();
        // 两个开关都关时连字符串都不拼：getString 要递归拍平整个组件树，
        // 高活跃服务器每秒几十条消息时这是纯浪费
        if (!mergeOn && !spamOn) {
            return;
        }
        String plain = message.getString();
        boolean obf = mergeOn && (bcd$obfuscated(message) || bcd$literalObfuscated(plain));
        boolean dense = mergeOn && !obf && bcd$dense(plain);
        if (!spamOn && !obf && !dense) {
            return;
        }
        if (onlyTrim) {
            return;
        }
        // 乱码类消息统一归到同一个 key：§k 底下每条的明文字母都不同，
        // 高密度符号类每条字形也不同，按内容判重根本折叠不住
        String key = obf ? "\u0000obf" : dense ? "\u0000dense" : bcd$key(plain);
        boolean special = obf || dense;
        if (key.isEmpty() || !bcd$sameAsNewest(key)) {
            bcd$reset(special ? bcd$denseBase(message) : message, key);
            return;
        }
        bcd$spamCount++;
        GuiMessage old = this.allMessages.get(0);
        // 重新按当前配置拼一次基础内容：中途改了"显示原文"开关，下一次折叠就会跟上
        Component base = special ? bcd$denseBase(message) : bcd$spamBase;
        Component collapsed = base.copy()
                .append(Component.literal(" ×" + bcd$spamCount).withStyle(ChatFormatting.GRAY));
        this.allMessages.set(0, new GuiMessage(old.addedTime(), collapsed, old.signature(), old.tag()));
        this.refreshTrimmedMessage();
        bcd$spamMerged = true;
        BetterCommandDisplay.LOGGER.debug("[BCD] {} ×{}", obf ? "乱码合并(§k)" : dense ? "高密度合并" : "刷屏折叠",
                bcd$spamCount);
        ci.cancel();
    }

    // 原版 §k 混淆文本：样式上带 OBFUSCATED。只递归样式，不在每一层都拼字符串
    @Unique
    private static boolean bcd$obfuscated(Component c) {
        if (c == null) {
            return false;
        }
        try {
            if (c.getStyle().isObfuscated()) {
                return true;
            }
        } catch (Throwable ignored) {
            // 其它模组改写过组件实现时按安全方向处理，继续看子节点
        }
        for (Component s : c.getSiblings()) {
            if (bcd$obfuscated(s)) {
                return true;
            }
        }
        return false;
    }

    // 插件把 §k 直接写进字面量的情况：只在顶层明文串里扫一遍
    @Unique
    private static boolean bcd$literalObfuscated(String raw) {
        for (int i = 0; i + 1 < raw.length(); i++) {
            if (raw.charAt(i) == '\u00a7' && (raw.charAt(i + 1) == 'k' || raw.charAt(i + 1) == 'K')) {
                return true;
            }
        }
        return false;
    }

    // 高密度消息的展示内容：关闭"显示原文"时只留一行提示，原始乱码整段丢弃
    @Unique
    private Component bcd$denseBase(Component raw) {
        String hint = net.minecraft.network.chat.Component
                .translatable("hud.bcd.dense").getString();
        if (!BcdConfig.DENSE_SHOW_RAW.get()) {
            return Component.literal(hint).withStyle(ChatFormatting.GRAY);
        }
        return Component.literal(hint + " ").withStyle(ChatFormatting.GRAY).append(raw);
    }

    // 兜底：少数服务端直接塞私用区字形或方块/盲文字符，样式上没有 §k 标记，
    // 但屏幕上照样是一屏雪花。只在没有表情符号参与时按 40% 占比判定，避免正常表情聊天被误合
    @Unique
    private static boolean bcd$dense(String text) {
        if (text.length() < 10) {
            return false;
        }
        int visible = 0;
        int junk = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)) {
                return false;
            }
            if (c <= ' ') {
                continue;
            }
            visible++;
            if ((c >= 0x2500 && c <= 0x28FF) || (c >= 0xE000 && c <= 0xF8FF)) {
                junk++;
            }
        }
        return visible >= 10 && junk * 100 / visible >= 40;
    }

    // 当前 key 是否与折叠目标一致，且最新一行确实是同一内容（被清空/删改过就按新消息处理）
    @Unique
    private boolean bcd$sameAsNewest(String key) {
        if (bcd$spamKey == null || !bcd$spamKey.equals(key) || this.allMessages.isEmpty()) {
            return false;
        }
        // 乱码类消息每条字形都不同，无法按内容比对：只要上一行仍是本模组合并出的行就继续计数
        if ("\u0000dense".equals(key) || "\u0000obf".equals(key)) {
            return bcd$spamMerged;
        }
        String newest = this.allMessages.get(0).content().getString();
        // 只对模组自己加的计数做剥离；消息本身以 ×N 结尾时原样参与比较
        if (bcd$spamMerged) {
            newest = BCD_COUNT_SUFFIX.matcher(newest).replaceFirst("");
        }
        return key.equals(bcd$key(newest));
    }

    @Unique
    private void bcd$reset(Component message, String key) {
        if (key.isEmpty()) {
            return;
        }
        bcd$spamKey = key;
        bcd$spamBase = message;
        bcd$spamCount = 1;
        // 乱码类首次出现时写进去的就是本模组的提示行，下一轮可以直接累加计数
        bcd$spamMerged = "\u0000dense".equals(key) || "\u0000obf".equals(key);
    }

    @Unique
    private String bcd$key(String text) {
        String s = text;
        // 绝大多数聊天既没有格式符也没有控制符：先扫一遍再决定要不要跑四条正则，
        // 高活跃服务器的每一条消息都跑 replaceAll 是白花 CPU
        boolean dirty = false;
        boolean multSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00a7' || c < 0x20 || c == 0x7F || c == '\uFEFF' || c == '\uFFFD'
                    || (c >= 0x200B && c <= 0x200F) || (c >= 0x202A && c <= 0x202E)
                    || c == 0x2060 || (c >= 0xE000 && c <= 0xF8FF)) {
                dirty = true;
            } else if (!multSpace && c == ' ' && i > 0 && s.charAt(i - 1) == ' ') {
                multSpace = true;
            }
        }
        // 时间戳前缀只在"前 12 个字符里出现冒号"时才可能命中
        int colon = s.indexOf(':');
        if (colon > 0 && colon < 12) {
            s = BCD_TIME_PREFIX.matcher(s).replaceFirst("");
        }
        if (dirty) {
            s = BCD_FORMAT.matcher(s).replaceAll("");
            s = BCD_GARBAGE.matcher(s).replaceAll("");
        }
        if (multSpace) {
            s = BCD_SPACES.matcher(s).replaceAll(" ");
        }
        s = s.trim();
        // 整条只有乱码符号（私用区字形、控制符）时归为同一类，避免这类刷屏完全不被折叠
        if (s.isEmpty()) {
            return text.isBlank() ? "" : "\u0000symbols";
        }
        if (s.length() <= MAX_KEY_CHARS) {
            return s;
        }
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return "L" + s.length() + ":" + Long.toHexString(h);
    }
}
