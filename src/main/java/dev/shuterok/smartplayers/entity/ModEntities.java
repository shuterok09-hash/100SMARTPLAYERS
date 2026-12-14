package dev.shuterok.smartplayers.entity;

import dev.shuterok.smartplayers.SmartPlayersMod;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModEntities {
    public static final DeferredRegister.Entities ENTITY_TYPES =
            DeferredRegister.createEntities(SmartPlayersMod.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<SmartPlayerEntity>> SMART_PLAYER =
            ENTITY_TYPES.registerEntityType(
                    "smart_player",
                    SmartPlayerEntity::new,
                    MobCategory.CREATURE,
                    builder -> builder.sized(0.6F, 1.8F)
                            .clientTrackingRange(10)
                            .updateInterval(2)
            );

    private ModEntities() {
    }

    public static void registerAttributes(EntityAttributeCreationEvent event) {
        event.put(SMART_PLAYER.get(), SmartPlayerEntity.createAttributes().build());
    }
}
