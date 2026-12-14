package dev.shuterok.smartplayers.client;

import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.entity.ModEntities;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@Mod(value = SmartPlayersMod.MOD_ID, dist = Dist.CLIENT)
public final class SmartPlayersClient {
    public SmartPlayersClient(IEventBus modEventBus) {
        modEventBus.addListener(this::registerLayers);
        modEventBus.addListener(this::registerRenderers);
    }

    private void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.add(SmartPlayerModel.LAYER, SmartPlayerModel::createLayer);
    }

    private void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntities.SMART_PLAYER.get(), SmartPlayerRenderer::new);
    }
}
