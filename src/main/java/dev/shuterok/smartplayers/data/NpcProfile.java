package dev.shuterok.smartplayers.data;

import java.util.HashMap;
import java.util.LinkedHashSet;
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
    public Map<String, Integer> inventory = new HashMap<>();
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

    public int countItem(String id) {
        return inventory.getOrDefault(id, 0);
    }

    public int totalItems() {
        long total = inventory.values().stream().mapToLong(value -> Math.max(0, value)).sum();
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    public void addItem(String id, int count) {
        if (id == null || id.isBlank() || count <= 0) return;
        long current = Math.max(0, countItem(id));
        inventory.put(id, (int) Math.min(64L * 36L, current + (long) count));
    }

    public boolean takeItem(String id, int count) {
        int current = countItem(id);
        if (count <= 0 || current < count) return false;
        int next = current - count;
        if (next == 0) inventory.remove(id);
        else inventory.put(id, next);
        return true;
    }

    public int totalLogs() {
        return inventory.entrySet().stream()
                .filter(entry -> entry.getKey().endsWith("_log") || entry.getKey().endsWith("_stem")
                        || entry.getKey().endsWith("_hyphae"))
                .mapToInt(Map.Entry::getValue)
                .sum();
    }

    public int totalFood() {
        return inventory.entrySet().stream()
                .filter(entry -> isFood(entry.getKey()))
                .mapToInt(Map.Entry::getValue)
                .sum();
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
