package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcToolCraftingTest {
    @Test
    void richInventoryResourcesAreVisibleToToolAndHomeCrafting() {
        NpcProfile builder = new NpcProfile("rich-logs", "Builder", -1, 0, 64, 0);
        builder.homeBuilt = true;
        builder.homeTier = 1;
        builder.richInventory.add(new dev.shuterok.smartplayers.data.NpcStoredStack(
                "minecraft:oak_log", 2, "", 0));

        assertEquals(2, builder.totalLogs());
        assertTrue(builder.itemIds().contains("minecraft:oak_log"));
        assertTrue(NpcToolCrafting.preparePlanksForHome(builder, 4));
        assertEquals(1, builder.countItem("minecraft:oak_log"));
        assertEquals(4, builder.countItem("minecraft:oak_planks"));
        assertEquals(1, builder.richInventory.size());
    }

    @Test
    void minerCanReplaceAHighTierToolThatDoesNotMatchItsProfession() {
        NpcProfile miner = new NpcProfile("miner-role", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:diamond_axe";
        miner.addItem("minecraft:diamond", 3);
        miner.addItem("minecraft:stick", 2);

        assertTrue(NpcToolCrafting.craftBestTool(miner));
        assertEquals("minecraft:diamond_pickaxe", miner.equippedTool);
        assertEquals(1, miner.countItem("minecraft:diamond_axe"));
    }

    @Test
    void minerTemporarilyCraftsACombatSwordAndRestoresItsPickaxeAfterCombat() {
        NpcProfile miner = new NpcProfile("miner-combat", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:iron_pickaxe";
        miner.equippedToolDamage = 23;
        miner.addItem("minecraft:iron_ingot", 2);
        miner.addItem("minecraft:stick", 1);

        assertTrue(NpcToolCrafting.prepareCombatWeapon(miner));
        assertEquals("minecraft:iron_sword", miner.equippedTool);
        assertEquals(1, miner.countItem("minecraft:iron_pickaxe"));
        assertTrue(miner.richInventory.stream().anyMatch(stack ->
                "minecraft:iron_pickaxe".equals(stack.itemId) && stack.damage == 23));

        assertTrue(NpcToolCrafting.craftBestTool(miner),
                "the miner must restore its profession pickaxe once combat is over");
        assertEquals("minecraft:iron_pickaxe", miner.equippedTool);
        assertEquals(1, miner.countItem("minecraft:iron_sword"));
    }

    @Test
    void combatLoadoutPrefersACollectedPersonalSwordOverAWorkTool() {
        NpcProfile builder = new NpcProfile("builder-combat", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.equippedTool = "minecraft:diamond_axe";
        builder.equippedToolDamage = 41;
        builder.addItem("minecraft:diamond_sword", 1);

        assertTrue(NpcToolCrafting.prepareCombatWeapon(builder));
        assertEquals("minecraft:diamond_sword", builder.equippedTool);
        assertTrue(builder.richInventory.stream().anyMatch(stack ->
                "minecraft:diamond_axe".equals(stack.itemId) && stack.damage == 41));
        assertEquals(0, builder.countItem("minecraft:diamond_sword"));
    }

    @Test
    void fullInventoryDoesNotConsumeMaterialsForAnUnequippableUpgrade() {
        NpcProfile miner = new NpcProfile("miner-full", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:wooden_pickaxe";
        miner.addItem("minecraft:oak_log", 34 * 64);
        miner.addItem("minecraft:cobblestone", 3);
        miner.addItem("minecraft:stick", 2);

        assertEquals(NpcProfile.INVENTORY_SLOTS, miner.usedInventorySlots());
        assertFalse(NpcToolCrafting.craftBestTool(miner));
        assertEquals(3, miner.countItem("minecraft:cobblestone"));
        assertEquals(2, miner.countItem("minecraft:stick"));
        assertEquals("minecraft:wooden_pickaxe", miner.equippedTool);
    }

    @Test
    void minerCraftsDiamondPickaxeOnlyWhenItHasIngredients() {
        NpcProfile miner = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.addItem("minecraft:diamond", 3);
        miner.addItem("minecraft:stick", 2);

        assertTrue(NpcToolCrafting.craftBestTool(miner));
        assertEquals("minecraft:diamond_pickaxe", miner.equippedTool);
        assertEquals(0, miner.equippedToolDamage);
        assertEquals(0, miner.countItem("minecraft:diamond"));
        assertEquals(0, miner.countItem("minecraft:stick"));
    }

    @Test
    void lumberjackConvertsItsOwnLogsIntoPlanksAndSticksForAxe() {
        NpcProfile lumberjack = new NpcProfile("lumberjack", "Lumberjack", -1, 0, 64, 0);
        lumberjack.profession = "lumberjack";
        lumberjack.homeBuilt = true;
        lumberjack.homeTier = NpcHouseBuilder.MAX_TIER;
        lumberjack.structureSites.put("sawmill", "built|20|64|20");
        lumberjack.structureSites.put("warehouse", "built|30|64|20");
        lumberjack.structureSites.put("smithy", "built|40|64|20");
        lumberjack.addItem("minecraft:birch_log", 2);

        assertTrue(NpcToolCrafting.craftBestTool(lumberjack));
        assertEquals("minecraft:wooden_axe", lumberjack.equippedTool);
        assertEquals(0, lumberjack.countItem("minecraft:birch_log"));
        assertEquals(3, lumberjack.countItem("minecraft:birch_planks"));
        assertEquals(2, lumberjack.countItem("minecraft:stick"));
    }

    @Test
    void toolsUpgradeOnlyWhenHigherTierIngredientsAreAvailable() {
        NpcProfile miner = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:wooden_pickaxe";
        miner.addItem("minecraft:cobblestone", 3);
        miner.addItem("minecraft:stick", 2);

        assertTrue(NpcToolCrafting.craftBestTool(miner));
        assertEquals("minecraft:stone_pickaxe", miner.equippedTool);
        assertEquals(1, miner.countItem("minecraft:wooden_pickaxe"));
        assertEquals(1, miner.richInventory.size());

        miner.addItem("minecraft:iron_ingot", 3);
        miner.addItem("minecraft:stick", 2);
        assertTrue(NpcToolCrafting.craftBestTool(miner));
        assertEquals("minecraft:iron_pickaxe", miner.equippedTool);
        assertEquals(1, miner.countItem("minecraft:stone_pickaxe"));
        assertEquals(2, miner.richInventory.size());
    }

    @Test
    void toolWearPersistsUntilItBreaks() {
        NpcProfile hunter = new NpcProfile("hunter", "Hunter", -1, 0, 64, 0);
        hunter.profession = "hunter";
        hunter.equippedTool = "minecraft:wooden_sword";

        for (int i = 0; i < 58; i++) {
            assertFalse(NpcToolCrafting.damageTool(hunter));
        }
        assertEquals(58, hunter.equippedToolDamage);
        assertTrue(NpcToolCrafting.damageTool(hunter));
        assertEquals("", hunter.equippedTool);
        assertEquals(0, hunter.equippedToolDamage);
    }

    @Test
    void diamondToolOnlyUpgradesAtARealSmithingTable() {
        NpcProfile miner = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:diamond_pickaxe";
        miner.equippedToolDamage = 781;
        miner.addItem("minecraft:netherite_ingot", 1);

        assertFalse(NpcToolCrafting.craftBestTool(miner),
                "inventory materials alone must not bypass the real smithing-table task");
        assertEquals("minecraft:diamond_pickaxe", miner.equippedTool);
        assertEquals(781, miner.equippedToolDamage);
        assertEquals(1, miner.countItem("minecraft:netherite_ingot"));
    }

    @Test
    void netheriteUpgradeDoesNotStripExistingToolComponents() {
        NpcProfile miner = new NpcProfile("miner-rich-tool", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:diamond_pickaxe";
        miner.equippedToolDamage = 74;
        miner.equippedToolData = "component-payload";
        miner.addItem("minecraft:netherite_ingot", 1);

        assertFalse(NpcToolCrafting.craftBestTool(miner));
        assertEquals("minecraft:diamond_pickaxe", miner.equippedTool);
        assertEquals(74, miner.equippedToolDamage);
        assertEquals("component-payload", miner.equippedToolData);
        assertEquals(1, miner.countItem("minecraft:netherite_ingot"));
    }

    @Test
    void firstToolDoesNotConsumeTheFourteenLogsReservedForStarterHome() {
        NpcProfile lumberjack = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        lumberjack.profession = "lumberjack";
        lumberjack.addItem("minecraft:oak_log", 14);

        assertFalse(NpcToolCrafting.craftBestTool(lumberjack));
        assertEquals(14, lumberjack.totalLogs());

        lumberjack.addItem("minecraft:oak_log", 2);
        assertTrue(NpcToolCrafting.craftBestTool(lumberjack));
        assertEquals(14, lumberjack.totalLogs());
        assertEquals("minecraft:wooden_axe", lumberjack.equippedTool);
    }

    @Test
    void shearsAreCraftedOnlyFromTwoStoredIronIngots() {
        NpcProfile hunter = new NpcProfile("shearer", "Shearer", -1, 0, 64, 0);
        hunter.addItem("minecraft:iron_ingot", 1);
        assertFalse(NpcToolCrafting.ensureShears(hunter));
        assertEquals(1, hunter.countItem("minecraft:iron_ingot"));
        assertEquals(0, hunter.countItem("minecraft:shears"));

        hunter.addItem("minecraft:iron_ingot", 1);
        assertTrue(NpcToolCrafting.ensureShears(hunter));
        assertEquals(1, hunter.countItem("minecraft:shears"));
        assertEquals(0, hunter.countItem("minecraft:iron_ingot"));
        assertEquals(0, hunter.shearsDamage);
    }

    @Test
    void homeFurnishingCanConvertItsCommittedLogsIntoPlanks() {
        NpcProfile builder = new NpcProfile("home-planks", "Builder", -1, 0, 64, 0);
        builder.homeBuilt = true;
        builder.homeTier = 1;
        builder.addItem("minecraft:oak_log", 1);

        assertTrue(NpcToolCrafting.preparePlanksForHome(builder, 3));
        assertEquals(0, builder.totalLogs());
        assertEquals(4, builder.countItem("minecraft:oak_planks"));
    }

    @Test
    void noFreeToolIsCreatedWithoutMaterials() {
        NpcProfile miner = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";

        assertFalse(NpcToolCrafting.craftBestTool(miner));
        assertEquals("", miner.equippedTool);
    }
    @Test
    void toolCraftingPreservesTheNextProfessionBuildingAfterTheHomeIsComplete() {
        NpcProfile farmer = new NpcProfile("farmer-tools", "Farmer", -1, 0, 64, 0);
        farmer.profession = "farmer";
        farmer.homeBuilt = true;
        farmer.homeTier = NpcHouseBuilder.MAX_TIER;
        farmer.addItem("minecraft:oak_log", 12);
        assertFalse(NpcToolCrafting.craftBestTool(farmer),
                "the farmstead timber budget must not become tool planks");
        assertEquals(12, farmer.totalLogs());

        farmer.addItem("minecraft:oak_log", 2);
        assertTrue(NpcToolCrafting.craftBestTool(farmer));
        assertEquals(13, farmer.totalLogs());
    }

    @Test
    void vanillaMiningRequirementsDistinguishPickaxesFromOtherTools() {
        assertTrue(NpcToolCrafting.canMineIronOre("minecraft:stone_pickaxe"));
        assertTrue(NpcToolCrafting.canMineIronOre("minecraft:iron_pickaxe"));
        assertFalse(NpcToolCrafting.canMineIronOre("minecraft:wooden_pickaxe"));
        assertFalse(NpcToolCrafting.canMineIronOre("minecraft:diamond_axe"));

        assertTrue(NpcToolCrafting.canMineDiamondOre("minecraft:iron_pickaxe"));
        assertTrue(NpcToolCrafting.canMineDiamondOre("minecraft:diamond_pickaxe"));
        assertFalse(NpcToolCrafting.canMineDiamondOre("minecraft:stone_pickaxe"));
        assertFalse(NpcToolCrafting.canMineDiamondOre("minecraft:diamond_axe"));

        assertTrue(NpcToolCrafting.canMineObsidian("minecraft:diamond_pickaxe"));
        assertTrue(NpcToolCrafting.canMineObsidian("minecraft:netherite_pickaxe"));
        assertFalse(NpcToolCrafting.canMineObsidian("minecraft:iron_pickaxe"));
        assertFalse(NpcToolCrafting.canMineObsidian("minecraft:diamond_axe"));
    }

    @Test
    void builderTemporarilyEquipsCollectedPickaxeAndPreservesItsRoleToolWear() {
        NpcProfile builder = new NpcProfile("builder-pickaxe", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.equippedTool = "minecraft:diamond_axe";
        builder.equippedToolDamage = 37;
        builder.addItem("minecraft:iron_pickaxe", 1);

        assertTrue(NpcToolCrafting.preparePickaxe(builder, 3));
        assertEquals("minecraft:iron_pickaxe", builder.equippedTool);
        assertTrue(builder.richInventory.stream().anyMatch(stack ->
                "minecraft:diamond_axe".equals(stack.itemId) && stack.damage == 37));
        assertTrue(NpcToolCrafting.hasPickaxeAtTier(builder, 3));
    }

    @Test
    void builderCanCraftIronPickaxeFromStoredIngotsWithoutFreeTools() {
        NpcProfile builder = new NpcProfile("builder-iron-pickaxe", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.equippedTool = "minecraft:diamond_axe";
        builder.addItem("minecraft:iron_ingot", 3);
        builder.addItem("minecraft:stick", 2);

        assertTrue(NpcToolCrafting.preparePickaxe(builder, 3));
        assertEquals("minecraft:iron_pickaxe", builder.equippedTool);
        assertEquals(0, builder.countItem("minecraft:iron_ingot"));
        assertEquals(0, builder.countItem("minecraft:stick"));
        assertEquals(1, builder.countItem("minecraft:diamond_axe"));
    }

    @Test
    void builderCanCraftDiamondPickaxeFromTheThreeReservedMiningDiamonds() {
        NpcProfile builder = new NpcProfile("builder-diamond-pickaxe", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.equippedTool = "minecraft:iron_axe";
        builder.addItem("minecraft:diamond", 3);
        builder.addItem("minecraft:stick", 2);

        assertTrue(NpcToolCrafting.preparePickaxe(builder, 4));
        assertEquals("minecraft:diamond_pickaxe", builder.equippedTool);
        assertEquals(0, builder.countItem("minecraft:diamond"));
        assertEquals(0, builder.countItem("minecraft:stick"));
        assertTrue(NpcToolCrafting.canMineObsidian(builder.equippedTool));
        assertEquals(1, builder.countItem("minecraft:iron_axe"));
    }

    @Test
    void enchantingHallReservesFiveDiamondsUntilARealDiamondPickaxeExists() {
        NpcProfile builder = new NpcProfile("builder-enchanting-tools", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.homeBuilt = true;
        builder.homeFurnished = true;
        builder.structureSites.put("workshop", "built|20|64|20");
        builder.structureSites.put("warehouse", "built|30|64|20");
        builder.structureSites.put("smithy", "built|40|64|20");
        builder.addItem("minecraft:bookshelf", 15);
        builder.addItem("minecraft:book", 1);
        builder.addItem("minecraft:diamond", 4);
        builder.addItem("minecraft:stick", 2);

        assertEquals(5, NpcRecipeCrafting.requiredDiamondsForEnchantingTable(builder));
        assertTrue(NpcRecipeCrafting.needsDiamonds(builder));
        assertTrue(NpcRecipeCrafting.needsObsidian(builder));
        builder.addItem("minecraft:diamond", 1);
        assertFalse(NpcRecipeCrafting.needsDiamonds(builder));

        assertTrue(NpcToolCrafting.preparePickaxe(builder, 4));
        assertEquals("minecraft:diamond_pickaxe", builder.equippedTool);
        assertEquals(2, builder.countItem("minecraft:diamond"));
        assertEquals(2, NpcRecipeCrafting.requiredDiamondsForEnchantingTable(builder));
        assertFalse(NpcRecipeCrafting.needsDiamonds(builder));
    }

    @Test
    void committedIronArmorPlanCanSpendLogsReservedForTheNextHouseUpgrade() {
        NpcProfile miner = new NpcProfile("strategic-reserved-logs", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.homeBuilt = true;
        miner.homeFurnished = true;
        miner.homeTier = 1;
        miner.strategicGoal = NpcStrategicPlanner.GOAL_IRON_ARMOR;
        miner.addItem("minecraft:oak_log", 2);

        assertEquals(32, NpcHouseBuilder.requiredLogsForNextTier(miner));
        assertTrue(NpcToolCrafting.craftBestTool(miner),
                "the committed iron-armor plan must be allowed to craft its first real pickaxe");
        assertEquals("minecraft:wooden_pickaxe", miner.equippedTool);
        assertEquals(0, miner.countItem("minecraft:oak_log"));
        assertEquals(3, miner.countItem("minecraft:oak_planks"));
        assertEquals(2, miner.countItem("minecraft:stick"));
    }

}
