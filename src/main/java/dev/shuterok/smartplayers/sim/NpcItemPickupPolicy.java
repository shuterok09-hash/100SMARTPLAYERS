package dev.shuterok.smartplayers.sim;

/**
 * Priority policy for visible ground-item collection.
 * The live brain applies navigation and capacity checks separately.
 */
public final class NpcItemPickupPolicy {
    public static final int INVENTORY_CAPACITY = 36 * 64;

    private NpcItemPickupPolicy() {
    }

    public static int remainingCapacity(int currentItems) {
        return Math.max(0, INVENTORY_CAPACITY - Math.max(0, currentItems));
    }

    public static int score(String itemId, String profession, int hunger, int alreadyOwned) {
        if (itemId == null || itemId.isBlank()) return Integer.MIN_VALUE;
        String id = itemId.toLowerCase(java.util.Locale.ROOT);
        String job = profession == null ? "" : profession;

        if (id.contains("netherite") || id.contains("diamond") || id.contains("emerald")) return 110;
        if (id.endsWith("_ingot") || id.endsWith("_raw_iron") || id.endsWith("_raw_gold")
                || id.endsWith("_raw_copper")) return 82;
        if (isFood(id)) return hunger < 75 ? 105 : 48;
        if (id.endsWith("_pickaxe") || id.endsWith("_axe") || id.endsWith("_sword")
                || id.endsWith("_shovel") || id.endsWith("_hoe")
                || id.endsWith("_helmet") || id.endsWith("_chestplate")
                || id.endsWith("_leggings") || id.endsWith("_boots")) {
            return alreadyOwned == 0 ? 88 : 24;
        }
        if (id.endsWith("_wool")) return alreadyOwned < 12 ? 76 : 30;
        if (id.endsWith("_log") || id.endsWith("_stem") || id.endsWith("_hyphae")
                || id.endsWith("_planks")) return alreadyOwned < 32 ? 72 : 32;
        if (id.endsWith(":coal") || id.endsWith(":charcoal")) return alreadyOwned < 32 ? 68 : 28;
        if (id.endsWith(":wheat") || id.endsWith("_seeds") || id.endsWith(":carrot")
                || id.endsWith(":potato")) return "farmer".equals(job) ? 58 : 36;
        if (id.endsWith(":cobblestone") || id.endsWith(":stone") || id.endsWith(":bricks")) {
            return "miner".equals(job) || "builder".equals(job) ? 42 : 22;
        }
        // Low-demand clutter should not interrupt work or fill the NPC inventory.
        if (id.endsWith(":gravel") || id.endsWith(":kelp") || id.endsWith(":seagrass")
                || id.endsWith(":dirt") || id.endsWith(":sand")) return 5;
        return 18;
    }

    public static boolean shouldPickUp(String itemId, String profession, int hunger, int alreadyOwned) {
        return score(itemId, profession, hunger, alreadyOwned) >= 24;
    }

    private static boolean isFood(String id) {
        return id.endsWith(":bread") || id.endsWith(":apple") || id.endsWith(":carrot")
                || id.endsWith(":potato") || id.endsWith(":baked_potato")
                || id.endsWith(":cooked_beef") || id.endsWith(":cooked_porkchop")
                || id.endsWith(":cooked_chicken") || id.endsWith(":cooked_mutton")
                || id.endsWith(":cooked_rabbit") || id.endsWith(":cooked_cod")
                || id.endsWith(":cooked_salmon") || id.endsWith(":sweet_berries")
                || id.endsWith(":glow_berries") || id.endsWith(":beetroot");
    }
}
