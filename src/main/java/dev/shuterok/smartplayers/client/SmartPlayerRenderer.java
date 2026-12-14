package dev.shuterok.smartplayers.client;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.Identifier;

public final class SmartPlayerRenderer extends HumanoidMobRenderer<SmartPlayerEntity, SmartPlayerRenderState, SmartPlayerModel> {
    private static final Identifier SKIN =
            Identifier.fromNamespaceAndPath("minecraft", "textures/entity/player/wide/steve.png");

    public SmartPlayerRenderer(EntityRendererProvider.Context context) {
        super(context, new SmartPlayerModel(context.bakeLayer(SmartPlayerModel.LAYER)), 0.5F);
    }

    @Override
    public SmartPlayerRenderState createRenderState() {
        return new SmartPlayerRenderState();
    }

    @Override
    public Identifier getTextureLocation(SmartPlayerRenderState state) {
        return SKIN;
    }
}
