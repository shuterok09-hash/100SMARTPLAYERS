package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Persisted, real-block Nether expeditions. Portal frames are assembled from actual
 * obsidian, ignited with a real flint-and-steel ItemStack, and entered by vanilla entity
 * portal handling. No dimension, chunk or terrain is created by this controller.
 */
public final class NpcNetherExpedition {
    private static final String STATE = "nether_expedition_state";
    private static final String FRAME = "nether_expedition_frame";
    private static final String STARTED = "nether_expedition_started";
    private static final String IGNITION = "nether_expedition_ignition";
    private static final String RETURN_PORTAL = "nether_return_portal";
    private static final String RETURN_SCAN = "nether_return_portal_next_scan";
    private static final String BARTER_ITEM = "nether_barter_item_uuid";
    private static final int FRAME_BLOCKS = 10;
    private static final int MIN_FOOD = 6;
    private static final int RETURN_INVENTORY_SLOTS = 30;
    private static final long MAX_EXCURSION_TICKS = 36_000L;

    private NpcNetherExpedition() {
    }

    private record PortalFrame(BlockPos base, Direction.Axis axis) {
    }

    public static boolean needsObsidian(NpcProfile profile) {
        return expeditionMiner(profile) && state(profile).equals("idle")
                && profile.countItem("minecraft:obsidian") < FRAME_BLOCKS
                && profile.hunger >= 35 && profile.health >= 12;
    }

    public static boolean needsFlint(NpcProfile profile) {
        return expeditionMiner(profile) && state(profile).equals("idle")
                && profile.countItem("minecraft:flint_and_steel") == 0
                && profile.hunger >= 35 && profile.health >= 12;
    }

    /** Called by both live and virtual miners to prioritize real portal ingredients. */
    public static BlockPos findPortalMaterialTarget(ServerLevel level, BlockPos origin,
                                                     NpcProfile profile, int radius) {
        if (level == null || origin == null || profile == null || !expeditionMiner(profile)) return null;
        String wanted = needsObsidian(profile) ? "obsidian"
                : needsFlint(profile) ? "gravel" : "";
        if (wanted.isBlank()) return null;

        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                BlockPos probe = new BlockPos(x, origin.getY(), z);
                if (!level.hasChunkAt(probe)) continue;
                for (int dy = -8; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)) continue;
                    boolean match = "obsidian".equals(wanted)
                            ? level.getBlockState(candidate).is(Blocks.OBSIDIAN)
                            : level.getBlockState(candidate).is(Blocks.GRAVEL);
                    if (!match) continue;
                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Uses a real water bucket on a real source-lava block. Vanilla fluid updates
     * perform the lava-to-obsidian conversion; the NPC only handles bucket contents.
     */
    public static boolean preparePortalMaterials(ServerLevel level, SmartPlayerEntity npc,
                                                 NpcProfile profile) {
        if (level == null || profile == null
                || !NpcDimensionPolicy.OVERWORLD.equals(level.dimension().identifier().toString())) return false;
        long now = level.getGameTime();
        if (now < readLong(profile, "nether_material_next_action", 0L)) return false;
        writeLong(profile, "nether_material_next_action", now + 100L);

        String ownedWater = sites(profile).getOrDefault("nether_expedition_water", "");
        if (!ownedWater.isBlank()) {
            BlockPos waterSource = decodePosition(ownedWater);
            if (waterSource == null) {
                sites(profile).remove("nether_expedition_water");
            } else if (!level.hasChunkAt(waterSource)) {
                // Keep the ownership record until the naturally loaded chunk returns.
                return false;
            } else if (level.getBlockState(waterSource).is(Blocks.WATER)
                    && level.getFluidState(waterSource).isSource()) {
                if (hasAdjacentObsidian(level, waterSource)
                        && profile.countItem("minecraft:bucket") > 0
                        && profile.canAddItem("minecraft:water_bucket", 1)
                        && profile.takeItem("minecraft:bucket", 1)) {
                    level.setBlock(waterSource, Blocks.AIR.defaultBlockState(), 3);
                    profile.addItem("minecraft:water_bucket", 1);
                    sites(profile).remove("nether_expedition_water");
                    profile.lastAction = "recovered the water bucket after forming real obsidian";
                    return true;
                }
                return false;
            } else {
                sites(profile).remove("nether_expedition_water");
            }
        }

        // Finish restoring any placed water above before deciding whether more obsidian is needed.
        if (!needsObsidian(profile)) return false;
        BlockPos origin = npc == null ? new BlockPos(profile.x, profile.y, profile.z) : npc.blockPosition();

        if (profile.countItem("minecraft:water_bucket") > 0) {
            LavaContact contact = findLavaContact(level, origin);
            if (contact != null && profile.canAddItem("minecraft:bucket", 1)
                    && profile.takeItem("minecraft:water_bucket", 1)) {
                if (!level.setBlock(contact.water(), Blocks.WATER.defaultBlockState(), 3)) {
                    profile.addItem("minecraft:water_bucket", 1);
                    return false;
                }
                profile.addItem("minecraft:bucket", 1);
                sites(profile).put("nether_expedition_water",
                        contact.water().getX() + "|" + contact.water().getY() + "|" + contact.water().getZ());
                profile.lastAction = "poured a real water bucket beside source lava to create obsidian";
                return true;
            }
        }

        if (profile.countItem("minecraft:bucket") > 0
                && profile.countItem("minecraft:water_bucket") == 0) {
            BlockPos source = findSourceWater(level, origin);
            if (source != null && profile.canAddItem("minecraft:water_bucket", 1)
                    && profile.takeItem("minecraft:bucket", 1)) {
                level.setBlock(source, Blocks.AIR.defaultBlockState(), 3);
                profile.addItem("minecraft:water_bucket", 1);
                profile.lastAction = "filled an empty bucket from a real source-water block";
                return true;
            }
        }
        return false;
    }

