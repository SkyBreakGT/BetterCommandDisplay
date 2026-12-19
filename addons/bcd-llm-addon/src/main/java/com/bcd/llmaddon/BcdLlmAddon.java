package com.bcd.llmaddon;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(BcdLlmAddon.MOD_ID)
public final class BcdLlmAddon {
    public static final String MOD_ID = "bcd_llm_addon";
    private static final Logger LOG = LoggerFactory.getLogger("BCD-LLM");

    public BcdLlmAddon() {
        FMLJavaModLoadingContext.get().getModEventBus()
                .addListener((FMLClientSetupEvent event) ->
                        event.enqueueWork(BgeSemanticProvider::warmUp));
        try {
            com.bcd.bettercommanddisplay.api.BcdApi.registerSettingsProvider(new LlmSettingsProvider());
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 设置入口注册失败（主模组未安装或版本过低）：{}", t.toString());
        }
        try {
            com.bcd.bettercommanddisplay.api.BcdApi.registerEmbeddingProvider(new BgeEmbeddingProvider());
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 向量化扩展注册失败：{}", t.toString());
        }
        try {
            com.bcd.bettercommanddisplay.api.BcdApi.addTranslateProvider(
                    com.bcd.llmaddon.provider.LlmTranslateProvider.instance());
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 翻译提供者注册失败：{}", t.toString());
        }
        try {
            com.bcd.llmaddon.provider.ProxyServer.startIfEnabled();
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 本地代理启动失败：{}", t.toString());
        }
    }
}
