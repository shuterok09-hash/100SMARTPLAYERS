package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Small, persistent advancement system for NPCs. NPCs are mobs rather than ServerPlayers,
 * so vanilla advancement criteria cannot be assigned to them; announcements deliberately
 * use the same chat wording players see for advancements.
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
                        Component.literal(profile.name + " has made the advancement ["
                                + achievement.getValue() + "]"), false);
                changed = true;
            }
        }
        if (changed) data.changed();
    }

    /** Returns milestones currently earned from persistent NPC state. */
    public static Map<String, String> eligible(NpcProfile profile) {
        Map<String, String> result = new LinkedHashMap<>();
        if (profile == null) return result;

        if (profile.totalLogs() > 0 || profile.homeTier > 0 || profile.homeBuilt) {
            result.put("getting_wood", "Getting Wood");
        }

        if (profile.countItem("minecraft:cobblestone") > 0
                || profile.homeTier >= 2 || hasStoneEquipment(profile)) {
            result.put("stone_age", "Stone Age");
        }

        if (hasNonWoodenTool(profile)) {
            result.put("getting_an_upgrade", "Getting an Upgrade");
        }

        if (profile.countItem("minecraft:raw_iron") > 0
                || profile.countItem("minecraft:iron_ingot") > 0
                || hasIronEquipment(profile)) {
            result.put("acquire_hardware", "Acquire Hardware");
        }

        if (hasDiamondItemsOrEquipment(profile)) {
            result.put("diamonds", "Diamonds!");
        }

        if (hasArmor(profile)) {
            result.put("suit_up", "Suit Up");
        }

        if (profile.homeTier > 0 || profile.homeBuilt) {
            result.put("home", "A Place to Call Home");
        }

        if (NpcSettlementBuilder.hasBuiltFacility(profile, "farmstead")) {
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

    private static boolean hasNonWoodenTool(NpcProfile profile) {
        String tool = safe(profile.equippedTool);
        return (tool.endsWith("_pickaxe") || tool.endsWith("_axe") || tool.endsWith("_sword")
                || tool.endsWith("_hoe")) && !tool.contains("wooden_");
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
        if (profile.inventory != null
                && profile.inventory.entrySet().stream().anyMatch(entry ->
                        entry.getValue() != null && entry.getValue() > 0
                                && entry.getKey() != null && entry.getKey().contains("diamond"))) return true;
        return safe(profile.equippedTool).contains("diamond")
                || safe(profile.helmet).contains("diamond")
                || safe(profile.chestplate).contains("diamond")
                || safe(profile.leggings).contains("diamond")
                || safe(profile.boots).contains("diamond");
    }

    private static boolean hasArmor(NpcProfile profile) {
        return !safe(profile.helmet).isBlank() || !safe(profile.chestplate).isBlank()
                || !safe(profile.leggings).isBlank() || !safe(profile.boots).isBlank();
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
