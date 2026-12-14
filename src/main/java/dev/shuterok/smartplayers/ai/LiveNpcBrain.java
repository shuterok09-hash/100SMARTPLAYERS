package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcClanEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class LiveNpcBrain {
    private static final int SEARCH_RADIUS = 12;
    private static final int CHOP_TICKS = 6;
    private static final long HUNGER_INTERVAL = 1200L;

    private LiveNpcBrain() {
    }

    public static void tick(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level)) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null || !profile.alive) return;

        profile.x = npc.blockPosition().getX();
        profile.y = npc.blockPosition().getY();
        profile.z = npc.blockPosition().getZ();
        profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));

        maintainHunger(level, npc, profile);
        if (npc.getTarget() == null && acquireHostileTarget(level, npc, profile, data)) return;
        if (npc.getTarget() != null) return;

        if (!profile.homeBuilt && profile.totalLogs() >= 9 && buildShelter(level, npc, profile)) {
            npc.getNavigation().stop();
            npc.setTargetLog(null);
            data.changed();
            return;
        }

        if (profile.hunger < 65 && profile.totalFood() < 2) {
            BlockPos berries = findNearestBerryBush(level, npc.blockPosition());
            if (berries != null) {
                gatherBerries(level, berries, profile, data);
                return;
            }
        }

        BlockPos target = npc.getTargetLog();
        if (target != null && (!level.hasChunkAt(target) || !level.getBlockState(target).is(BlockTags.LOGS))) {
            npc.setTargetLog(null);
            target = null;
        }

        if (target == null && level.getGameTime() >= npc.getNextResourceSearch()) {
            target = findNearestLog(level, npc.blockPosition());
            npc.setNextResourceSearch(level.getGameTime() + 100L);
            npc.setTargetLog(target);
        }

        if (target == null) return;

        double distance = npc.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D, target.getZ() + 0.5D);
        if (distance > 4.0D) {
            npc.getNavigation().moveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 1.0D);
            return;
        }

        npc.getNavigation().stop();
        if (npc.incrementChoppingTicks() < CHOP_TICKS) return;

        BlockState state = level.getBlockState(target);
        String itemId = BuiltInRegistries.ITEM.getKey(state.getBlock().asItem()).toString();
        if (level.destroyBlock(target, false)) {
            profile.addItem(itemId, 1);
            profile.coins += 1L;
            profile.lastAction = "gathered " + itemId;
            equipTool(npc, profile);
            data.changed();
        }
        npc.setTargetLog(null);
    }

    private static boolean acquireHostileTarget(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile, SmartPlayersSavedData data) {
        for (SmartPlayerEntity other : level.getEntitiesOfClass(SmartPlayerEntity.class,
                npc.getBoundingBox().inflate(16.0D),
                candidate -> candidate != npc && candidate.isAlive())) {
            NpcProfile otherProfile = data.profile(other.getUUID().toString());
            if (otherProfile != null && NpcClanEngine.isHostileToNpc(data, profile, otherProfile)) {
                npc.setTarget(other);
                profile.lastAction = "fighting " + otherProfile.name;
                return true;
            }
        }

        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class,
                npc.getBoundingBox().inflate(14.0D))) {
            if (NpcClanEngine.isHostileToPlayer(data, profile, player.getUUID())) {
                npc.setTarget(player);
                profile.lastAction = "fighting " + player.getName().getString();
                return true;
            }
        }
        return false;
    }

    private static void maintainHunger(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        long now = level.getGameTime();
        if (profile.lastFoodTick <= 0L) profile.lastFoodTick = now;
        long intervals = Math.min(6L, Math.max(0L, (now - profile.lastFoodTick) / HUNGER_INTERVAL));
        if (intervals > 0L) {
            profile.hunger = Math.max(0, profile.hunger - (int) intervals);
            profile.lastFoodTick += intervals * HUNGER_INTERVAL;
        }

        if (profile.hunger <= 65 && profile.totalFood() > 0) {
            for (String itemId : new java.util.ArrayList<>(profile.inventory.keySet())) {
                if (!NpcProfile.isFood(itemId) || !profile.takeItem(itemId, 1)) continue;
                profile.hunger = Math.min(100, profile.hunger + foodValue(itemId));
                npc.heal(3.0F);
                profile.lastAction = "ate " + itemId;
                break;
            }
        } else if (profile.hunger <= 0 && now % 200L == 0L) {
            npc.hurtServer(level, level.damageSources().starve(), 1.0F);
        }
    }

    private static int foodValue(String itemId) {
        if (itemId.endsWith(":cooked_beef") || itemId.endsWith(":cooked_porkchop")) return 35;
        if (itemId.endsWith(":bread") || itemId.endsWith(":baked_potato")) return 25;
        if (itemId.endsWith(":cooked_mutton") || itemId.endsWith(":cooked_chicken")
                || itemId.endsWith(":cooked_salmon")) return 20;
        return 12;
    }

    private static void equipTool(SmartPlayerEntity npc, NpcProfile profile) {
        if (profile.totalLogs() >= 3 && npc.getMainHandItem().isEmpty()) {
            npc.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.WOODEN_AXE));
        }
    }

    private static BlockPos findNearestBerryBush(ServerLevel level, BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    BlockState state = level.getBlockState(candidate);
                    if (state.is(Blocks.SWEET_BERRY_BUSH)
                            && state.getValue(SweetBerryBushBlock.AGE) >= 2) {
                        double distance = candidate.distToCenterSqr(origin.getX() + 0.5D,
                                origin.getY(), origin.getZ() + 0.5D);
                        if (distance < bestDistance) {
                            best = candidate;
                            bestDistance = distance;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static void gatherBerries(ServerLevel level, BlockPos position, NpcProfile profile,
                                       SmartPlayersSavedData data) {
        BlockState state = level.getBlockState(position);
        if (!state.is(Blocks.SWEET_BERRY_BUSH)
                || state.getValue(SweetBerryBushBlock.AGE) < 2) return;
        int count = state.getValue(SweetBerryBushBlock.AGE) == 3 ? 2 : 1;
        level.setBlock(position, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
        profile.addItem("minecraft:sweet_berries", count);
        profile.lastAction = "foraged sweet berries";
        data.changed();
    }

    private static BlockPos findNearestLog(ServerLevel level, BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (Math.abs(x) > 490 || Math.abs(z) > 490) continue;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;

                for (int dy = -3; dy <= 8; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (level.getBlockState(candidate).is(BlockTags.LOGS)) {
                        double distance = candidate.distToCenterSqr(origin.getX() + 0.5D,
                                origin.getY(), origin.getZ() + 0.5D);
                        if (distance < bestDistance) {
                            best = candidate;
                            bestDistance = distance;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static boolean buildShelter(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        int x = npc.blockPosition().getX();
        int y = npc.blockPosition().getY() - 1;
        int z = npc.blockPosition().getZ();
        BlockPos floor = new BlockPos(x, y, z);

        if (!level.hasChunkAt(floor) || level.getBlockState(floor).isAir()) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 1; dy <= 3; dy++) {
                    BlockPos check = new BlockPos(x + dx, y + dy, z + dz);
                    if (!level.hasChunkAt(check) || !level.getBlockState(check).isAir()) return false;
                }
            }
        }

        if (!takeLogs(profile, 9)) return false;

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(new BlockPos(x + dx, y, z + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x + dx, y + 3, z + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                for (int dy = 1; dy <= 2; dy++) {
                    boolean perimeter = Math.abs(dx) == 1 || Math.abs(dz) == 1;
                    boolean doorway = dz == 1 && dx == 0 && dy == 1;
                    if (perimeter && !doorway) {
                        level.setBlock(new BlockPos(x + dx, y + dy, z + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    }
                }
            }
        }

        profile.homeBuilt = true;
        profile.homeX = x;
        profile.homeY = y;
        profile.homeZ = z;
        profile.lastAction = "built a shelter";
        return true;
    }

    private static boolean takeLogs(NpcProfile profile, int count) {
        int remaining = count;
        for (String itemId : new java.util.ArrayList<>(profile.inventory.keySet())) {
            if (!(itemId.endsWith("_log") || itemId.endsWith("_stem"))) continue;
            int take = Math.min(remaining, profile.countItem(itemId));
            if (take > 0) profile.takeItem(itemId, take);
            remaining -= take;
            if (remaining <= 0) return true;
        }
        return false;
    }
}
