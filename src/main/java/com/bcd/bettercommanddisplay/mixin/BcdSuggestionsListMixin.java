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
        }
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void bcd$drawGlosses(GuiGraphics g, int mouseX, int mouseY, CallbackInfo ci) {
        if (!BcdConfig.SUGGESTION_GLOSS.get()) {
            return;
        }
        try {
            bcd$drawGlossRows(g);
        } catch (Throwable ignored) {
        }
    }

    @Unique
    private int bcd$maxTextW = -1;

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

}
