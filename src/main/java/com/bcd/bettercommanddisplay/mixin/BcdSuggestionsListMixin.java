package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.BetterCommandDisplay;
import com.bcd.bettercommanddisplay.client.BcdHudOverlay;
import com.bcd.bettercommanddisplay.client.BcdSuggestionGloss;
import com.bcd.bettercommanddisplay.client.BcdVanillaSuggestions;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.renderer.Rect2i;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

// 渲染时把原版建议列表矩形上报，翻译条据此避让；
// 建议被隐藏后不再渲染，矩形由渲染层每帧末清理。
// 同时负责在每条指令词建议后追加词库中文释义（列表宽度随释义同步加宽）
@Mixin(CommandSuggestions.SuggestionsList.class)
public abstract class BcdSuggestionsListMixin {
    @Shadow
    @Final
    private Rect2i rect;
    @Shadow
    @Final
    private String originalContents;
    @Shadow
    @Final
    private List<Suggestion> suggestionList;
    @Shadow
    private int offset;

    // 诊断用：列表矩形变化时记一条，便于确认列表到底有没有画、画在哪
    @Unique
    private static String bcd$lastRectLog;

    @Inject(method = "render", at = @At("HEAD"))
    private void bcd$noteRect(CallbackInfo ci) {
        try {
            BcdVanillaSuggestions.noteFrame(this.rect);
            String s = this.rect.getX() + "," + this.rect.getY() + "," + this.rect.getWidth() + "," + this.rect.getHeight();
            if (!s.equals(bcd$lastRectLog)) {
                bcd$lastRectLog = s;
                BetterCommandDisplay.LOGGER.info("[BCD] 原版建议列表渲染：x={} y={} w={} h={}（界面高 {}，行数 {}）",
                        this.rect.getX(), this.rect.getY(), this.rect.getWidth(), this.rect.getHeight(),
                        net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScaledHeight(),
                        this.rect.getHeight() / 12);
            }
        } catch (Throwable ignored) {
            // 这里抛异常会连带原版列表的渲染体一起中断，必须吞掉：宁可少一条诊断日志
        }
    }

    // 释义画在每行建议词之后；列表宽度已由 CommandSuggestionsMixin 在构造时按释义加宽
    @Inject(method = "render", at = @At("TAIL"))
    private void bcd$drawGlosses(GuiGraphics g, int mouseX, int mouseY, CallbackInfo ci) {
        if (!BcdConfig.SUGGESTION_GLOSS.get()) {
            return;
        }
        try {
            bcd$drawGlossRows(g);
        } catch (Throwable ignored) {
            // 释义是附加信息，任何异常都不能影响原版列表本身已经画好的内容
        }
    }

    // 最宽建议词宽度：列表实例创建后内容不再变化（改输入会重建列表），算一次即可。
    // 逐帧遍历整份列表跑 font.width 在根位置（几百条候选）时是纯浪费
    @Unique
    private int bcd$maxTextW = -1;

    // 释义列起点：按整份建议列表里最宽的词对齐，所有行的释义从同一 x 开始；
    // 滚动时该宽度不变（取全列表而非可见行），列位置不会左右跳
    @Unique
    private void bcd$drawGlossRows(GuiGraphics g) {
        Font font = com.bcd.bettercommanddisplay.client.BcdFont.get();
        int rows = this.rect.getHeight() / 12;
        int color = BcdHudOverlay.parseHex(BcdConfig.COLOR_VALUE.get(), 0x60E060);
        if (bcd$maxTextW < 0) {
            int w = 0;
            for (Suggestion s : this.suggestionList) {
                w = Math.max(w, font.width(s.getText()));
            }
            bcd$maxTextW = w;
        }
        int x = this.rect.getX() + 1 + bcd$maxTextW + 5;
        int maxW = this.rect.getX() + this.rect.getWidth() - 3 - x;
        if (maxW < 12) {
            return;
        }
        for (int l = 0; l < rows; l++) {
            int idx = l + this.offset;
            if (idx >= this.suggestionList.size()) {
                break;
            }
            Suggestion s = this.suggestionList.get(idx);
            String gloss = BcdSuggestionGloss.glossFor(this.originalContents, s.getText());
            if (gloss == null) {
                continue;
            }
            String text = gloss;
            if (font.width(text) > maxW) {
                StringBuilder sb = new StringBuilder();
                for (char c : text.toCharArray()) {
                    if (font.width(sb + String.valueOf(c) + "..") > maxW) {
                        break;
                    }
                    sb.append(c);
                }
                text = sb + "..";
            }
            g.drawString(font, text, x, this.rect.getY() + 2 + 12 * l, color, false);
        }
    }

    // 跟随上移、释义加宽与右缘避让都在 CommandSuggestionsMixin 的 showSuggestions 注入里完成；
    // 这里不再改 rect 字段：写 final 字段会让建议列表构造异常，导致整个列表消失
}
