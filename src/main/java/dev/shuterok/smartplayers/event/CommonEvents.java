package dev.shuterok.smartplayers.event;

import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.ai.NpcCombatEngagement;
import dev.shuterok.smartplayers.ai.NpcCombatShield;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.economy.MiningRewards;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcSimulation;
import dev.shuterok.smartplayers.sim.NpcExperienceProgression;
import dev.shuterok.smartplayers.sim.NpcLootCollection;
import dev.shuterok.smartplayers.sim.NpcResourceLedger;
import dev.shuterok.smartplayers.sim.WorldBoundaryWalls;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;


public final class CommonEvents {
    @SubscribeEvent
    public void onBoundaryChunkLoad(ChunkEvent.Load event) {
        if (!(event.getChunk().getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return;
        WorldBoundaryWalls.onChunkLoad(level, event.getChunk().getPos());
    }

    private void processBoundaryWalls() {
        WorldBoundaryWalls.tick();
    }

    @SubscribeEvent
    public void onEntityTickPost(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof net.minecraft.world.entity.monster.hoglin.Hoglin hoglin
                && !hoglin.level().isClientSide()) {
            NpcCombatEngagement.retainHoglinBrainTarget(hoglin);
        }
    }

    @SubscribeEvent
    public void onNpcDimensionTravel(EntityTravelToDimensionEvent event) {
        if (!(event.getEntity() instanceof SmartPlayerEntity npc)) return;
        // The End remains a normal vanilla dimension. Autonomous Smart Players never enter it.
        if (Level.END.equals(event.getDimension())) {
            event.setCanceled(true);
            SmartPlayersSavedData data = SmartPlayersSavedData.get(npc.level().getServer());
            NpcProfile profile = data.profile(npc.getUUID().toString());
            if (profile != null) {
                profile.lastAction = "refused travel to the End";
                data.changed();
            }
        }
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        NpcSimulation.initializeWorld(event.getServer());
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        processBoundaryWalls();
        long tick = event.getServer().overworld().getGameTime();
        NpcSimulation.tick(event.getServer(), tick);
        // Reassert Brain-driven Hoglin targets after the full vanilla level/entity tick.
        NpcCombatEngagement.retainTrackedHoglinTargets(event.getServer());
        if (tick % 600L == 0L) {
            for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
                SmartPlayersCommands.sendMapMarkers(player);
            }
        }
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
        if (event.getEntity() instanceof ServerPlayer player) {
            SmartPlayersCommands.sendMapMarkers(player);
        }
    }

