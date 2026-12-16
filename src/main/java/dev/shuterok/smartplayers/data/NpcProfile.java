package dev.shuterok.smartplayers.data;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class NpcProfile {
    public String uuid;
    public String name;
    public int groupId = -1;
    public String clanId = "";
    /** Preferred activity style; never prevents the NPC from doing other survival tasks. */
    public String profession = "wanderer";
    /** Current seed-generated biome. Used only for virtual off-screen decisions; never forces chunk generation. */
    public String biomeId = "minecraft:plains";
    public String equippedTool = "";
    /** ItemStack codec payload for custom components on equipped tools; blank for crafted vanilla tools. */
    public String equippedToolData = "";
    /** Vanilla-like damage accumulated by the currently equipped NPC tool. */
    public int equippedToolDamage;
    public String helmet = "";
    public String chestplate = "";
    public String leggings = "";
    public String boots = "";
    /** Full component payloads for equipped armor; blank for legacy ID/damage-only armor. */
    public String helmetData = "";
    public String chestplateData = "";
    public String leggingsData = "";
    public String bootsData = "";
    public int helmetDamage;
    public int chestplateDamage;
    public int leggingsDamage;
    public int bootsDamage;
    public String commandMode = "autonomous";
    public String commandPlayerId = "";
    public int commandX;
    public int commandY;
    public int commandZ;
    public int commandRadius = 8;
    public int x;
    public int y;
    public int z;
    /** Server dimension in which the NPC's saved x/y/z coordinates exist. */
    public String dimensionId = "minecraft:overworld";
    /** Dimension holding the old-life death-drop queue. */
    public String deathDimensionId = "";
    /** Dimension containing the NPC's home and its persistent facilities. */
    public String homeDimensionId = "";
    public long coins;
    /** Current savings objective, e.g. starter_home, warehouse, smithy or nether_kit. */
    public String economicGoal = "survival_reserve";
    public long economicGoalTargetCoins;
    public long economicReserveCoins = 5L;
    public long economicPlanUpdatedTick;
    /** Persistent vanilla-style total experience points; levels are derived from this value. */
    public long experiencePoints;
    public long lastSimTick;
    public long lastFoodTick;
    /** Distinguishes a valid world tick zero from an uninitialized legacy hunger clock. */
    public boolean foodClockInitialized;
    public long lastPlantTick;
    public long lastFarmTick;
    public long lastFarmWorkTick;
    public long lastSeedGatherTick;
    public long lastStarvationTick = -1L;
    public long lastSocialTick;
    public int decisions;
    /** Current autonomous task; persisted so navigation does not oscillate between goals. */
    public String activeTask = "idle";
    public long activeTaskSince;
    public long activeTaskDeadline;
    public int taskSwitches;
    /** A multi-block tree harvest is one committed job, not a series of unrelated log tasks. */
    public boolean treeHarvestActive;
    public int treeHarvestRootX;
    public int treeHarvestRootY;
    public int treeHarvestRootZ;
    /** Dimension that owns the persisted tree-log queue; prevents coordinate reuse after dimension travel. */
    public String treeHarvestDimensionId = "";
    /** Last real progress tick; a stale queued tree must not monopolize the brain forever. */
    public long treeHarvestLastProgressTick;
    /** Remaining naturally connected tree-log positions, stored as BlockPos packed longs. */
    public List<Long> treeHarvestQueue = new ArrayList<>();
    /** Last live combat target and health snapshot for the combat-progress watchdog. */
    public String combatTargetId = "";
    public float combatTargetHealth = -1.0F;
    /** Last observed squared distance to the active hostile target; used to detect approach progress. */
    public double combatTargetDistanceSquared = -1.0D;
    public long combatLastProgressTick;
    /** Last off-screen hostile encounter check, persisted to avoid repeated rolls. */
    public long lastThreatTick;
    /** Per-task exponential backoff after repeated unreachable or failed objectives. */
    public Map<String, Long> taskCooldowns = new HashMap<>();
    public Map<String, Integer> taskFailures = new HashMap<>();
    /** Long-lived goal survives individual mining, smelting and crafting subtasks. */
    public String strategicGoal = "";
    public long strategicGoalSinceTick;
    /** Abstract furnace burn progress for off-screen material processing (one coal = 8 items). */
    public int virtualFurnaceSmeltItemsRemaining;
    /** Persisted scouting destination shared by live navigation and off-screen travel. */
    public String explorationTargetDimension = "";
    public int explorationTargetX;
    public int explorationTargetY;
    public int explorationTargetZ;
    public long explorationTargetExpiresAt;
    public long explorationNextScanTick;
    /** Recently visited 32x32 regions, keyed by dimension/region/biome to discourage loops. */
    public Map<String, Long> explorationVisitTicks = new HashMap<>();
    public int kills;
    public int deaths;
    public int respawnCount;
    public long respawnAtTick;
    public int deathX;
    public int deathY;
    public int deathZ;
    public boolean deathPositionSaved;
    public String deathClanId = "";
    public int health = 20;
    public int hunger = 100;
    public boolean alive = true;
    /** Old-life drops are detached from a respawned NPC and materialized only in a loaded chunk. */
    public boolean pendingDeathDrops;
    public Map<String, Integer> pendingDeathInventory = new HashMap<>();
    public String pendingDeathTool = "";
    public String pendingDeathToolData = "";
    public int pendingDeathToolDamage;
    public String pendingDeathHelmet = "";
    public String pendingDeathChestplate = "";
    public String pendingDeathLeggings = "";
    public String pendingDeathBoots = "";
    public String pendingDeathHelmetData = "";
    public String pendingDeathChestplateData = "";
    public String pendingDeathLeggingsData = "";
    public String pendingDeathBootsData = "";
    public int pendingDeathHelmetDamage;
    public int pendingDeathChestplateDamage;
    public int pendingDeathLeggingsDamage;
    public int pendingDeathBootsDamage;
    public boolean homeBuilt;
    /** 0 = no house, 1 = starter hut, 2 = timber cabin, 3 = stone cottage, 4 = manor. */
    public int homeTier;
    /** Saved wood palette (oak, spruce, birch, etc.) so later upgrades match the first house. */
    public String homeStyle = "";
    /** Saved stone palette: cobblestone, stone_bricks or deepslate_bricks. */
    public String homeStoneStyle = "";
    /** Biome-selected architectural blueprint; persisted so upgrades keep the same silhouette. */
    public String homeArchitecture = "";
    /** Architecture snapshot for the current resumable block-by-block build. */
    public String constructionArchitecture = "";
    /** True after the home contains its bed, storage, crafting station, furnace and light. */
    public boolean homeFurnished;
    /** Wear on the NPC's inventory-held shears; the shears item itself remains in inventory. */
    public int shearsDamage;
    /** Rate-limit failed live build-site searches. */
    public long nextHomeBuildAttempt;
    /** A paid-for virtual house plan awaiting safe placement in a naturally loaded chunk. */
    public boolean virtualHomePending;
    public int homeX;
    public int homeY;
    public int homeZ;
    public String lastAction = "spawned";
    public String deathCause = "";
    /** Persisted live/virtual settlement buildings: pending|x|y|z or built|x|y|z. */
    public Map<String, String> structureSites = new HashMap<>();
    /** Active block-by-block construction; phase and cursor survive restarts. */
    public String constructionType = "";
    public String constructionId = "";
    public int constructionX;
    public int constructionY;
    public int constructionZ;
    public int constructionTier;
    public String constructionWoodStyle = "";
    public String constructionStoneStyle = "";
    public boolean constructionUseGlass;
    public String constructionPhase = "";
    public int constructionProgress;
    /** Natural blocks removed while clearing a construction site (separate from blueprint cursor). */
    public int constructionClearingProgress;
    /** Legacy/simple stack counts retained for save compatibility and cheap resource accounting. */
    public Map<String, Integer> inventory = new HashMap<>();
    /** Saved goods in a personal warehouse when its chunk is unloaded. */
    public Map<String, Integer> storageInventory = new HashMap<>();
    /** Full ItemStack payloads for damageable, named, enchanted or otherwise component-bearing items. */
    public List<NpcStoredStack> richInventory = new ArrayList<>();
    /** Old-life component-bearing stacks are detached until they can be dropped in a loaded chunk. */
    public List<NpcStoredStack> pendingDeathInventoryStacks = new ArrayList<>();
    /** Advancement-style milestones already announced in chat; persisted per NPC. */
    public Set<String> achievements = new LinkedHashSet<>();

    public NpcProfile() {
    }

    public NpcProfile(String uuid, String name, int groupId, int x, int y, int z) {
        this.uuid = uuid;
        this.name = name;
        this.groupId = groupId;
        this.x = x;
        this.y = y;
        this.z = z;
        this.coins = 0L;
        this.health = 20;
        this.hunger = 100;
    }

    public static final int INVENTORY_SLOTS = 36;
    public static final int MAX_INVENTORY_ITEMS = 64 * INVENTORY_SLOTS;

    /** Vanilla max-stack rules for the ID-only records used by old saves and recipes. */
    public static int stackLimitForItemId(String itemId) {
        if (itemId == null) return 64;
        String path = itemId.substring(itemId.indexOf(':') + 1).toLowerCase(java.util.Locale.ROOT);
        if (path.endsWith("_pickaxe") || path.endsWith("_axe") || path.endsWith("_sword")
                || path.endsWith("_shovel") || path.endsWith("_hoe")
                || path.endsWith("_helmet") || path.endsWith("_chestplate")
                || path.endsWith("_leggings") || path.endsWith("_boots")
                || path.equals("bow") || path.equals("crossbow") || path.equals("trident")
                || path.equals("shield") || path.equals("shears") || path.equals("fishing_rod")
                || path.equals("flint_and_steel") || path.equals("carrot_on_a_stick")
                || path.equals("warped_fungus_on_a_stick") || path.equals("elytra")
                || path.equals("mace") || path.equals("brush")
                || path.equals("enchanted_book")
                || path.equals("beetroot_soup") || path.equals("mushroom_stew")
                || path.equals("rabbit_stew") || path.equals("suspicious_stew")
                || path.endsWith("_boat")
                || path.endsWith("_chest_boat") || path.endsWith("_minecart")
                || path.equals("bucket") || path.equals("water_bucket")
                || path.equals("lava_bucket") || path.equals("powder_snow_bucket")
                || path.endsWith("_music_disc") || path.equals("totem_of_undying")) return 1;
        if (path.equals("ender_pearl") || path.equals("egg") || path.equals("snowball")
                || path.equals("honey_bottle") || path.endsWith("_potion")
                || path.endsWith("_banner") || path.endsWith("_sign")
                || path.endsWith("_hanging_sign") || path.equals("armor_stand")) return 16;
        return 64;
    }

    public int usedInventorySlots() {
        long slots = 0L;
        if (inventory != null) {
            for (Map.Entry<String, Integer> entry : inventory.entrySet()) {
                int count = entry.getValue() == null ? 0 : Math.max(0, entry.getValue());
                if (count <= 0) continue;
                int limit = stackLimitForItemId(entry.getKey());
                slots += (count + (long) limit - 1L) / limit;
            }
        }
        if (richInventory != null) {
            for (NpcStoredStack stack : richInventory) {
                if (stack == null || stack.count <= 0) continue;
                int limit = Math.max(1, Math.min(64, stack.maxStackSize));
                slots += (stack.count + (long) limit - 1L) / limit;
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, slots);
    }

    public boolean hasFreeInventorySlot() {
        return usedInventorySlots() < INVENTORY_SLOTS;
    }

    public boolean hasInventorySpace() {
        if (hasFreeInventorySlot()) return true;
        if (inventory != null) {
            for (Map.Entry<String, Integer> entry : inventory.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0) continue;
                int limit = stackLimitForItemId(entry.getKey());
                if (entry.getValue() % limit != 0) return true;
            }
        }
        if (richInventory != null) {
            for (NpcStoredStack stack : richInventory) {
                if (stack != null && stack.count > 0 && stack.count % Math.max(1, stack.maxStackSize) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    public int inventoryRoomForItem(String itemId) {
        if (itemId == null || itemId.isBlank()) return 0;
        int limit = stackLimitForItemId(itemId);
        Integer countValue = inventory == null ? null : inventory.get(itemId);
        int current = countValue == null ? 0 : Math.max(0, countValue);
        int existingRoom = current % limit == 0 ? 0 : limit - current % limit;
        long free = Math.max(0, INVENTORY_SLOTS - usedInventorySlots()) * (long) limit;
        long itemLimit = Math.max(0, MAX_INVENTORY_ITEMS - totalItems());
        return (int) Math.min(Integer.MAX_VALUE, Math.min(itemLimit, existingRoom + free));
    }

    public boolean canAddItem(String itemId, int count) {
        return count > 0 && inventoryRoomForItem(itemId) >= count;
    }

    /**
     * Checks a multi-item harvest against the shared inventory once. Calling canAddItem
     * separately for each output can double-count the same last free slot.
     */
    public boolean canAddItems(Map<String, Integer> requestedItems) {
        if (requestedItems == null || requestedItems.isEmpty()) return true;
        long requestedTotal = 0L;
        long additionalSlots = 0L;
        for (Map.Entry<String, Integer> entry : requestedItems.entrySet()) {
            String itemId = entry.getKey();
            int requested = entry.getValue() == null ? 0 : entry.getValue();
            if (requested <= 0) continue;
            if (itemId == null || itemId.isBlank()) return false;
            requestedTotal += requested;

            int limit = stackLimitForItemId(itemId);
            Integer storedCount = inventory == null ? null : inventory.get(itemId);
            int current = storedCount == null ? 0 : Math.max(0, storedCount);
            int existingPartialRoom = current % limit == 0 ? 0 : limit - current % limit;
            int remaining = Math.max(0, requested - existingPartialRoom);
            additionalSlots += (remaining + (long) limit - 1L) / limit;
        }
        return totalItems() + requestedTotal <= MAX_INVENTORY_ITEMS
                && usedInventorySlots() + additionalSlots <= INVENTORY_SLOTS;
    }

    public boolean canAddStack(ItemStack stack) {
        return canAddStack(stack, null);
    }

    /** Capacity check for registry-backed data components such as vanilla enchantments. */
    public boolean canAddStack(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) return false;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (stack.isComponentsPatchEmpty() && !stack.isDamageableItem()) {
            return inventoryRoomForItem(itemId) > 0;
        }
        String encoded = NpcStoredStack.encodeSingle(stack, registries);
        if (encoded.isBlank()) return false;
        int limit = Math.max(1, stack.getMaxStackSize());
        long room = Math.max(0, INVENTORY_SLOTS - usedInventorySlots()) * (long) limit;
        if (richInventory != null) {
            for (NpcStoredStack stored : richInventory) {
                if (stored != null && itemId.equals(stored.itemId) && encoded.equals(stored.stackData)) {
                    room += Math.max(0, Math.min(limit, stored.maxStackSize) - stored.count);
                }
            }
        }
        return room > 0L && totalItems() < MAX_INVENTORY_ITEMS;
    }

    /** All item identifiers in both the legacy count map and component-preserving stacks. */
    public Set<String> itemIds() {
        Set<String> result = new LinkedHashSet<>();
        if (inventory != null) {
            inventory.forEach((id, count) -> {
                if (id != null && !id.isBlank() && count != null && count > 0) result.add(id);
            });
        }
        if (richInventory != null) {
            for (NpcStoredStack stack : richInventory) {
                if (stack != null && stack.isValid()) result.add(stack.itemId);
            }
        }
        return result;
    }

    public int countItem(String id) {
        if (id == null) return 0;
        Integer simpleCount = inventory == null ? null : inventory.get(id);
        long total = Math.max(0, simpleCount == null ? 0 : simpleCount);
        if (richInventory != null) {
            for (NpcStoredStack stack : richInventory) {
                if (stack != null && id.equals(stack.itemId)) total += Math.max(0, stack.count);
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    public int totalItems() {
        long total = inventory == null ? 0L : inventory.values().stream()
                .filter(java.util.Objects::nonNull).mapToLong(value -> Math.max(0, value)).sum();
        if (richInventory != null) {
            total += richInventory.stream().filter(java.util.Objects::nonNull)
                    .mapToLong(stack -> Math.max(0, stack.count)).sum();
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /** Adds plain resources as counts, but stores full serialized ItemStacks when components matter. */
    /** Adds a real ItemStack, preserving its full component/damage state and vanilla stack limit. */
    public int addStack(ItemStack stack) {
        return addStack(stack, null);
    }

    /** Stores a full ItemStack using the live registry provider when component values need it. */
    public int addStack(ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) return 0;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        int maxStack = Math.max(1, Math.min(64, stack.getMaxStackSize()));

        if (stack.isComponentsPatchEmpty() && !stack.isDamageableItem()) {
            int before = countItem(itemId);
            addItem(itemId, stack.getCount());
            return Math.max(0, countItem(itemId) - before);
        }

        final String encoded = NpcStoredStack.encodeSingle(stack, registries);
        if (encoded.isBlank()) return 0;
        if (richInventory == null) richInventory = new ArrayList<>();

        long room = Math.max(0, INVENTORY_SLOTS - usedInventorySlots()) * (long) maxStack;
        for (NpcStoredStack stored : richInventory) {
            if (stored != null && itemId.equals(stored.itemId) && encoded.equals(stored.stackData)) {
                room += Math.max(0, Math.min(maxStack, stored.maxStackSize) - stored.count);
            }
        }
        int accepted = (int) Math.min(stack.getCount(),
                Math.min(room, Math.max(0, MAX_INVENTORY_ITEMS - totalItems())));
        if (accepted <= 0) return 0;

        int remaining = accepted;
        for (NpcStoredStack stored : richInventory) {
            if (stored == null || !itemId.equals(stored.itemId) || !encoded.equals(stored.stackData)
                    || stored.count >= maxStack) continue;
            int moved = Math.min(remaining, maxStack - stored.count);
            stored.count += moved;
            stored.maxStackSize = maxStack;
            remaining -= moved;
            if (remaining == 0) break;
        }
        while (remaining > 0) {
            int moved = Math.min(remaining, maxStack);
            NpcStoredStack stored = new NpcStoredStack(itemId, moved, encoded);
            stored.maxStackSize = maxStack;
            richInventory.add(stored);
            remaining -= moved;
        }
        return accepted;
    }

    /** Returns decoded copies without exposing mutable save records. */
    public List<ItemStack> richItemStacks() {
        List<ItemStack> result = new ArrayList<>();
        if (richInventory == null) return result;
        for (NpcStoredStack stored : richInventory) {
            if (stored == null) continue;
            ItemStack stack = stored.toItemStack();
            if (!stack.isEmpty()) result.add(stack);
        }
        return result;
    }

    public void addItem(String id, int count) {
        if (id == null || id.isBlank() || count <= 0) return;
        int accepted = Math.min(count, inventoryRoomForItem(id));
        if (accepted <= 0) return;
        if (inventory == null) inventory = new HashMap<>();
        Integer storedCount = inventory.get(id);
        int simpleCurrent = storedCount == null ? 0 : Math.max(0, storedCount);
        inventory.put(id, simpleCurrent + accepted);
    }

    public boolean takeItem(String id, int count) {
        if (id == null || count <= 0 || countItem(id) < count) return false;
        int remaining = count;
        Integer storedCount = inventory == null ? null : inventory.get(id);
        int simpleCurrent = Math.max(0, storedCount == null ? 0 : storedCount);
        int simpleTake = Math.min(simpleCurrent, remaining);
        if (simpleTake > 0) {
            int next = simpleCurrent - simpleTake;
            if (next == 0) inventory.remove(id);
            else inventory.put(id, next);
            remaining -= simpleTake;
        }
        if (remaining > 0 && richInventory != null) {
            for (int index = richInventory.size() - 1; index >= 0 && remaining > 0; index--) {
                NpcStoredStack stored = richInventory.get(index);
                if (stored == null || !id.equals(stored.itemId)) continue;
                int taken = Math.min(remaining, stored.count);
                stored.count -= taken;
                remaining -= taken;
                if (stored.count <= 0) richInventory.remove(index);
            }
        }
        return remaining == 0;
    }

    public int totalLogs() {
        long total = inventory == null ? 0L : inventory.entrySet().stream()
                .filter(entry -> entry.getKey() != null
                        && (entry.getKey().endsWith("_log") || entry.getKey().endsWith("_stem")
                        || entry.getKey().endsWith("_hyphae")))
                .mapToLong(entry -> entry.getValue() == null ? 0 : Math.max(0, entry.getValue()))
                .sum();
        if (richInventory != null) {
            total += richInventory.stream().filter(stack -> stack != null && stack.itemId != null
                    && (stack.itemId.endsWith("_log") || stack.itemId.endsWith("_stem")
                    || stack.itemId.endsWith("_hyphae")))
                    .mapToLong(stack -> Math.max(0, stack.count)).sum();
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    public List<String> foodItemIds() {
        Set<String> result = new LinkedHashSet<>();
        if (inventory != null) {
            for (String id : inventory.keySet()) {
                if (isFood(id)) result.add(id);
            }
        }
        if (richInventory != null) {
            for (NpcStoredStack stack : richInventory) {
                if (stack != null && isFood(stack.itemId)) result.add(stack.itemId);
            }
        }
        return new ArrayList<>(result);
    }

    public int totalFood() {
        long total = inventory == null ? 0L : inventory.entrySet().stream()
                .filter(entry -> isFood(entry.getKey()))
                .mapToLong(entry -> entry.getValue() == null ? 0 : Math.max(0, entry.getValue()))
                .sum();
        if (richInventory != null) {
            total += richInventory.stream().filter(stack -> stack != null && isFood(stack.itemId))
                    .mapToLong(stack -> Math.max(0, stack.count)).sum();
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /**
     * Applies starvation damage based on elapsed game ticks, independent of NPC update phase.
     * Returns the number of damage points to apply; callers use the same value for live and
     * off-screen NPCs so chunk loading does not change survival rules.
     */
    public int advanceStarvation(long now, long intervalTicks, int maximumDamage) {
        if (hunger > 0) {
            lastStarvationTick = -1L;
            return 0;
        }
        if (intervalTicks <= 0L || maximumDamage <= 0) return 0;
        if (lastStarvationTick < 0L || now < lastStarvationTick) {
            lastStarvationTick = now;
            return 0;
        }

        long elapsedIntervals = (now - lastStarvationTick) / intervalTicks;
        if (elapsedIntervals <= 0L) return 0;
        int damage = (int) Math.min(elapsedIntervals, maximumDamage);
        lastStarvationTick += (long) damage * intervalTicks;
        return damage;
    }

    public boolean craftBreadFromWheat() {
        if (!takeItem("minecraft:wheat", 3)) return false;
        addItem("minecraft:bread", 1);
        return true;
    }

    public static boolean isProfession(String value) {
        return "lumberjack".equals(value) || "miner".equals(value) || "farmer".equals(value)
                || "hunter".equals(value) || "builder".equals(value) || "trader".equals(value);
    }

    public static boolean isFood(String itemId) {
        if (itemId == null) return false;
        return itemId.endsWith(":apple")
                || itemId.endsWith(":baked_potato")
                || itemId.endsWith(":beetroot")
                || itemId.endsWith(":beetroot_soup")
                || itemId.endsWith(":bread")
                || itemId.endsWith(":carrot")
                || itemId.endsWith(":chorus_fruit")
                || itemId.endsWith(":cooked_beef")
                || itemId.endsWith(":cooked_chicken")
                || itemId.endsWith(":cooked_cod")
                || itemId.endsWith(":cooked_mutton")
                || itemId.endsWith(":cooked_porkchop")
                || itemId.endsWith(":cooked_rabbit")
                || itemId.endsWith(":cooked_salmon")
                || itemId.endsWith(":cookie")
                || itemId.endsWith(":dried_kelp")
                || itemId.endsWith(":glow_berries")
                || itemId.endsWith(":golden_apple")
                || itemId.endsWith(":enchanted_golden_apple")
                || itemId.endsWith(":golden_carrot")
                || itemId.endsWith(":honey_bottle")
                || itemId.endsWith(":melon_slice")
                || itemId.endsWith(":mushroom_stew")
                || itemId.endsWith(":rabbit_stew")
                || itemId.endsWith(":pumpkin_pie")
                || itemId.endsWith(":poisonous_potato")
                || itemId.endsWith(":pufferfish")
                || itemId.endsWith(":rotten_flesh")
                || itemId.endsWith(":salmon")
                || itemId.endsWith(":cod")
                || itemId.endsWith(":tropical_fish")
                || itemId.endsWith(":beef")
                || itemId.endsWith(":chicken")
                || itemId.endsWith(":mutton")
                || itemId.endsWith(":porkchop")
                || itemId.endsWith(":rabbit")
                || itemId.endsWith(":spider_eye")
                || itemId.endsWith(":suspicious_stew")
                || itemId.endsWith(":sweet_berries")
                || itemId.endsWith(":glow_berries");
    }
}
