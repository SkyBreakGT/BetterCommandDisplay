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

@Mixin(CommandSuggestions.class)
public abstract class CommandSuggestionsMixin {
    @Shadow
    @Final
    private EditBox input;
    @Shadow
    private CompletableFuture<Suggestions> pendingSuggestions;

    @Unique
    private boolean bcd$usageLifted;

    @Inject(method = "showSuggestions", at = @At("HEAD"))
    private void bcd$mergeHiddenEntities(boolean allowSuggestions, CallbackInfo ci) {
        try {
            if (this.pendingSuggestions == null || !this.pendingSuggestions.isDone()) {
                return;
            }
            Suggestions merged = BcdHiddenEntities.merge(this.input.getValue(), this.pendingSuggestions.join());
            this.pendingSuggestions = CompletableFuture.completedFuture(merged);
        } catch (Throwable ignored) {
        }
    }

    @ModifyArg(method = "showSuggestions", index = 2, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CommandSuggestions$SuggestionsList;<init>(Lnet/minecraft/client/gui/components/CommandSuggestions;IIILjava/util/List;Z)V"))
    private int bcd$liftSuggestionsY(int y) {
        try {
            int lift = BcdVanillaSuggestions.inputLift();
            int anchor = Minecraft.getInstance().getWindow().getGuiScaledHeight() - 12;
            if (lift <= 0 || y != anchor) {
                return y;
            }
            int rows = Math.min(bcd$rowCount(), 10);
            if (y - lift - 3 - rows * 12 < 0) {
                return y;
            }
            return y - lift;
        } catch (Throwable ignored) {
        }
        return y;
    }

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
            int room = screenW - 4 - this.input.getX() - baseW;
            int widened = baseW + Math.max(0, Math.min(extra, room));
            int overflow = x + widened - (screenW - 2);
            return overflow > 0 ? Math.max(2, x - overflow) : x;
        } catch (Throwable ignored) {
            return x;
        }
    }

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