    @SubscribeEvent
    public void onLivingDamagePost(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof SmartPlayerEntity npc) {
            LiveNpcBrain.onDamaged(npc);
        }
    }

    @SubscribeEvent
    public void onSmartPlayerShieldBlock(LivingShieldBlockEvent event) {
        if (!(event.getEntity() instanceof SmartPlayerEntity npc)
                || !event.getOriginalBlock() || !event.getBlocked()
                || event.getOptionalBlockedDamage().orElse(0.0F) <= 0.0F
                || !(npc.level() instanceof net.minecraft.server.level.ServerLevel level)) return;

        // NeoForge's 26.4 BlocksAttacks.hurtBlockingItem currently applies durability
        // inside a Player-only branch. SmartPlayer is a Mob, so a successful vanilla
        // shield block otherwise costs it zero durability. Mirror the native fixed-cost
        // path here, operating on the real in-use stack before the damage sequence exits.
        net.minecraft.world.InteractionHand hand = npc.getUsedItemHand();
        ItemStack blockingStack = npc.getItemInHand(hand);
        if (!blockingStack.is(Items.SHIELD)) {
            if (!npc.getOffhandItem().is(Items.SHIELD)) return;
            hand = net.minecraft.world.InteractionHand.OFF_HAND;
            blockingStack = npc.getOffhandItem();
        }

        int wear = Math.max(1, event.shieldDamage());
        event.setShieldDamage(wear);
        final net.minecraft.world.InteractionHand brokenHand = hand;
        blockingStack.hurtAndBreak(wear, level, npc,
                brokenItem -> npc.onEquippedItemBroken(brokenItem, brokenHand.asEquipmentSlot()));

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile != null) {
            profile.structureSites.put("combat_shield_last_block", Long.toString(level.getGameTime()));
            NpcCombatShield.syncEquipment(npc, profile);
            data.changed();
        }
    }

    @SubscribeEvent
    public void onIncomingDamage(LivingIncomingDamageEvent event) {
        Entity victim = event.getEntity();
        Entity attacker = event.getSource().getEntity();
        if (attacker == null) return;
        if (attacker instanceof SmartPlayerEntity attackingNpc
                && event.getSource().getDirectEntity() == attackingNpc) {
            // Melee hits consume the held weapon through vanilla. Projectile shots have
            // their own persisted bow durability and must not overwrite the primary tool.
            LiveNpcBrain.onAttackHit(attackingNpc);
        }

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
    public void onRewardableBlockPlaced(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return;
        if (!(event.getEntity() instanceof ServerPlayer)) return;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        // Track every player-placed block, not only rewardable ores/logs. NPC site clearing
        // may remove natural vegetation and trees, but must never overwrite a player build.
        data.trackPlacedRewardBlock(level.dimension().identifier().toString(), event.getPos());
    }

    @SubscribeEvent
    public void onBlockDrops(BlockDropsEvent event) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(event.getLevel().getServer());
        String dimension = event.getLevel().dimension().identifier().toString();
        boolean playerPlaced = data.consumePlacedRewardBlock(dimension, event.getPos());
        Entity breaker = event.getBreaker();
        if (!(breaker instanceof ServerPlayer player) || playerPlaced) return;

        String blockId = BuiltInRegistries.BLOCK.getKey(event.getState().getBlock()).toString();
        long reward = MiningRewards.coinsForBlock(blockId);
        if (reward <= 0L) return;
        data.addBalance(player.getUUID(), reward);
        player.sendSystemMessage(Component.literal("+" + reward + " coins за " + blockId));
    }


    @SubscribeEvent
    public void onNpcAnimalDrops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof Animal)) return;
        if (!(event.getSource().getEntity() instanceof SmartPlayerEntity npc)) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(npc.level().getServer());
        NpcProfile hunter = data.profile(npc.getUUID().toString());
        if (hunter == null || !hunter.alive) return;

        // Transfer the actual vanilla loot-table drops through the shared inventory path.
        // Overflow is dropped at the hunter rather than silently discarded by addItem().
        int foodUnits = 0;
        for (ItemEntity drop : event.getDrops()) {
            ItemStack stack = drop.getItem();
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            NpcLootCollection.collectOrDrop((net.minecraft.server.level.ServerLevel) npc.level(),
                    npc.blockPosition(), hunter, itemId, stack.getCount());
            if (NpcProfile.isFood(itemId)) foodUnits += stack.getCount();
        }
        if (foodUnits > 0) {
            NpcResourceLedger.recordPhysicalHarvest(data, hunter, "food", foodUnits,
                    npc.level().getGameTime());
        }
        event.getDrops().clear();
        String animalId = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).getPath();
        hunter.lastAction = "collected drops from " + animalId;
        data.changed();
    }

    @SubscribeEvent
    public void onNpcMonsterDrops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof Enemy)) return;
        if (!(event.getSource().getEntity() instanceof SmartPlayerEntity npc)) return;
        if (!(npc.level() instanceof net.minecraft.server.level.ServerLevel level)) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile hunter = data.profile(npc.getUUID().toString());
        if (hunter == null || !hunter.alive) return;

        int collected = 0;
        for (ItemEntity drop : event.getDrops()) {
            ItemStack stack = drop.getItem();
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            NpcLootCollection.collectOrDrop(level, npc.blockPosition(), hunter, itemId, stack.getCount());
            collected += stack.getCount();
        }
        event.getDrops().clear();
        if (collected > 0) {
            String mobId = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).getPath();
            hunter.lastAction = "collected real loot from " + mobId;
            data.changed();
        }
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof net.minecraft.server.level.ServerLevel level)) return;
        Entity attacker = event.getSource().getEntity();
        Entity victim = event.getEntity();

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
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
                // NPCs are not Player instances, so vanilla's normal XP-orb gate does
                // not award them experience. Use the same vanilla reward calculation
                // (including the killer context) and credit the persistent NPC profile.
                if (victim instanceof Mob killedMob) {
                    awardMobKillExperience(level, npc, killedMob, profile);
                }
                data.addNpcCoins(profile.uuid, killReward(victim));
                profile.kills++;
                if (!(victim instanceof Animal)) profile.lastAction = "won a fight";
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
                profile.x = npc.blockPosition().getX();
                profile.y = npc.blockPosition().getY();
                profile.z = npc.blockPosition().getZ();
                dropNpcInventory(npc, profile);
                data.markNpcDead(profile.uuid, event.getSource().getMsgId(),
                        npc.level().getGameTime());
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
                // Keep unresolvable item IDs for markNpcDead's retryable old-life snapshot.
                continue;
            }
            if (item == Items.AIR) continue;
            int remaining = entry.getValue() == null ? 0 : Math.max(0, entry.getValue());
            int stackLimit = Math.max(1, new ItemStack(item).getMaxStackSize());
            while (remaining > 0) {
                int count = Math.min(stackLimit, remaining);
                ItemStack stack = new ItemStack(item, count);
                ItemEntity drop = new ItemEntity(level, npc.getX(), npc.getY(), npc.getZ(), stack);
                drop.setDefaultPickUpDelay();
                if (!level.addFreshEntity(drop)) break;
                remaining -= count;
            }
            if (remaining <= 0) profile.inventory.remove(entry.getKey());
            else profile.inventory.put(entry.getKey(), remaining);
        }
        if (profile.equippedTool != null && !profile.equippedTool.isBlank()) {
            boolean droppedTool = false;
            try {
                Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(profile.equippedTool));
                if (item != Items.AIR) {
                    boolean hasPayload = profile.equippedToolData != null
                            && !profile.equippedToolData.isBlank();
                    ItemStack toolStack = hasPayload
                            ? new NpcStoredStack(profile.equippedTool, 1, profile.equippedToolData,
                                    profile.equippedToolDamage).toItemStack(level.registryAccess())
                            : ItemStack.EMPTY;
                    // If registry-backed components cannot be decoded or the world
                    // rejects the drop, keep the equipped fields for the retryable death snapshot.
                    if (!hasPayload) {
                        toolStack = new ItemStack(item);
                        if (toolStack.getMaxDamage() > 0) {
                            toolStack.setDamageValue(Math.min(toolStack.getMaxDamage() - 1,
                                    Math.max(0, profile.equippedToolDamage)));
                        }
                    }
                    if (!toolStack.isEmpty()) {
                        ItemEntity drop = new ItemEntity(level, npc.getX(), npc.getY(), npc.getZ(), toolStack);
                        drop.setDefaultPickUpDelay();
                        droppedTool = level.addFreshEntity(drop);
                    }
                }
            } catch (RuntimeException ignored) {
            }
            if (droppedTool) {
                profile.equippedTool = "";
                profile.equippedToolData = "";
                profile.equippedToolDamage = 0;
            }
        }
        dropArmorItem(level, npc.getX(), npc.getY(), npc.getZ(), profile, "helmet");
        dropArmorItem(level, npc.getX(), npc.getY(), npc.getZ(), profile, "chestplate");
        dropArmorItem(level, npc.getX(), npc.getY(), npc.getZ(), profile, "leggings");
        dropArmorItem(level, npc.getX(), npc.getY(), npc.getZ(), profile, "boots");
        profile.pendingDeathDrops = false;
    }

    private static void dropArmorItem(net.minecraft.server.level.ServerLevel level,
                                      double x, double y, double z, NpcProfile profile, String slot) {
        String itemId = NpcArmorCrafting.item(profile, slot);
        if (itemId.isBlank()) return;
        try {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
            if (item == Items.AIR) return;
            String payload = NpcArmorCrafting.data(profile, slot);
            ItemStack stack;
            if (payload != null && !payload.isBlank()) {
                stack = new NpcStoredStack(itemId, 1, payload,
                        NpcArmorCrafting.damage(profile, slot)).toItemStack(level.registryAccess());
                if (stack.isEmpty()) return;
            } else {
                stack = new ItemStack(item);
                if (stack.getMaxDamage() > 0) {
                    stack.setDamageValue(Math.min(stack.getMaxDamage() - 1,
                            Math.max(0, NpcArmorCrafting.damage(profile, slot))));
                }
            }
            ItemEntity drop = new ItemEntity(level, x, y, z, stack);
            drop.setDefaultPickUpDelay();
            if (!level.addFreshEntity(drop)) return;
        } catch (RuntimeException ignored) {
            return;
        }
        NpcArmorCrafting.setItem(profile, slot, "");
        NpcArmorCrafting.setDamage(profile, slot, 0);
    }

    /**
     * Credits the exact vanilla mob-kill XP reward to a persistent NPC profile.
     * Kept separate so the server event and integration tests use the same calculation.
     */
    public static long awardMobKillExperience(net.minecraft.server.level.ServerLevel level,
                                              SmartPlayerEntity killer, Mob victim,
                                              NpcProfile profile) {
        if (level == null || killer == null || victim == null || profile == null) return 0L;
        int reward = victim.getExperienceReward(level, killer);
        return reward > 0 ? NpcExperienceProgression.grant(profile, reward) : 0L;
    }

    private static long killReward(Entity victim) {
        if (victim instanceof Player) return 25L;
        if (victim instanceof SmartPlayerEntity) return 15L;
        if (victim instanceof Enemy) return 3L;
        if (victim instanceof Animal) return 2L;
        return 0L;
    }

}
