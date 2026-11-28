package com.bcd.bettercommanddisplay;

import com.bcd.bettercommanddisplay.client.BcdConfigScreen;
import com.bcd.bettercommanddisplay.config.BcdConfig;
import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;

@Mod(BetterCommandDisplay.MOD_ID)
public class BetterCommandDisplay {
    public static final String MOD_ID = "bettercommanddisplay";
    // 与 mods.toml / build.gradle 同步维护：报错浮动框空态会显示该版本号，便于确认游戏内实际加载的构建
    public static final String VERSION = "1.0.0";
    public static final Logger LOGGER = LogUtils.getLogger();

    public BetterCommandDisplay() {
        // 纯客户端模组：专用服务器上不注册任何客户端配置与界面扩展点，
        // 避免误把 jar 放进服务端 mods 时因引用客户端类而启动崩溃
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, BcdConfig.SPEC);
            ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new ConfigScreenHandler.ConfigScreenFactory(
                            (mc, parent) -> new BcdConfigScreen(parent)));
            // 双端词库下发：注册接收服务端词库的网络通道（服务端配套模组负责推送）
            com.bcd.bettercommanddisplay.network.BcdNetwork.register();
        }
        LOGGER.info("[BCD] 更好的聊天与指令已加载");
    }

    // 配置文件外部修改由 Forge 文件监听自动重载，此处记录日志便于排查；游戏内设置界面改动均为即时生效
    @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = net.minecraftforge.api.distmarker.Dist.CLIENT)
    static final class ConfigWatcher {
        private ConfigWatcher() {
        }

        @net.minecraftforge.eventbus.api.SubscribeEvent
        static void onConfigReload(net.minecraftforge.fml.event.config.ModConfigEvent.Reloading event) {
            if (event.getConfig().getSpec() == BcdConfig.SPEC) {
                // 字体配置可能改了，清掉缓存让下次渲染重新解析字体
                com.bcd.bettercommanddisplay.client.BcdFont.invalidate();
                LOGGER.info("[BCD] 配置文件已热重载");
            }
        }
    }
}
