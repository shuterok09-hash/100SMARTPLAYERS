package dev.shuterok.smartplayers;

import com.mojang.logging.LogUtils;
import dev.shuterok.smartplayers.entity.ModEntities;
import dev.shuterok.smartplayers.event.CommonEvents;
import dev.shuterok.smartplayers.test.ModGameTests;
import org.slf4j.Logger;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(SmartPlayersMod.MOD_ID)
public final class SmartPlayersMod {
    public static final String MOD_ID = "smartplayers";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SmartPlayersMod(IEventBus modEventBus, ModContainer modContainer) {
        ModEntities.ENTITY_TYPES.register(modEventBus);
        modEventBus.addListener(ModEntities::registerAttributes);
        ModGameTests.register(modEventBus);
        NeoForge.EVENT_BUS.register(new CommonEvents());
        NeoForge.EVENT_BUS.addListener(ModGameTests::captureCommands);
        LOGGER.info("100 Smart Players loaded for Minecraft 26.4 / NeoForge.");
    }
}
