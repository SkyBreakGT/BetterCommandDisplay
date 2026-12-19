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
    public static final String VERSION = "1.0.0";
    public static final Logger LOGGER = LogUtils.getLogger();

    public BetterCommandDisplay() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, BcdConfig.SPEC);
            ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new ConfigScreenHandler.ConfigScreenFactory(
                            (mc, parent) -> new BcdConfigScreen(parent)));
            com.bcd.bettercommanddisplay.network.BcdNetwork.register();
        }
        LOGGER.info("[BCD] 更好的聊天与指令已加载");
    }

    @Mod.EventBusSubscriber(modid = MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = net.minecraftforge.api.distmarker.Dist.CLIENT)
    static final class ConfigWatcher {
        private ConfigWatcher() {
        }

        @net.minecraftforge.eventbus.api.SubscribeEvent
        static void onConfigReload(net.minecraftforge.fml.event.config.ModConfigEvent.Reloading event) {
            if (event.getConfig().getSpec() == BcdConfig.SPEC) {
                com.bcd.bettercommanddisplay.client.BcdFont.invalidate();
                LOGGER.info("[BCD] 配置文件已热重载");
            }
        }
    }
}
