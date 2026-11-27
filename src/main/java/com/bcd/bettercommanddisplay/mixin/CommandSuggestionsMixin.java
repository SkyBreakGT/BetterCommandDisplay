package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.client.BcdHiddenEntities;
import com.bcd.bettercommanddisplay.client.BcdSuggestionGloss;
import com.bcd.bettercommanddisplay.client.BcdVanillaSuggestions;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.concurrent.CompletableFuture;

// 原版建议列表与指令报错条都以 screen.height 为锚点画在屏幕底边：
// 输入框被 BCD（或更好的聊天框类模组）上移后，这两处同步上移，继续贴着输入框上方。
// 全部使用可叠加的 @Inject / @ModifyArg，不用 @Redirect（独占注入，与其它模组重定向同一处会启动崩溃）
@Mixin(CommandSuggestions.class)
public abstract class CommandSuggestionsMixin {
    @Shadow
    @Final
    private EditBox input;
    @Shadow
    private CompletableFuture<Suggestions> pendingSuggestions;

    @Unique
    private boolean bcd$usageLifted;

    // 建议列表展开前，把客户端注册表里的隐藏实体（player / marker / 浮标等）并进结果。
    // 必须在结果已经完成后做：原版的 updateUsageInfo 依赖 pendingSuggestions 的完成状态
    // 来决定是否调 showSuggestions，提前包一层 Future 会让那一步判断失败、列表整块不显示
    @Inject(method = "showSuggestions", at = @At("HEAD"))
    private void bcd$mergeHiddenEntities(boolean allowSuggestions, CallbackInfo ci) {
        try {
            if (this.pendingSuggestions == null || !this.pendingSuggestions.isDone()) {
                return;
            }
            Suggestions merged = BcdHiddenEntities.merge(this.input.getValue(), this.pendingSuggestions.join());
            this.pendingSuggestions = CompletableFuture.completedFuture(merged);
        } catch (Throwable ignored) {
            // 补全增强失败时保持原版结果，不影响输入
        }
    }

    // 建议列表的锚点 y（showSuggestions 算出的 screen.height-12）跟随输入框上移；
    // 非聊天界面或输入框没被移动时（y 不等于该锚点）原样返回
    @ModifyArg(method = "showSuggestions", index = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions$SuggestionsList;<init>(Lnet/minecraft/client/gui/components/CommandSuggestions;IIILjava/util/List;Z)V"))
    private int bcd$liftSuggestionsY(int y) {
        try {
            int lift = BcdVanillaSuggestions.inputLift();
            int anchor = Minecraft.getInstance().getWindow().getGuiScaledHeight() - 12;
            if (lift <= 0 || y != anchor) {
                return y;
            }
            // 列表从 y 往上长 rows*12 像素；上移后顶到屏幕外就不移，宁可压住输入框也不能让列表消失
            int rows = Math.min(bcd$rowCount(), 10);
            if (y - lift - 3 - rows * 12 < 0) {
                return y;
            }
            return y - lift;
        } catch (Throwable ignored) {
        }
        return y;
    }

    // 列表按最宽释义加宽（只加宽到屏幕右缘放得下为止）
    @ModifyArg(method = "showSuggestions", index = 3, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions$SuggestionsList;<init>(Lnet/minecraft/client/gui/components/CommandSuggestions;IIILjava/util/List;Z)V"))
    private int bcd$widenSuggestions(int width) {
        try {
            int extra = bcd$extraWidth();
            if (extra <= 0) {
                return width;
            }
            int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
            int room = screenW - 4 - this.input.getX() - width;
            return width + Math.max(0, Math.min(extra, room));
        } catch (Throwable ignored) {
            return width;
        }
    }

    // 加宽后可能越出屏幕右缘，此时把列表整体左移（保持贴齐屏边 2px）。
    // 只有释义确实加宽时才处理，并且右缘必须按"加宽后的列表宽度"算：
    // 用输入框宽度当列表宽度会把任何列表都判成超宽，整列被强行顶到屏幕最左侧
    @ModifyArg(method = "showSuggestions", index = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions$SuggestionsList;<init>(Lnet/minecraft/client/gui/components/CommandSuggestions;IIILjava/util/List;Z)V"))
    private int bcd$shiftSuggestionsX(int x) {
        try {
            int extra = bcd$extraWidth();
            if (extra <= 0) {
                return x;
            }
            List<Suggestion> list = bcd$currentSuggestions();
            if (list == null || list.isEmpty()) {
                return x;
            }
            var font = com.bcd.bettercommanddisplay.client.BcdFont.get();
            int baseW = 0;
            for (Suggestion s : list) {
                baseW = Math.max(baseW, font.width(s.getText()));
            }
            int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
            // 与 bcd$widenSuggestions 使用同一套算法，两边结果必须一致
            int room = screenW - 4 - this.input.getX() - baseW;
            int widened = baseW + Math.max(0, Math.min(extra, room));
            // 原版矩形是 (x-1, y, width+1, rows*12)，右缘 = x + width
            int overflow = x + widened - (screenW - 2);
            return overflow > 0 ? Math.max(2, x - overflow) : x;
        } catch (Throwable ignored) {
            return x;
        }
    }

    // 构造列表时 pendingSuggestions 仍是本次查询结果，直接取来算释义宽度
    @Unique
    private List<Suggestion> bcd$currentSuggestions() {
        try {
            if (this.pendingSuggestions != null && this.pendingSuggestions.isDone()) {
                return this.pendingSuggestions.join().getList();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Unique
    private int bcd$extraWidth() {
        if (!BcdConfig.SUGGESTION_GLOSS.get()) {
            return 0;
        }
        List<Suggestion> list = bcd$currentSuggestions();
        if (list == null || list.isEmpty()) {
            return 0;
        }
        return BcdSuggestionGloss.extraWidth(this.input.getValue(), list);
    }

    @Unique
    private int bcd$rowCount() {
        List<Suggestion> list = bcd$currentSuggestions();
        return list == null ? 0 : list.size();
    }

    @Inject(method = "renderUsage", at = @At("HEAD"))
    private void bcd$liftUsageHead(GuiGraphics g, CallbackInfo ci) {
        try {
            // 上一次调用若中途抛异常，RETURN 注入不会执行，pose 栈里会残留一个平移：
            // 这次先把它清掉再重新压，避免偏移逐帧累积
            if (this.bcd$usageLifted) {
                g.pose().popPose();
                this.bcd$usageLifted = false;
            }
            int lift = BcdVanillaSuggestions.inputLift();
            if (lift > 0) {
                g.pose().pushPose();
                g.pose().translate(0, -lift, 0);
                this.bcd$usageLifted = true;
            }
        } catch (Throwable ignored) {
            this.bcd$usageLifted = false;
        }
    }

    @Inject(method = "renderUsage", at = @At("RETURN"))
    private void bcd$liftUsageReturn(GuiGraphics g, CallbackInfo ci) {
        if (this.bcd$usageLifted) {
            this.bcd$usageLifted = false;
            g.pose().popPose();
        }
    }
}
