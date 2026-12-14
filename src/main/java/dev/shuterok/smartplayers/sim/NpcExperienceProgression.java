package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.util.RandomSource;

/** Persistent vanilla-style experience levels for NPC crafting and enchanting progression. */
public final class NpcExperienceProgression {
    private static final long MAX_EXPERIENCE = 1_000_000_000L;

    private NpcExperienceProgression() {
    }

    /** Total XP needed to reach a level, using the vanilla player progression curve. */
    public static long pointsForLevel(int level) {
        int safe = Math.max(0, level);
        if (safe <= 16) return (long) safe * safe + 6L * safe;
        if (safe <= 31) return (5L * safe * safe - 81L * safe + 720L) / 2L;
        return (9L * safe * safe - 325L * safe + 4_440L) / 2L;
    }

    public static int level(NpcProfile profile) {
        return profile == null ? 0 : levelForPoints(profile.experiencePoints);
    }

    public static int levelForPoints(long points) {
        long safe = Math.max(0L, points);
        int low = 0;
        int high = 1;
        while (high < 100_000 && pointsForLevel(high) <= safe) high *= 2;
        while (low + 1 < high) {
            int middle = low + (high - low) / 2;
            if (pointsForLevel(middle) <= safe) low = middle;
            else high = middle;
        }
        return low;
    }

    public static long progressWithinLevel(NpcProfile profile) {
        if (profile == null) return 0L;
        int level = level(profile);
        return Math.max(0L, profile.experiencePoints - pointsForLevel(level));
    }

    public static long grant(NpcProfile profile, int amount) {
        if (profile == null || amount <= 0) return 0L;
        long before = profile.experiencePoints;
        profile.experiencePoints = Math.min(MAX_EXPERIENCE,
                before > MAX_EXPERIENCE - amount ? MAX_EXPERIENCE : before + amount);
        return profile.experiencePoints - before;
    }

    /** Award ordinary ore XP without inventing XP for stone, dirt, logs or player-built blocks. */
    public static int grantForBlock(NpcProfile profile, String blockId, RandomSource random) {
        if (profile == null || blockId == null || random == null) return 0;
        String id = blockId.toLowerCase(java.util.Locale.ROOT);
        int amount;
        if (id.contains("diamond_ore") || id.contains("emerald_ore")) {
            amount = 3 + random.nextInt(5);
        } else if (id.contains("lapis_ore") || id.contains("redstone_ore")
                || id.contains("nether_quartz_ore")) {
            amount = 2 + random.nextInt(4);
        } else if (id.contains("coal_ore") || id.contains("copper_ore")
                || id.contains("iron_ore") || id.contains("gold_ore")
                || id.contains("nether_gold_ore")) {
            amount = 1 + random.nextInt(3);
        } else if (id.contains("ancient_debris")) {
            amount = 3 + random.nextInt(4);
        } else {
            return 0;
        }
        grant(profile, amount);
        return amount;
    }

    /** Award the same kind of bounded mining XP to an off-screen ore drop. */
    public static int grantForOreDrop(NpcProfile profile, String itemId, RandomSource random) {
        if (profile == null || itemId == null || random == null) return 0;
        String id = itemId.toLowerCase(java.util.Locale.ROOT);
        int amount;
        if (id.endsWith(":diamond") || id.endsWith(":emerald")) {
            amount = 3 + random.nextInt(5);
        } else if (id.endsWith(":lapis_lazuli") || id.endsWith(":redstone")
                || id.endsWith(":quartz") || id.endsWith(":netherite_scrap")) {
            amount = 2 + random.nextInt(4);
        } else if (id.endsWith(":coal") || id.endsWith(":raw_copper")
                || id.endsWith(":raw_iron") || id.endsWith(":raw_gold")) {
            amount = 1 + random.nextInt(3);
        } else {
            return 0;
        }
        grant(profile, amount);
        return amount;
    }

    /** Spend levels while preserving the same fractional progress toward the next level. */
    public static boolean spendLevels(NpcProfile profile, int levels) {
        if (profile == null || levels <= 0) return false;
        int currentLevel = level(profile);
        if (currentLevel < levels) return false;

        long currentFloor = pointsForLevel(currentLevel);
        long currentCeiling = pointsForLevel(currentLevel + 1);
        long oldBarWidth = Math.max(1L, currentCeiling - currentFloor);
        long oldProgress = Math.max(0L, Math.min(oldBarWidth,
                profile.experiencePoints - currentFloor));

        int nextLevel = currentLevel - levels;
        long nextFloor = pointsForLevel(nextLevel);
        long nextWidth = Math.max(1L, pointsForLevel(nextLevel + 1) - nextFloor);
        long nextProgress = oldProgress * nextWidth / oldBarWidth;
        profile.experiencePoints = Math.min(MAX_EXPERIENCE, nextFloor + nextProgress);
        return true;
    }
}
