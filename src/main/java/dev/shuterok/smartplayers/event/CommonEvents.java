package dev.shuterok.smartplayers.event;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcSimulation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class CommonEvents {
    private long tickCounter;

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        NpcSimulation.initializeWorld(event.getServer());
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        NpcSimulation.tick(event.getServer(), ++tickCounter);
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        AuctionCommands.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void onBlockDrops(BlockDropsEvent event) {
        Entity breaker = event.getBreaker();
        if (breaker == null) return;

        long reward = oreReward(event.getState());
        if (reward <= 0L) return;

        if (breaker instanceof ServerPlayer player) {
            SmartPlayersSavedData.get(player.level().getServer()).addBalance(player.getUUID(), reward);
            player.sendSystemMessage(Component.literal("+" + reward + " coins"));
        } else if (breaker instanceof SmartPlayerEntity npc) {
            SmartPlayersSavedData data = SmartPlayersSavedData.get(npc.level().getServer());
            NpcProfile profile = data.profile(npc.getUUID().toString());
            if (profile != null) {
                profile.coins += reward;
                data.changed();
            }
        }
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof net.minecraft.server.level.ServerLevel)) return;
        Entity attacker = event.getSource().getEntity();
        Entity victim = event.getEntity();

        if (attacker instanceof ServerPlayer player) {
            long reward = killReward(victim);
            if (reward > 0L) {
                SmartPlayersSavedData.get(player.level().getServer()).addBalance(player.getUUID(), reward);
                player.sendSystemMessage(Component.literal("+" + reward + " coins"));
            }
        } else if (attacker instanceof SmartPlayerEntity npc) {
            SmartPlayersSavedData data = SmartPlayersSavedData.get(npc.level().getServer());
            NpcProfile profile = data.profile(npc.getUUID().toString());
            if (profile != null) {
                profile.coins += killReward(victim);
                data.changed();
            }
        }

        if (victim instanceof SmartPlayerEntity npc) {
            SmartPlayersSavedData data = SmartPlayersSavedData.get(npc.level().getServer());
            NpcProfile profile = data.profile(npc.getUUID().toString());
            if (profile != null) {
                profile.alive = false;
                profile.lastAction = "died";
                data.changed();
            }
        }
    }

    private static long killReward(Entity victim) {
        if (victim instanceof Player) return 25L;
        if (victim instanceof SmartPlayerEntity) return 15L;
        if (victim instanceof Monster) return 3L;
        return 0L;
    }

    private static long oreReward(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (id.contains("ancient_debris")) return 30L;
        if (!id.contains("ore")) return 0L;
        if (id.contains("diamond")) return 20L;
        if (id.contains("emerald")) return 18L;
        if (id.contains("gold")) return 8L;
        if (id.contains("iron")) return 5L;
        if (id.contains("lapis") || id.contains("redstone")) return 4L;
        if (id.contains("copper") || id.contains("coal")) return 2L;
        return 1L;
    }
}
