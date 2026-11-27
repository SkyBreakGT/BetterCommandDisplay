package com.bcd.llmaddon;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// BCD 语义检索扩展包入口：只负责在模组构造时触发 BgeSemanticProvider 的懒加载，
// 真正的模型加载在首次调用 available() 时进行，避免启动阶段卡主线程。
@Mod(BcdLlmAddon.MOD_ID)
public final class BcdLlmAddon {
    // Forge 的 modId 只允许小写字母、数字与下划线（^[a-z][a-z0-9_]{1,63}$），不能用连字符
    public static final String MOD_ID = "bcd_llm_addon";
    private static final Logger LOG = LoggerFactory.getLogger("BCD-LLM");

    public BcdLlmAddon() {
        // 预热推迟到客户端初始化：模组构造期 ModList 尚未就绪，
        // ONNX 原生库冲突检测会误判成「安全」；放到 FMLClientSetupEvent 里再做
        FMLJavaModLoadingContext.get().getModEventBus()
                .addListener((FMLClientSetupEvent event) ->
                        event.enqueueWork(BgeSemanticProvider::warmUp));
        // 主动向主分支登记设置入口。Forge 的模组类加载器不保证聚合
        // META-INF/services，所以这里直连一次，ServiceLoader 作为补充路径
        try {
            com.bcd.bettercommanddisplay.api.BcdApi.registerSettingsProvider(new LlmSettingsProvider());
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 设置入口注册失败（主模组未安装或版本过低）：{}", t.toString());
        }
        // 向量化能力也走注册：主分支用它给语料检索做重排
        try {
            com.bcd.bettercommanddisplay.api.BcdApi.registerEmbeddingProvider(new BgeEmbeddingProvider());
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 向量化扩展注册失败：{}", t.toString());
        }
        // 翻译提供者：主模组的四种聊天翻译模式由这里真正调用模型
        try {
            com.bcd.bettercommanddisplay.api.BcdApi.addTranslateProvider(
                    com.bcd.llmaddon.provider.LlmTranslateProvider.instance());
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 翻译提供者注册失败：{}", t.toString());
        }
        // 本地代理：配置里 enabled=true 才启动（只监听回环地址）
        try {
            com.bcd.llmaddon.provider.ProxyServer.startIfEnabled();
        } catch (Throwable t) {
            LOG.warn("[BCD-LLM] 本地代理启动失败：{}", t.toString());
        }
    }
}
