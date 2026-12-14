package dev.shuterok.smartplayers.data;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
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
    public long coins;
    public long lastSimTick;
    public long lastFoodTick;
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
    /** Per-task exponential backoff after repeated unreachable or failed objectives. */
    public Map<String, Long> taskCooldowns = new HashMap<>();
    public Map<String, Integer> taskFailures = new HashMap<>();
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
    /** Legacy/simple stack counts retained for save compatibility and cheap resource accounting. */
    public Map<String, Integer> inventory = new HashMap<>();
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

    public static final int MAX_INVENTORY_ITEMS = 64 * 36;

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
    public int addStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        int free = Math.max(0, MAX_INVENTORY_ITEMS - totalItems());
        int accepted = Math.min(free, stack.getCount());
        if (accepted <= 0) return 0;

        if (stack.isComponentsPatchEmpty() && !stack.isDamageableItem()) {
            int before = countItem(itemId);
            addItem(itemId, accepted);
            return Math.max(0, countItem(itemId) - before);
        }

        final String encoded = NpcStoredStack.encodeSingle(stack);
        if (encoded.isBlank()) return 0;

        if (richInventory == null) richInventory = new ArrayList<>();
        int maxStack = Math.max(1, stack.getMaxStackSize());
        int remaining = accepted;
        for (NpcStoredStack stored : richInventory) {
            if (stored == null || !itemId.equals(stored.itemId) || !encoded.equals(stored.stackData)
                    || stored.count >= maxStack) continue;
            int moved = Math.min(remaining, maxStack - stored.count);
            stored.count += moved;
            remaining -= moved;
            if (remaining == 0) break;
        }
        while (remaining > 0) {
            int moved = Math.min(remaining, maxStack);
            richInventory.add(new NpcStoredStack(itemId, moved, encoded));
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
        int free = Math.max(0, MAX_INVENTORY_ITEMS - totalItems());
        int richCount = 0;
        if (richInventory != null) {
            for (NpcStoredStack stored : richInventory) {
                if (stored != null && id.equals(stored.itemId)) richCount += Math.max(0, stored.count);
            }
        }
        Integer storedCount = inventory == null ? null : inventory.get(id);
        int simpleCurrent = Math.max(0, storedCount == null ? 0 : storedCount);
        int itemRoom = Math.max(0, MAX_INVENTORY_ITEMS - simpleCurrent - richCount);
        int accepted = Math.min(count, Math.min(free, itemRoom));
        if (accepted <= 0) return;
        if (inventory == null) inventory = new HashMap<>();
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
        return itemId.endsWith(":sweet_berries")
                || itemId.endsWith(":glow_berries")
                || itemId.endsWith(":bread")
                || itemId.endsWith(":baked_potato")
                || itemId.endsWith(":cooked_beef")
                || itemId.endsWith(":cooked_porkchop")
                || itemId.endsWith(":cooked_mutton")
                || itemId.endsWith(":cooked_chicken")
                || itemId.endsWith(":cooked_cod")
                || itemId.endsWith(":cooked_salmon")
                || itemId.endsWith(":apple")
                || itemId.endsWith(":carrot")
                || itemId.endsWith(":potato")
                || itemId.endsWith(":beetroot")
                || itemId.endsWith(":beef")
                || itemId.endsWith(":porkchop")
                || itemId.endsWith(":mutton")
                || itemId.endsWith(":chicken")
                || itemId.endsWith(":rabbit")
                || itemId.endsWith(":cod")
                || itemId.endsWith(":salmon")
                || itemId.endsWith(":melon_slice")
                || itemId.endsWith(":pumpkin_pie")
                || itemId.endsWith(":cookie")
                || itemId.endsWith(":rotten_flesh");
    }
}
