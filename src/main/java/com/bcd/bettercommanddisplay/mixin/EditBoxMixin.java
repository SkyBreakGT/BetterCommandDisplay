package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.client.BcdCompat;
import com.bcd.bettercommanddisplay.client.BcdFloatPanels;
import com.bcd.bettercommanddisplay.client.BcdInputSanitizer;
import com.bcd.bettercommanddisplay.client.BcdKeybinds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EditBox.class)
public abstract class EditBoxMixin {
    @Unique
    private boolean bcd$blurredForRender = false;

    @Inject(method = "charTyped(CI)Z", at = @At("HEAD"), cancellable = true)
    private void bcd$onChar(char c, int scan, CallbackInfoReturnable<Boolean> cir) {
        if (BcdKeybinds.swallowHotkeyChar(c)) {
            cir.setReturnValue(true);
            return;
        }
        if (BcdFloatPanels.filterChar(c)) {
            cir.setReturnValue(true);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ChatScreen chat) {
            EditBox chatBox = ((ChatScreenAccessor) chat).bcd$input();
            Character converted = BcdInputSanitizer.normalizeChar(c);
            if (converted != null && chatBox == (EditBox) (Object) this && chatBox.isFocused()) {
                chatBox.insertText(String.valueOf(converted));
                cir.setReturnValue(true);
            }
        }
    }

    @Inject(method = "renderWidget", at = @At("HEAD"))
    private void bcd$hideCaretWhenFilterFocused(GuiGraphics g, int mouseX, int mouseY, float partialTick,
                                                CallbackInfo ci) {
        if (!BcdFloatPanels.isFilterFocused() || !(Minecraft.getInstance().screen instanceof ChatScreen)) {
            return;
        }
        if (BcdCompat.hasImeFocusMod()) {
            return;
        }
        EditBox self = (EditBox) (Object) this;
        if (self.isFocused()) {
            bcd$blurredForRender = true;
            self.setFocused(false);
        }
    }

    @Inject(method = "renderWidget", at = @At("RETURN"))
    private void bcd$restoreFocusAfterRender(GuiGraphics g, int mouseX, int mouseY, float partialTick,
                                             CallbackInfo ci) {
        if (bcd$blurredForRender) {
            bcd$blurredForRender = false;
            ((EditBox) (Object) this).setFocused(true);
        }
    }
}
