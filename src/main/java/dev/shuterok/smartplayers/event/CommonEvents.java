package dev.shuterok.smartplayers.event;

import dev.shuterok.smartplayers.data.ClanTerritoryAccess;
import dev.shuterok.smartplayers.data.NpcClan;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcSimulation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class CommonEvents {
    private final java.util.Map<java.util.UUID, Long> lastTerritoryWarning = new java.util.HashMap<>();

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        NpcSimulation.initializeWorld(event.getServer());
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        NpcSimulation.tick(event.getServer(), event.getServer().overworld().getGameTime());
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        AuctionCommands.register(event.getDispatcher());
        SmartPlayersCommands.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        SmartPlayersSavedData.get(event.getEntity().level().getServer())
                .ensureStartingBalance(event.getEntity().getUUID(), 100L);
    }

    @SubscribeEvent
    public void onIncomingDamage(LivingIncomingDamageEvent event) {
        Entity victim = event.getEntity();
        Entity attacker = event.getSource().getEntity();
        if (attacker == null) return;

        if (victim instanceof SmartPlayerEntity npcVictim) {
            SmartPlayersSavedData data = SmartPlayersSavedData.get(npcVictim.level().getServer());
            NpcProfile victimProfile = data.profile(npcVictim.getUUID().toString());
            if (victimProfile == null) return;
            if (attacker instanceof ServerPlayer player) {
                data.adjustRelationship(victimProfile.uuid, player.getUUID().toString(), -25);
                victimProfile.lastAction = "was attacked by " + player.getName().getString();
            } else if (attacker instanceof SmartPlayerEntity npcAttacker) {
                NpcProfile attackerProfile = data.profile(npcAttacker.getUUID().toString());
                if (attackerProfile != null) {
                    data.adjustRelationship(victimProfile.uuid, attackerProfile.uuid, -12);
                    if (!attackerProfile.clanId.isBlank() && !victimProfile.clanId.isBlank()
                            && !attackerProfile.clanId.equals(victimProfile.clanId)) {
                        data.setClanRelation(attackerProfile.clanId, victimProfile.clanId,
                                data.clanRelation(attackerProfile.clanId, victimProfile.clanId) - 5);
                    }
                }
            }
            data.changed();
        }

        if (victim instanceof ServerPlayer player && attacker instanceof SmartPlayerEntity npc) {
            SmartPlayersSavedData data = SmartPlayersSavedData.get(player.level().getServer());
            NpcProfile npcProfile = data.profile(npc.getUUID().toString());
            if (npcProfile != null) npcProfile.lastAction = "was attacked by " + player.getName().getString();
            data.adjustRelationship(npc.getUUID().toString(), player.getUUID().toString(), -20);
            data.changed();
        }
    }

    @SubscribeEvent
    public void onClanTerritoryBreak(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getLevel().isClientSide() || event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        if (!(player.level() instanceof net.minecraft.server.level.ServerLevel level)) return;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        java.util.List<NpcClan> territories = ClanTerritoryAccess.findClaims(data, level, event.getPos());
        NpcClan denied = territories.stream()
                .filter(clan -> !ClanTerritoryAccess.canModify(data, clan, player.getUUID()))
                .findFirst().orElse(null);
        if (denied == null) return;

        event.setCanceled(true);
        warnTerritoryDenied(player, denied, "break");
    }

    @SubscribeEvent
    public void onClanTerritoryPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!(event.getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        java.util.List<NpcClan> territories = ClanTerritoryAccess.findClaims(data, level, event.getPos());
        NpcClan denied = territories.stream()
                .filter(clan -> !ClanTerritoryAccess.canModify(data, clan, player.getUUID()))
                .findFirst().orElse(null);
        if (denied == null) return;

        event.setCanceled(true);
        warnTerritoryDenied(player, denied, "place");
    }

    private void warnTerritoryDenied(ServerPlayer player, NpcClan territory, String action) {
        long now = player.level().getGameTime();
        long last = lastTerritoryWarning.getOrDefault(player.getUUID(), Long.MIN_VALUE / 2L);
        if (now - last < 40L) return;
        lastTerritoryWarning.put(player.getUUID(), now);
        String verb = "place".equals(action) ? "размещать блоки" : "ломать блоки";
        player.sendSystemMessage(Component.literal("Территория клана " + territory.name
                + " защищена: нельзя " + verb + ". Союзники могут строить, враги во время войны — совершать рейды."));
    }

    @SubscribeEvent
    public void onBlockDrops(BlockDropsEvent event) {
        Entity breaker = event.getBreaker();
        if (!(breaker instanceof ServerPlayer player)) return;

        long reward = oreReward(event.getState());
        if (reward <= 0L) return;
        SmartPlayersSavedData.get(player.level().getServer()).addBalance(player.getUUID(), reward);
        player.sendSystemMessage(Component.literal("+" + reward + " coins"));
    }


    @SubscribeEvent
    public void onNpcAnimalDrops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof Animal)) return;
        if (!(event.getSource().getEntity() instanceof SmartPlayerEntity npc)) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(npc.level().getServer());
        NpcProfile hunter = data.profile(npc.getUUID().toString());
        if (hunter == null || !hunter.alive) return;

        for (ItemEntity drop : new java.util.ArrayList<>(event.getDrops())) {
            ItemStack stack = drop.getItem();
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            hunter.addItem(itemId, stack.getCount());
            drop.discard();
        }
        // The NPC owns the complete vanilla animal loot; it is recovered from the profile on NPC death.
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof net.minecraft.server.level.ServerLevel)) return;
        Entity attacker = event.getSource().getEntity();
        Entity victim = event.getEntity();

        SmartPlayersSavedData data = SmartPlayersSavedData.get(event.getEntity().level().getServer());
        if (attacker instanceof ServerPlayer player) {
            long reward = killReward(victim);
            if (reward > 0L) {
                data.addBalance(player.getUUID(), reward);
                player.sendSystemMessage(Component.literal("+" + reward + " coins"));
            }
            if (victim instanceof SmartPlayerEntity npc) {
                NpcProfile profile = data.profile(npc.getUUID().toString());
                if (profile != null) {
                    data.adjustRelationship(profile.uuid, player.getUUID().toString(), -100);
                    var playerClan = data.playerClan(player.getUUID());
                    if (playerClan != null && !profile.clanId.isBlank()
                            && !playerClan.id.equals(profile.clanId)) {
                        data.setClanRelation(playerClan.id, profile.clanId, -80);
                    }
                }
            }
        } else if (attacker instanceof SmartPlayerEntity npc) {
            NpcProfile profile = data.profile(npc.getUUID().toString());
            if (profile != null) {
                data.addNpcCoins(profile.uuid, killReward(victim));
                profile.kills++;
                String meat = meatFor(victim);
                profile.lastAction = meat.isBlank() ? "won a fight" : "hunted " + meat;
                if (victim instanceof SmartPlayerEntity victimNpc) {
                    NpcProfile victimProfile = data.profile(victimNpc.getUUID().toString());
                    if (victimProfile != null) {
                        data.adjustRelationship(profile.uuid, victimProfile.uuid, -100);
                    }
                } else if (victim instanceof ServerPlayer player) {
                    data.adjustRelationship(profile.uuid, player.getUUID().toString(), -100);
                }
                data.changed();
            }
        }

        if (victim instanceof SmartPlayerEntity npc) {
            NpcProfile profile = data.profile(npc.getUUID().toString());
            if (profile != null && profile.alive) {
                dropNpcInventory(npc, profile);
                data.markNpcDead(profile.uuid, event.getSource().getMsgId());
            }
        }
    }


    private static void dropNpcInventory(SmartPlayerEntity npc, NpcProfile profile) {
        if (!(npc.level() instanceof net.minecraft.server.level.ServerLevel level)) return;
        for (var entry : new java.util.ArrayList<>(profile.inventory.entrySet())) {
            Item item;
            try {
                item = BuiltInRegistries.ITEM.getValue(Identifier.parse(entry.getKey()));
            } catch (RuntimeException exception) {
                continue;
            }
            if (item == Items.AIR) continue;
            int remaining = entry.getValue();
            int stackLimit = Math.max(1, new ItemStack(item).getMaxStackSize());
            while (remaining > 0) {
                int count = Math.min(stackLimit, remaining);
                ItemStack stack = new ItemStack(item, count);
                level.addFreshEntity(new ItemEntity(level, npc.getX(), npc.getY(), npc.getZ(), stack));
                remaining -= count;
            }
            profile.inventory.remove(entry.getKey());
        }
        if (profile.equippedTool != null && !profile.equippedTool.isBlank()) {
            try {
                Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(profile.equippedTool));
                if (item != Items.AIR) {
                    level.addFreshEntity(new ItemEntity(level, npc.getX(), npc.getY(), npc.getZ(), new ItemStack(item)));
                }
            } catch (RuntimeException ignored) {
            }
            profile.equippedTool = "";
        }
    }

    private static long killReward(Entity victim) {
        if (victim instanceof Player) return 25L;
        if (victim instanceof SmartPlayerEntity) return 15L;
        if (victim instanceof Monster) return 3L;
        if (victim instanceof Animal) return 2L;
        return 0L;
    }

    private static String meatFor(Entity victim) {
        if (!(victim instanceof Animal)) return "";
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType()).getPath();
        return switch (id) {
            case "cow", "mooshroom" -> "beef";
            case "pig" -> "porkchop";
            case "sheep" -> "mutton";
            case "chicken" -> "chicken";
            case "rabbit" -> "rabbit";
            default -> "";
        };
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
