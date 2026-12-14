package dev.shuterok.smartplayers.event;

import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.economy.MiningRewards;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcSimulation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;

public final class CommonEvents {
    private static final int MIN_BORDER_CHUNK = -32;
    private static final int MAX_BORDER_CHUNK = 31;
    private static final int MIN_BORDER_BLOCK = -500;
    private static final int MAX_BORDER_BLOCK = 499;
    private static final int WALL_HEIGHT_PER_TICK = 16;
    private static final int MAX_WALL_JOBS_PER_TICK = 4;

    private final Queue<BoundaryWallJob> pendingBoundaryWalls = new ArrayDeque<>();
    private final Set<String> scheduledBoundaryChunks = new HashSet<>();

    private static final class BoundaryWallJob {
        private final net.minecraft.server.level.ServerLevel level;
        private final ChunkPos chunkPos;
        private final boolean westOrEast;
        private final boolean northOrSouth;
        private int nextY;

        private BoundaryWallJob(net.minecraft.server.level.ServerLevel level, ChunkPos chunkPos,
                                boolean westOrEast, boolean northOrSouth) {
            this.level = level;
            this.chunkPos = chunkPos;
            this.westOrEast = westOrEast;
            this.northOrSouth = northOrSouth;
            this.nextY = level.getMinY();
        }

        private String key() {
            return level.dimension().identifier() + "|" + chunkPos.x() + "|" + chunkPos.z();
        }
    }

    @SubscribeEvent
    public void onBoundaryChunkLoad(ChunkEvent.Load event) {
        if (!(event.getChunk().getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return;
        ChunkPos pos = event.getChunk().getPos();
        boolean xEdge = pos.x() == MIN_BORDER_CHUNK || pos.x() == MAX_BORDER_CHUNK;
        boolean zEdge = pos.z() == MIN_BORDER_CHUNK || pos.z() == MAX_BORDER_CHUNK;
        if (!xEdge && !zEdge) return;

        BoundaryWallJob job = new BoundaryWallJob(level, pos, xEdge, zEdge);
        if (scheduledBoundaryChunks.add(job.key())) pendingBoundaryWalls.add(job);
    }

    private void processBoundaryWalls() {
        int jobs = Math.min(MAX_WALL_JOBS_PER_TICK, pendingBoundaryWalls.size());
        for (int i = 0; i < jobs; i++) {
            BoundaryWallJob job = pendingBoundaryWalls.poll();
            if (job == null) break;

            net.minecraft.server.level.ServerLevel level = job.level;
            int minY = level.getMinY();
            int maxY = level.getMaxY();
            BlockPos loadedProbe = new BlockPos(job.chunkPos.getMinBlockX(), minY,
                    job.chunkPos.getMinBlockZ());
            if (!level.hasChunkAt(loadedProbe)) {
                scheduledBoundaryChunks.remove(job.key());
                continue;
            }

            int endY = Math.min(maxY, job.nextY + WALL_HEIGHT_PER_TICK);
            for (int y = job.nextY; y < endY; y++) {
                if (job.westOrEast) {
                    int wallX = job.chunkPos.x() == MIN_BORDER_CHUNK
                            ? MIN_BORDER_BLOCK : MAX_BORDER_BLOCK;
                    int minZ = Math.max(MIN_BORDER_BLOCK, job.chunkPos.getMinBlockZ());
                    int maxZ = Math.min(MAX_BORDER_BLOCK, job.chunkPos.getMinBlockZ() + 15);
                    for (int z = minZ; z <= maxZ; z++) {
                        BlockPos wallPos = new BlockPos(wallX, y, z);
                        if (!level.getBlockState(wallPos).is(Blocks.BEDROCK)) {
                            level.setBlock(wallPos, Blocks.BEDROCK.defaultBlockState(), 2);
                        }
                    }
                }
                if (job.northOrSouth) {
                    int wallZ = job.chunkPos.z() == MIN_BORDER_CHUNK
                            ? MIN_BORDER_BLOCK : MAX_BORDER_BLOCK;
                    int minX = Math.max(MIN_BORDER_BLOCK, job.chunkPos.getMinBlockX());
                    int maxX = Math.min(MAX_BORDER_BLOCK, job.chunkPos.getMinBlockX() + 15);
                    for (int x = minX; x <= maxX; x++) {
                        BlockPos wallPos = new BlockPos(x, y, wallZ);
                        if (!level.getBlockState(wallPos).is(Blocks.BEDROCK)) {
                            level.setBlock(wallPos, Blocks.BEDROCK.defaultBlockState(), 2);
                        }
                    }
                }
            }

            job.nextY = endY;
            if (job.nextY < maxY) {
                pendingBoundaryWalls.add(job);
            } else {
                scheduledBoundaryChunks.remove(job.key());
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
    public void onIncomingDamage(LivingIncomingDamageEvent event) {
        Entity victim = event.getEntity();
        Entity attacker = event.getSource().getEntity();
        if (attacker == null) return;
        if (attacker instanceof SmartPlayerEntity attackingNpc) {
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

        // Transfer the actual vanilla loot-table drops to the NPC inventory.
        // This preserves species-specific drops such as leather, wool, feathers and rabbit hide.
        for (ItemEntity drop : event.getDrops()) {
            ItemStack stack = drop.getItem();
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            hunter.addItem(itemId, stack.getCount());
        }
        event.getDrops().clear();
        String animalId = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).getPath();
        hunter.lastAction = "collected drops from " + animalId;
        data.changed();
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
                    ItemStack toolStack = new ItemStack(item);
                    if (toolStack.getMaxDamage() > 0) {
                        toolStack.setDamageValue(Math.min(toolStack.getMaxDamage() - 1,
                                Math.max(0, profile.equippedToolDamage)));
                    }
                    level.addFreshEntity(new ItemEntity(level, npc.getX(), npc.getY(), npc.getZ(), toolStack));
                }
            } catch (RuntimeException ignored) {
            }
            profile.equippedTool = "";
            profile.equippedToolDamage = 0;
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
            ItemStack stack = new ItemStack(item);
            if (stack.getMaxDamage() > 0) {
                stack.setDamageValue(Math.min(stack.getMaxDamage() - 1,
                        Math.max(0, NpcArmorCrafting.damage(profile, slot))));
            }
            level.addFreshEntity(new ItemEntity(level, x, y, z, stack));
        } catch (RuntimeException ignored) {
        }
        NpcArmorCrafting.setItem(profile, slot, "");
        NpcArmorCrafting.setDamage(profile, slot, 0);
    }

    private static long killReward(Entity victim) {
        if (victim instanceof Player) return 25L;
        if (victim instanceof SmartPlayerEntity) return 15L;
        if (victim instanceof Monster) return 3L;
        if (victim instanceof Animal) return 2L;
        return 0L;
    }

}
