package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.client.BcdCompat;
import com.bcd.bettercommanddisplay.client.BcdFloatPanels;
import com.bcd.bettercommanddisplay.client.BcdInputSanitizer;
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

// 注入 EditBox 而非 ChatScreen：原版 ChatScreen 没有重写 charTyped，Mixin 无法定位混淆映射。
// 拦截器由 filterFocused 静态守卫，只有聊天搜索浮动框过滤行聚焦时才会消费字符。
@Mixin(EditBox.class)
public abstract class EditBoxMixin {
    @Unique
    private boolean bcd$blurredForRender = false;

    @Inject(method = "charTyped(CI)Z", at = @At("HEAD"), cancellable = true)
    private void bcd$onChar(char c, int scan, CallbackInfoReturnable<Boolean> cir) {
        if (BcdFloatPanels.filterChar(c)) {
            cir.setReturnValue(true);
            return;
        }
        // 聊天输入框里的全角斜杠/空格转半角：中文输入法下 /tp 常被打成全角，原版不会当指令解析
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

    // 搜索浮动框的过滤行聚焦时，真实 EditBox 仍保持着焦点（为了输入法），
    // 但此时光标不该在聊天输入框里继续闪，所以渲染期间临时摘掉焦点，画完再还原
    @Inject(method = "renderWidget", at = @At("HEAD"))
    private void bcd$hideCaretWhenFilterFocused(GuiGraphics g, int mouseX, int mouseY, float partialTick,
                                                CallbackInfo ci) {
        if (!BcdFloatPanels.isFilterFocused() || !(Minecraft.getInstance().screen instanceof ChatScreen)) {
            return;
        }
        // 装了输入法焦点模组时让位：保持焦点不变，宁可光标继续闪也不打断输入法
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
