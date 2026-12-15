package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Persistent advancement-style milestones for NPCs.
 *
 * NPCs are entities rather than ServerPlayers, but their announcements use the same
 * vanilla translation key and chat formatting as normal player advancements.
 */
public final class NpcAchievements {
    private NpcAchievements() {
    }

    public static void tick(MinecraftServer server, SmartPlayersSavedData data) {
        boolean changed = false;
        for (NpcProfile profile : data.profiles.values()) {
            if (profile == null || !profile.alive) continue;
            for (Map.Entry<String, String> achievement : eligible(profile).entrySet()) {
                if (!profile.achievements.add(achievement.getKey())) continue;
                server.getPlayerList().broadcastSystemMessage(
                        announcement(profile, achievement.getKey()), false);
                changed = true;
            }
        }
        if (changed) data.changed();
    }

    /**
     * Builds the same localized chat sentence used by vanilla player advancements:
     * "Name has made the advancement [Title]".
     */
    static Component announcement(NpcProfile profile, String achievementId) {
        String titleKey = "advancements.smartplayers." + achievementId + ".title";
        Component bracketedTitle = Component.literal("[")
                .append(Component.translatable(titleKey))
                .append(Component.literal("]"))
                .withStyle(ChatFormatting.GREEN);
        String npcName = profile == null || profile.name == null || profile.name.isBlank()
                ? "NPC" : profile.name;
        return Component.translatable("chat.type.advancement.task",
                Component.literal(npcName), bracketedTitle).withStyle(ChatFormatting.GRAY);
    }

    /** Returns milestones currently earned from persistent NPC state. */
    public static Map<String, String> eligible(NpcProfile profile) {
        Map<String, String> result = new LinkedHashMap<>();
        if (profile == null) return result;

        // Getting Wood: the NPC must actually have collected a log/stem.
        if (profile.totalLogs() > 0) {
            result.put("getting_wood", "Getting Wood");
        }

        // Stone Age: cobblestone or stone equipment is evidence of reaching stone tier.
        if (profile.countItem("minecraft:cobblestone") > 0 || hasStoneEquipment(profile)) {
            result.put("stone_age", "Stone Age");
        }

        // Getting an Upgrade is specifically tied to a stone pickaxe, not any non-wood tool.
        if (hasItemOrEquippedTool(profile, "minecraft:stone_pickaxe")) {
            result.put("getting_an_upgrade", "Getting an Upgrade");
        }

        // Raw ore alone is not the vanilla hardware milestone; an ingot or iron gear is.
        if (profile.countItem("minecraft:iron_ingot") > 0 || hasIronEquipment(profile)) {
            result.put("acquire_hardware", "Acquire Hardware");
        }

        if (hasDiamondItemsOrEquipment(profile)) {
            result.put("diamonds", "Diamonds!");
        }

        // Suit Up is about iron armor, not any arbitrary piece of armor.
        if (hasIronArmor(profile)) {
            result.put("suit_up", "Suit Up");
        }

        if (profile.homeTier > 0 || profile.homeBuilt) {
            result.put("home", "A Place to Call Home");
        }

        // A Seedy Place is awarded after a crop was actually planted, not when a farm
        // building blueprint/site was merely completed.
        if (profile.hasPlantedCrop) {
            result.put("a_seedy_place", "A Seedy Place");
        }

        if (hasBuiltFacility(profile)) {
            result.put("settlement", "A Settlement Takes Shape");
        }

        if (profile.kills > 0) {
            result.put("first_hunt", "First Hunt");
        }
        return result;
    }

    private static boolean hasItemOrEquippedTool(NpcProfile profile, String itemId) {
        return profile.countItem(itemId) > 0 || itemId.equals(safe(profile.equippedTool));
    }

    private static boolean hasStoneEquipment(NpcProfile profile) {
        return safe(profile.equippedTool).contains("stone_")
                || safe(profile.helmet).contains("stone_")
                || safe(profile.chestplate).contains("stone_")
                || safe(profile.leggings).contains("stone_")
                || safe(profile.boots).contains("stone_");
    }

    private static boolean hasIronEquipment(NpcProfile profile) {
        return safe(profile.equippedTool).contains("iron_")
                || safe(profile.helmet).contains("iron_")
                || safe(profile.chestplate).contains("iron_")
                || safe(profile.leggings).contains("iron_")
                || safe(profile.boots).contains("iron_");
    }

    private static boolean hasDiamondItemsOrEquipment(NpcProfile profile) {
        return profile.countItem("minecraft:diamond") > 0
                || safe(profile.equippedTool).contains("diamond")
                || safe(profile.helmet).contains("diamond")
                || safe(profile.chestplate).contains("diamond")
                || safe(profile.leggings).contains("diamond")
                || safe(profile.boots).contains("diamond");
    }

    private static boolean hasIronArmor(NpcProfile profile) {
        return profile.countItem("minecraft:iron_helmet") > 0
                || profile.countItem("minecraft:iron_chestplate") > 0
                || profile.countItem("minecraft:iron_leggings") > 0
                || profile.countItem("minecraft:iron_boots") > 0
                || "minecraft:iron_helmet".equals(safe(profile.helmet))
                || "minecraft:iron_chestplate".equals(safe(profile.chestplate))
                || "minecraft:iron_leggings".equals(safe(profile.leggings))
                || "minecraft:iron_boots".equals(safe(profile.boots));
    }

    private static boolean hasBuiltFacility(NpcProfile profile) {
        return profile.structureSites != null
                && profile.structureSites.values().stream().anyMatch(value ->
                        value != null && value.startsWith("built|"));
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
