package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Owns physical equipment synchronization, restoration and durability.
 * Strategic crafting remains in the existing crafting subsystem; this service keeps
 * the persistent item representation and the entity's actual slots consistent.
 */
public final class NpcEquipmentService {
    private NpcEquipmentService() {
    }

    static void craftTools(NpcProfile profile) {
        NpcToolCrafting.craftBestTool(profile);
    }

    static void equipTool(SmartPlayerEntity npc, NpcProfile profile) {
        npc.setDropChance(EquipmentSlot.MAINHAND, 0.0F);
        ItemStack current = npc.getMainHandItem();
        if (profile.equippedTool == null || profile.equippedTool.isBlank()) {
            if (!current.isEmpty()) npc.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            return;
        }

        ItemStack tool = profile.equippedToolData != null && !profile.equippedToolData.isBlank()
                ? new NpcStoredStack(profile.equippedTool, 1, profile.equippedToolData)
                        .toItemStack(((ServerLevel) npc.level()).registryAccess())
                : createToolStack(profile.equippedTool);
        if (tool.isEmpty()) return;
        int maximum = tool.getMaxDamage();
        if (maximum > 0) tool.setDamageValue(Math.min(maximum - 1, profile.equippedToolDamage));
        boolean sameItem = !current.isEmpty()
                && BuiltInRegistries.ITEM.getKey(current.getItem()).toString().equals(profile.equippedTool);
        if (!sameItem || !ItemStack.matches(current, tool)) {
            npc.setItemSlot(EquipmentSlot.MAINHAND, tool);
        }
    }

    private static ItemStack createToolStack(String toolId) {
        return switch (toolId) {
            case "minecraft:wooden_pickaxe" -> new ItemStack(Items.WOODEN_PICKAXE);
            case "minecraft:stone_pickaxe" -> new ItemStack(Items.STONE_PICKAXE);
            case "minecraft:iron_pickaxe" -> new ItemStack(Items.IRON_PICKAXE);
            case "minecraft:diamond_pickaxe" -> new ItemStack(Items.DIAMOND_PICKAXE);
            case "minecraft:netherite_pickaxe" -> new ItemStack(Items.NETHERITE_PICKAXE);
            case "minecraft:wooden_hoe" -> new ItemStack(Items.WOODEN_HOE);
            case "minecraft:stone_hoe" -> new ItemStack(Items.STONE_HOE);
            case "minecraft:iron_hoe" -> new ItemStack(Items.IRON_HOE);
            case "minecraft:diamond_hoe" -> new ItemStack(Items.DIAMOND_HOE);
            case "minecraft:netherite_hoe" -> new ItemStack(Items.NETHERITE_HOE);
            case "minecraft:wooden_sword" -> new ItemStack(Items.WOODEN_SWORD);
            case "minecraft:stone_sword" -> new ItemStack(Items.STONE_SWORD);
            case "minecraft:iron_sword" -> new ItemStack(Items.IRON_SWORD);
            case "minecraft:diamond_sword" -> new ItemStack(Items.DIAMOND_SWORD);
            case "minecraft:netherite_sword" -> new ItemStack(Items.NETHERITE_SWORD);
            case "minecraft:wooden_axe" -> new ItemStack(Items.WOODEN_AXE);
            case "minecraft:stone_axe" -> new ItemStack(Items.STONE_AXE);
            case "minecraft:iron_axe" -> new ItemStack(Items.IRON_AXE);
            case "minecraft:diamond_axe" -> new ItemStack(Items.DIAMOND_AXE);
            case "minecraft:netherite_axe" -> new ItemStack(Items.NETHERITE_AXE);
            default -> ItemStack.EMPTY;
        };
    }

    public static void onAttackHit(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level)) return;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null || profile.equippedTool == null
                || !profile.equippedTool.endsWith("_sword")) return;
        damageTool(npc, profile);
        craftTools(profile);
        equipTool(npc, profile);
        data.changed();
    }

    public static void restoreEquipment(SmartPlayerEntity npc, NpcProfile profile) {
        if (npc == null || profile == null) return;
        equipTool(npc, profile);
        equipArmor(npc, profile);
        npc.setSmartPlayersEquipmentInitialized(true);
    }

    public static void onDamaged(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level)) return;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null) return;
        if (!npc.isSmartPlayersEquipmentInitialized()) {
            restoreEquipment(npc, profile);
            data.changed();
            return;
        }
        syncArmorSlot(npc, profile, EquipmentSlot.HEAD, "helmet");
        syncArmorSlot(npc, profile, EquipmentSlot.CHEST, "chestplate");
        syncArmorSlot(npc, profile, EquipmentSlot.LEGS, "leggings");
        syncArmorSlot(npc, profile, EquipmentSlot.FEET, "boots");
        data.changed();
    }

    private static void syncArmorSlot(SmartPlayerEntity npc, NpcProfile profile,
                                      EquipmentSlot slot, String profileSlot) {
        ItemStack stack = npc.getItemBySlot(slot);
        if (stack.isEmpty()) {
            NpcArmorCrafting.setItem(profile, profileSlot, "");
            NpcArmorCrafting.setDamage(profile, profileSlot, 0);
            NpcArmorCrafting.setData(profile, profileSlot, "");
            return;
        }
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        NpcArmorCrafting.setItem(profile, profileSlot, itemId);
        NpcArmorCrafting.setDamage(profile, profileSlot, stack.getDamageValue());
        NpcArmorCrafting.setData(profile, profileSlot, NpcStoredStack.encodeSingle(stack,
                ((ServerLevel) npc.level()).registryAccess()));
    }

    static void equipArmor(SmartPlayerEntity npc, NpcProfile profile) {
        equipArmorSlot(npc, profile, EquipmentSlot.HEAD, "helmet");
        equipArmorSlot(npc, profile, EquipmentSlot.CHEST, "chestplate");
        equipArmorSlot(npc, profile, EquipmentSlot.LEGS, "leggings");
        equipArmorSlot(npc, profile, EquipmentSlot.FEET, "boots");
    }

    private static void equipArmorSlot(SmartPlayerEntity npc, NpcProfile profile,
                                       EquipmentSlot slot, String profileSlot) {
        ItemStack current = npc.getItemBySlot(slot);
        String itemId = NpcArmorCrafting.item(profile, profileSlot);
        if (itemId == null || itemId.isBlank()) {
            if (!current.isEmpty()) npc.setItemSlot(slot, ItemStack.EMPTY);
            return;
        }
        ItemStack desired = NpcArmorCrafting.equippedStack(profile, profileSlot,
                ((ServerLevel) npc.level()).registryAccess());
        if (desired.isEmpty()) return;
        if (!ItemStack.matches(current, desired)) {
            npc.setItemSlot(slot, desired);
        }
    }

    private static void damageTool(SmartPlayerEntity npc, NpcProfile profile) {
        if (profile.equippedTool == null || profile.equippedTool.isBlank()) return;
        boolean broke = NpcToolCrafting.damageTool(profile);
        if (broke) {
            npc.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            return;
        }
        ItemStack held = npc.getMainHandItem();
        int maximum = held.getMaxDamage();
        if (maximum > 0) {
            held.setDamageValue(Math.min(maximum - 1, profile.equippedToolDamage));
            profile.equippedToolData = NpcStoredStack.encodeSingle(held,
                    ((ServerLevel) npc.level()).registryAccess());
        }
    }

}