    private record LavaContact(BlockPos lava, BlockPos water) {
    }

    private static LavaContact findLavaContact(ServerLevel level, BlockPos origin) {
        for (int dx = -14; dx <= 14; dx++) {
            for (int dz = -14; dz <= 14; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.OVERWORLD, x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -40; dy <= 4; dy++) {
                    BlockPos lava = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(lava) || !level.getBlockState(lava).is(Blocks.LAVA)
                            || !level.getFluidState(lava).isSource()) continue;
                    for (Direction direction : Direction.Plane.HORIZONTAL) {
                        BlockPos water = lava.relative(direction);
                        if (!level.hasChunkAt(water) || !level.getWorldBorder().isWithinBounds(water)
                                || !level.getBlockState(water).isAir()
                                || !level.getFluidState(water).isEmpty()) continue;
                        return new LavaContact(lava, water);
                    }
                }
            }
        }
        return null;
    }

    private static BlockPos findSourceWater(ServerLevel level, BlockPos origin) {
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.OVERWORLD, x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -8; dy <= 4; dy++) {
                    BlockPos water = new BlockPos(x, origin.getY() + dy, z);
                    if (level.hasChunkAt(water) && level.getBlockState(water).is(Blocks.WATER)
                            && level.getFluidState(water).isSource()) return water;
                }
            }
        }
        return null;
    }

    private static boolean hasAdjacentObsidian(ServerLevel level, BlockPos water) {
        for (Direction direction : Direction.values()) {
            BlockPos adjacent = water.relative(direction);
            if (level.hasChunkAt(adjacent) && level.getBlockState(adjacent).is(Blocks.OBSIDIAN)) return true;
        }
        return false;
    }

    private static BlockPos decodePosition(String encoded) {
        String[] parts = encoded == null ? new String[0] : encoded.split("\\|");
        if (parts.length != 3) return null;
        try {
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static boolean shouldStart(NpcProfile profile) {
        if (!expeditionMiner(profile) || !state(profile).equals("idle")) return false;
        return profile.countItem("minecraft:obsidian") >= FRAME_BLOCKS
                && profile.countItem("minecraft:flint_and_steel") > 0
                && profile.totalFood() >= MIN_FOOD
                && profile.hunger >= 45
                && profile.health >= 16;
    }

    /** Only portal construction, portal transit and a return journey pre-empt ordinary work. */
    /**
     * Nether journeys and structure exploration require a real entity whenever the profile's
     * chunk is already loaded. Vanilla portal transitions and loot containers stay physical.
     */
    public static boolean requiresPhysicalPresence(NpcProfile profile) {
        if (profile == null) return false;
        String phase = state(profile);
        return phase.equals("site_search") || phase.equals("building")
                || phase.equals("entering") || phase.equals("returning")
                || phase.equals("exploring")
                || (phase.equals("idle") && shouldStart(profile));
    }

    /** Portal construction/transit cannot advance without a naturally loaded world. */
    public static boolean requiresLoadedWorld(NpcProfile profile) {
        if (profile == null) return false;
        String phase = state(profile);
        return phase.equals("site_search") || phase.equals("building")
                || phase.equals("entering") || phase.equals("returning");
    }

    public static boolean needsExecution(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null) return false;
        String current = level.dimension().identifier().toString();
        String phase = state(profile);
        if (phase.equals("building") || phase.equals("entering") || phase.equals("returning")
                || phase.equals("site_search")) return true;
        if (phase.equals("idle") && NpcDimensionPolicy.OVERWORLD.equals(current)
                && shouldStart(profile)) return true;
        return phase.equals("exploring") && NpcDimensionPolicy.isNether(current)
                && shouldReturn(level, profile);
    }

    /**
     * Called during the live brain's expedition task. A true return means the expedition
     * owns this work cycle; false lets the normal survival/harvesting brain continue.
     */
    public static boolean tickLive(ServerLevel level, SmartPlayerEntity npc,
                                   NpcProfile profile, long now) {
        if (level == null || npc == null || profile == null || !profile.alive) return false;
        String dimension = level.dimension().identifier().toString();
        String phase = state(profile);

        if (phase.equals("idle") && NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
            if (!shouldStart(profile)) return false;
            setState(profile, "site_search");
            profile.lastAction = "preparing a real Nether portal";
            return true;
        }

        if (phase.equals("exploring") && NpcDimensionPolicy.isNether(dimension)) {
            if (!shouldReturn(level, profile)) return false;
            setState(profile, "returning");
            profile.lastAction = "returning to the Overworld portal";
            return true;
        }

        if (phase.equals("site_search") || phase.equals("building")) {
            if (!NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
                if (NpcDimensionPolicy.isNether(dimension)) {
                    beginExploration(level, npc, profile, now);
                    return true;
                }
                setState(profile, "idle");
                return false;
            }
            PortalFrame frame = decodeFrame(profile);
            if (frame == null) {
                frame = findPortalSite(level, npc.blockPosition());
                if (frame == null) {
                    profile.lastAction = "waiting for a naturally loaded, safe portal site";
                    return true;
                }
                encodeFrame(profile, frame);
                setState(profile, "building");
                profile.lastAction = "found a safe location for the Overworld portal";
                return true;
            }
            if (!standAtSite(level, npc, frame)) return true;

            List<BlockPos> frameBlocks = frameBlocks(frame);
            for (BlockPos position : frameBlocks) {
                if (!level.hasChunkAt(position)
                        || !level.getWorldBorder().isWithinBounds(position)) {
                    profile.lastAction = "portal construction paused at an unloaded or out-of-bounds block";
                    return true;
                }
                if (level.getBlockState(position).is(Blocks.OBSIDIAN)) continue;
                if (!level.getBlockState(position).isAir()) {
                    removeFrame(profile);
                    setState(profile, "site_search");
                    profile.lastAction = "portal site became obstructed; finding another safe location";
                    return true;
                }
                if (!profile.takeItem("minecraft:obsidian", 1)) {
                    setState(profile, "idle");
                    profile.lastAction = "collecting the remaining obsidian for the Nether portal";
                    return false;
                }
                level.setBlock(position, Blocks.OBSIDIAN.defaultBlockState(), 3);
                profile.lastAction = "placed an actual obsidian portal-frame block";
                return true;
            }

            if (portalExists(level, frame)) {
                setState(profile, "entering");
                profile.lastAction = "activated the real Nether portal";
                return true;
            }
            return ignitePortal(level, npc, profile, frame);
        }

        if (phase.equals("entering")) {
            if (NpcDimensionPolicy.isNether(dimension)) {
                beginExploration(level, npc, profile, now);
                return true;
            }
            if (!NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
                setState(profile, "idle");
                return false;
            }
            PortalFrame frame = decodeFrame(profile);
            if (frame == null || !portalExists(level, frame)) {
                setState(profile, "site_search");
                profile.lastAction = "the portal frame needs repair before travel";
                return true;
            }
            BlockPos entrance = portalCenter(frame);
            if (!level.hasChunkAt(entrance)) {
                profile.lastAction = "waiting for the portal chunk to be naturally loaded";
                return true;
            }
            return walkIntoPortal(npc, entrance, now, profile);
        }

        if (phase.equals("returning")) {
            if (NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
                setState(profile, "idle");
                removeFrame(profile);
                profile.lastAction = "returned to the Overworld with Nether resources";
                return true;
            }
            if (!NpcDimensionPolicy.isNether(dimension)) {
                setState(profile, "idle");
                return false;
            }
            BlockPos portal = readPosition(profile, RETURN_PORTAL);
            if (portal != null && level.hasChunkAt(portal)
                    && level.getBlockState(portal).is(Blocks.NETHER_PORTAL)) {
                return walkIntoPortal(npc, portal, now, profile);
            }
            if (now >= readLong(profile, RETURN_SCAN, 0L)) {
                BlockPos nearbyPortal = findNearestPortal(level, npc.blockPosition(), 8);
                writeLong(profile, RETURN_SCAN, now + 100L);
                if (nearbyPortal != null) {
                    writePosition(profile, RETURN_PORTAL, nearbyPortal);
                    return walkIntoPortal(npc, nearbyPortal, now, profile);
                }
            }
            if (portal == null) {
                PortalFrame original = decodeFrame(profile);
                if (original != null) {
                    int targetX = NpcDimensionPolicy.overworldToNether(original.base().getX() + 1);
                    int targetZ = NpcDimensionPolicy.overworldToNether(original.base().getZ() + 1);
                    BlockPos waypoint = netherWaypoint(level, npc, npc.blockPosition(), targetX,
                            original.base().getY(), targetZ);
                    if (waypoint != null) {
                        moveTo(npc, waypoint, now, profile, "returning toward the saved Nether portal");
                        return true;
                    }
                }
            } else {
                BlockPos waypoint = netherWaypoint(level, npc, npc.blockPosition(),
                        portal.getX(), portal.getY(), portal.getZ());
                if (waypoint != null) {
                    moveTo(npc, waypoint, now, profile, "returning to the saved portal");
                    return true;
                }
            }
            profile.lastAction = "waiting for a naturally loaded route to the return portal";
            return true;
        }

        return false;
    }

    /** During a Nether expedition, barter by dropping a real gold item beside a real Piglin. */
    public static void maintainPiglinBarter(ServerLevel level, SmartPlayerEntity npc,
                                            NpcProfile profile, long now) {
        if (level == null || npc == null || profile == null
                || !NpcDimensionPolicy.isNether(level.dimension().identifier().toString())
                || !state(profile).equals("exploring")
                || profile.countItem("minecraft:gold_ingot") <= 0) return;
        long last = readLong(profile, "nether_last_barter", 0L);
        String outstandingId = sites(profile).getOrDefault(BARTER_ITEM, "");
        if (!outstandingId.isBlank()) {
            boolean stillExists = false;
            try {
                var outstanding = level.getEntity(java.util.UUID.fromString(outstandingId));
                stillExists = outstanding instanceof ItemEntity item && item.isAlive();
            } catch (IllegalArgumentException ignored) {
                sites(profile).remove(BARTER_ITEM);
            }
            if (stillExists || now - last < 2_400L) return;
            sites(profile).remove(BARTER_ITEM);
        }
        if (now - last < 200L) return;

        var piglins = level.getEntitiesOfClass(
                net.minecraft.world.entity.monster.piglin.Piglin.class,
                npc.getBoundingBox().inflate(8.0D),
                piglin -> piglin.isAlive() && !piglin.isBaby());
        if (piglins.isEmpty()) return;
        var piglin = piglins.stream()
                .min(java.util.Comparator.comparingDouble(npc::distanceToSqr))
                .orElse(null);
        if (piglin == null) return;

        if (!profile.takeItem("minecraft:gold_ingot", 1)) return;
        ItemEntity gold = new ItemEntity(level, piglin.getX(), piglin.getY() + 0.5D,
                piglin.getZ(), new ItemStack(Items.GOLD_INGOT));
        if (!level.addFreshEntity(gold)) {
            profile.addItem("minecraft:gold_ingot", 1);
            return;
        }
        writeLong(profile, "nether_last_barter", now);
        sites(profile).put(BARTER_ITEM, gold.getUUID().toString());
        profile.lastAction = "offered a real gold ingot to a Piglin for vanilla bartering";
    }

    public static boolean isBarterItem(NpcProfile profile, ItemEntity item) {
        return profile != null && item != null
                && item.getUUID().toString().equals(sites(profile).getOrDefault(BARTER_ITEM, ""));
    }

    private static boolean expeditionMiner(NpcProfile profile) {
        return profile != null && profile.alive && "miner".equals(profile.profession)
                && NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                    NpcDimensionPolicy.OVERWORLD)
                && profile.homeBuilt && profile.homeFurnished
                && NpcToolCrafting.tierOf(profile.equippedTool) >= 4;
    }

    private static boolean shouldReturn(ServerLevel level, NpcProfile profile) {
        if (profile.health <= 8 || profile.hunger <= 15 || profile.usedInventorySlots() >= RETURN_INVENTORY_SLOTS) {
            return true;
        }
        boolean hasAncientDebrisForIngot = profile.countItem("minecraft:ancient_debris") >= 4;
        boolean hasScrapForIngot = profile.countItem("minecraft:netherite_scrap") >= 4;
        boolean hasGoldForIngot = profile.countItem("minecraft:gold_ingot") >= 4
                || profile.countItem("minecraft:gold_nugget") >= 36;
        if ((hasAncientDebrisForIngot || hasScrapForIngot) && hasGoldForIngot
                && profile.countItem("minecraft:netherite_upgrade_smithing_template") > 0) return true;
        long started = readLong(profile, STARTED, level.getGameTime());
        return level.getGameTime() - started >= MAX_EXCURSION_TICKS;
    }

    private static void beginExploration(ServerLevel level, SmartPlayerEntity npc,
                                         NpcProfile profile, long now) {
        setState(profile, "exploring");
        writeLong(profile, STARTED, now);
        BlockPos portal = findNearestPortal(level, npc.blockPosition(), 8);
        if (portal != null) writePosition(profile, RETURN_PORTAL, portal);
        writeLong(profile, RETURN_SCAN, now + 100L);
        profile.lastAction = "entered the Nether through a real portal";
    }

    private static boolean standAtSite(ServerLevel level, SmartPlayerEntity npc, PortalFrame frame) {
        BlockPos work = workPosition(frame);
        if (!level.hasChunkAt(work)) return false;
        if (npc.distanceToSqr(work.getX() + 0.5D, work.getY(), work.getZ() + 0.5D) <= 4.0D) {
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            return true;
        }
        moveTo(npc, work, level.getGameTime(), null, "walking to the portal construction site");
        return false;
    }

    private static boolean walkIntoPortal(SmartPlayerEntity npc, BlockPos portal, long now,
                                          NpcProfile profile) {
        if (npc.level() instanceof ServerLevel level) {
            var portalBounds = new net.minecraft.world.phys.AABB(
                    portal.getX(), portal.getY(), portal.getZ(),
                    portal.getX() + 1.0D, portal.getY() + 1.0D, portal.getZ() + 1.0D);
            // Do not stop merely because the entity is one block away. Vanilla changes
            // dimensions only after its bounding box actually intersects a portal block.
            if (level.getBlockState(npc.blockPosition()).is(Blocks.NETHER_PORTAL)
                    || npc.getBoundingBox().intersects(portalBounds)) {
                npc.getNavigation().stop();
                profile.lastAction = "inside the active Nether portal; waiting for vanilla transfer";
                return true;
            }
        }
        moveTo(npc, portal, now, profile, "walking through the active portal");
        return true;
    }

    private static void moveTo(SmartPlayerEntity npc, BlockPos target, long now,
                               NpcProfile profile, String action) {
        var path = npc.getNavigation().getPath();
        if (npc.getNavigation().isDone() || path == null || !target.equals(path.getTarget())) {
            npc.getNavigation().moveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 1.0D);
        }
        if (npc.isNavigationStuck(target, now)) {
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            if (profile != null) profile.lastAction = "portal route blocked; retrying another approach";
        } else if (profile != null) {
            profile.lastAction = action;
        }
    }

    private static boolean ignitePortal(ServerLevel level, SmartPlayerEntity npc,
                                        NpcProfile profile, PortalFrame frame) {
        if (profile.countItem("minecraft:flint_and_steel") <= 0) {
            setState(profile, "idle");
            profile.lastAction = "crafting or acquiring flint and steel before ignition";
            return false;
        }
        List<BlockPos> interiors = portalInterior(frame);
        int start = (int) readLong(profile, IGNITION, 0L);
        for (int i = start; i < interiors.size(); i++) {
            BlockPos firePosition = interiors.get(i);
            if (!level.hasChunkAt(firePosition) || !level.getBlockState(firePosition).isAir()) continue;
            if (!damageFlintAndSteel(profile, level)) return false;
            level.setBlock(firePosition, Blocks.FIRE.defaultBlockState(), 3);
            writeLong(profile, IGNITION, i + 1L);
            if (portalExists(level, frame)) {
                setState(profile, "entering");
                profile.lastAction = "ignited the obsidian frame and activated a real Nether portal";
                return true;
            }
            if (level.getBlockState(firePosition).is(Blocks.FIRE)) {
                level.setBlock(firePosition, Blocks.AIR.defaultBlockState(), 3);
            }
            return true;
        }
        writeLong(profile, IGNITION, 0L);
        profile.lastAction = "retrying portal ignition from another interior block";
        return true;
    }

    private static boolean damageFlintAndSteel(NpcProfile profile, ServerLevel level) {
        if (profile.richInventory != null) {
            for (int index = 0; index < profile.richInventory.size(); index++) {
                var stored = profile.richInventory.get(index);
                if (stored == null || !stored.isValid()
                        || !"minecraft:flint_and_steel".equals(stored.itemId)) continue;
                ItemStack stack = stored.toItemStack(level.registryAccess());
                if (stack.isEmpty()) continue;
                int damage = stack.getDamageValue()
                        + Math.max(0, EnchantmentHelper.processDurabilityChange(level, stack, 1));
                if (damage >= stack.getMaxDamage()) {
                    profile.richInventory.remove(index);
                } else {
                    stack.setDamageValue(damage);
                    stored.damage = damage;
                    stored.stackData = dev.shuterok.smartplayers.data.NpcStoredStack
                            .encodeSingle(stack, level.registryAccess());
                }
                return true;
            }
        }
        if (!profile.takeItem("minecraft:flint_and_steel", 1)) return false;
        ItemStack stack = new ItemStack(Items.FLINT_AND_STEEL);
        stack.setDamageValue(1);
        return profile.addStack(stack) == 1;
    }

    private static PortalFrame findPortalSite(ServerLevel level, BlockPos origin) {
        String dimension = level.dimension().identifier().toString();
        for (int radius = 3; radius <= 14; radius += 2) {
            for (int dx = -radius; dx <= radius; dx += 2) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    int x = origin.getX() + dx;
                    int z = origin.getZ() + dz;
                    BlockPos probe = new BlockPos(x, origin.getY(), z);
                    if (!level.hasChunkAt(probe)) continue;
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    for (Direction.Axis axis : new Direction.Axis[]{Direction.Axis.X, Direction.Axis.Z}) {
                        PortalFrame candidate = new PortalFrame(new BlockPos(x, y, z), axis);
                        if (!NpcDimensionPolicy.safePortalFramePosition(dimension,
                                candidate.base().getX() + 1, candidate.base().getZ() + 1)) continue;
                        if (isSafeFrameSite(level, candidate)) return candidate;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isSafeFrameSite(ServerLevel level, PortalFrame frame) {
        BlockPos base = frame.base();
        for (int width = 0; width < 4; width++) {
            BlockPos bottom = frame.axis() == Direction.Axis.X
                    ? base.offset(width, 0, 0) : base.offset(0, 0, width);
            BlockPos floor = bottom.below();
            if (!level.hasChunkAt(floor)
                    || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) return false;
        }
        for (BlockPos position : frameBlocks(frame)) {
            if (!level.hasChunkAt(position) || !level.getWorldBorder().isWithinBounds(position)) return false;
            if (!level.getBlockState(position).isAir()
                    && !level.getBlockState(position).is(Blocks.OBSIDIAN)) return false;
        }
        for (BlockPos position : portalInterior(frame)) {
            if (!level.hasChunkAt(position) || !level.getWorldBorder().isWithinBounds(position)
                    || !level.getBlockState(position).isAir()) return false;
        }
        BlockPos stand = workPosition(frame);
        return level.hasChunkAt(stand) && level.getWorldBorder().isWithinBounds(stand)
                && level.getBlockState(stand).isAir() && level.getBlockState(stand.above()).isAir();
    }

    private static List<BlockPos> frameBlocks(PortalFrame frame) {
        List<BlockPos> result = new ArrayList<>(FRAME_BLOCKS);
        BlockPos base = frame.base();
        for (int width = 1; width <= 2; width++) {
            result.add(frame.axis() == Direction.Axis.X
                    ? base.offset(width, 0, 0) : base.offset(0, 0, width));
            result.add(frame.axis() == Direction.Axis.X
                    ? base.offset(width, 4, 0) : base.offset(0, 4, width));
        }
        for (int height = 1; height <= 3; height++) {
            result.add(base.offset(0, height, 0));
            result.add(frame.axis() == Direction.Axis.X
                    ? base.offset(3, height, 0) : base.offset(0, height, 3));
        }
        return result;
    }

    private static List<BlockPos> portalInterior(PortalFrame frame) {
        List<BlockPos> result = new ArrayList<>(6);
        for (int width = 1; width <= 2; width++) {
            for (int height = 1; height <= 3; height++) {
                result.add(frame.axis() == Direction.Axis.X
                        ? frame.base().offset(width, height, 0)
                        : frame.base().offset(0, height, width));
            }
        }
        return result;
    }

    private static BlockPos portalCenter(PortalFrame frame) {
        return frame.axis() == Direction.Axis.X
                ? frame.base().offset(1, 2, 0)
                : frame.base().offset(0, 2, 1);
    }

    private static BlockPos workPosition(PortalFrame frame) {
        return frame.axis() == Direction.Axis.X
                ? frame.base().offset(1, 1, 2)
                : frame.base().offset(2, 1, 1);
    }

    private static boolean portalExists(ServerLevel level, PortalFrame frame) {
        for (BlockPos position : portalInterior(frame)) {
            if (level.hasChunkAt(position) && level.getBlockState(position).is(Blocks.NETHER_PORTAL)) return true;
        }
        return false;
    }

    private static BlockPos findNearestPortal(ServerLevel level, BlockPos origin, int radius) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                BlockPos probe = new BlockPos(x, origin.getY(), z);
                if (!level.hasChunkAt(probe)) continue;
                for (int dy = -12; dy <= 12; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(Blocks.NETHER_PORTAL)) continue;
                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos netherWaypoint(ServerLevel level, SmartPlayerEntity npc,
                                             BlockPos origin, int targetX, int targetY, int targetZ) {
        int maxStep = Math.min(4, Math.max(Math.abs(targetX - origin.getX()),
                Math.abs(targetZ - origin.getZ())));
        for (int step = maxStep; step >= 1; step--) {
            int directX = origin.getX() + Integer.signum(targetX - origin.getX()) * step;
            int directZ = origin.getZ() + Integer.signum(targetZ - origin.getZ()) * step;
            BlockPos best = null;
            double bestScore = Double.MAX_VALUE;
            for (int lateralX = -2; lateralX <= 2; lateralX++) {
                for (int lateralZ = -2; lateralZ <= 2; lateralZ++) {
                    if (Math.abs(lateralX) + Math.abs(lateralZ) > 3) continue;
                    int x = directX + lateralX;
                    int z = directZ + lateralZ;
                    if (!NpcDimensionPolicy.withinTravelBounds(
                            NpcDimensionPolicy.NETHER, x, z)) continue;
                    BlockPos column = new BlockPos(x, origin.getY(), z);
                    if (!level.hasChunkAt(column)) continue;

                    int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    int[] candidates = {origin.getY(), targetY, surface, surface - 1, surface - 2,
                            surface - 3, surface - 4, origin.getY() + 1, origin.getY() - 1};
                    for (int y : candidates) {
                        if (y < level.getMinY() || y + 1 >= level.getMaxY()) continue;
                        BlockPos feet = new BlockPos(x, y, z);
                        BlockPos floor = feet.below();
                        if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above())
                                || !level.hasChunkAt(floor)
                                || !level.getWorldBorder().isWithinBounds(feet)) continue;
                        var floorState = level.getBlockState(floor);
                        if (!level.getBlockState(feet).isAir()
                                || !level.getBlockState(feet.above()).isAir()
                                || !level.getFluidState(feet).isEmpty()
                                || !level.getFluidState(feet.above()).isEmpty()
                                || !level.getFluidState(floor).isEmpty()
                                || floorState.is(Blocks.MAGMA_BLOCK)
                                || floorState.is(Blocks.FIRE) || floorState.is(Blocks.SOUL_FIRE)
                                || floorState.is(Blocks.CAMPFIRE) || floorState.is(Blocks.SOUL_CAMPFIRE)
                                || !floorState.isFaceSturdy(level, floor, Direction.UP)) continue;
                        var path = npc.getNavigation().createPath(feet, 0);
                        if (path == null || !path.canReach()) continue;

                        long dx = (long) targetX - x;
                        long dz = (long) targetZ - z;
                        double detour = lateralX * lateralX + lateralZ * lateralZ;
                        String biome = level.getBiome(feet).unwrapKey()
                                .map(key -> key.identifier().toString()).orElse("");
                        int risk = biome.endsWith(":basalt_deltas") ? 3
                                : biome.endsWith(":soul_sand_valley") ? 2
                                : biome.endsWith(":nether_wastes") ? 1 : 0;
                        double score = dx * (double) dx + dz * (double) dz
                                + Math.abs(targetY - y) * 2.0D
                                + detour * 12.0D + risk * 256.0D;
                        if (score < bestScore) {
                            best = feet;
                            bestScore = score;
                        }
                    }
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    private static PortalFrame decodeFrame(NpcProfile profile) {
        String encoded = sites(profile).getOrDefault(FRAME, "");
        String[] parts = encoded.split("\\|");
        if (parts.length != 4) return null;
        try {
            Direction.Axis axis = "X".equals(parts[3]) ? Direction.Axis.X : Direction.Axis.Z;
            return new PortalFrame(new BlockPos(Integer.parseInt(parts[0]),
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2])), axis);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static void encodeFrame(NpcProfile profile, PortalFrame frame) {
        sites(profile).put(FRAME, frame.base().getX() + "|" + frame.base().getY()
                + "|" + frame.base().getZ() + "|" + frame.axis().name());
    }

    private static void removeFrame(NpcProfile profile) {
        sites(profile).remove(FRAME);
        sites(profile).remove(IGNITION);
    }

    private static String state(NpcProfile profile) {
        return sites(profile).getOrDefault(STATE, "idle");
    }

    private static void setState(NpcProfile profile, String state) {
        sites(profile).put(STATE, state);
    }

    private static Map<String, String> sites(NpcProfile profile) {
        if (profile.structureSites == null) profile.structureSites = new java.util.LinkedHashMap<>();
        return profile.structureSites;
    }

    private static long readLong(NpcProfile profile, String key, long fallback) {
        try {
            return Long.parseLong(sites(profile).getOrDefault(key, Long.toString(fallback)));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static void writeLong(NpcProfile profile, String key, long value) {
        sites(profile).put(key, Long.toString(value));
    }

    private static void writePosition(NpcProfile profile, String key, BlockPos position) {
        if (profile == null || position == null) return;
        sites(profile).put(key, position.getX() + "|" + position.getY() + "|" + position.getZ());
    }

    private static BlockPos readPosition(NpcProfile profile, String key) {
        if (profile == null) return null;
        String[] parts = sites(profile).getOrDefault(key, "").split("\\|");
        if (parts.length != 3) return null;
        try {
            int x = Integer.parseInt(parts[0]);
            int y = Integer.parseInt(parts[1]);
            int z = Integer.parseInt(parts[2]);
            return NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER, x, z)
                    ? new BlockPos(x, y, z) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static boolean protectsPiglins(NpcProfile profile) {
        return profile != null && "exploring".equals(state(profile));
    }
}
