package dev.shuterok.smartplayers.client;

import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.entity.ModEntities;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.registries.DependentDeferredRegister;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = SmartPlayersMod.MOD_ID, dist = Dist.CLIENT)
public final class SmartPlayersClient {
    private static final DependentDeferredRegister.EntityRenderers ENTITY_RENDERERS =
            DependentDeferredRegister.createEntityRenderers(SmartPlayersMod.MOD_ID);

    public SmartPlayersClient(IEventBus modEventBus) {
        ENTITY_RENDERERS.register(modEventBus);
        ENTITY_RENDERERS.registerRenderer(ModEntities.SMART_PLAYER, SmartPlayerRenderer::new);
        modEventBus.addListener(this::registerLayers);
        NeoForge.EVENT_BUS.addListener(XaeroWaypointCompat::onSystemChat);
    }

    private void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(SmartPlayerModel.LAYER, SmartPlayerModel::createLayer);
    }
}
