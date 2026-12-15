package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcVirtualMaintenanceServiceTest {
    private static NpcProfile furnishedMiner() {
        NpcProfile profile = new NpcProfile("virtual-maintenance", "Miner", 1, 0, 64, 0);
        profile.profession = "miner";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeDimensionId = "minecraft:overworld";
        profile.dimensionId = "minecraft:overworld";
        return profile;
    }

    @Test
    void preparationStartsThePersistentArmorGoalWithoutInventingMaterials() {
        NpcProfile profile = furnishedMiner();
        int itemsBefore = profile.totalItems();
        long coinsBefore = profile.coins;

        boolean changed = NpcVirtualMaintenanceService.prepare(profile, 100L);

        assertTrue(changed);
        assertTrue(NpcStrategicPlanner.hasIronArmorGoal(profile));
        assertEquals(100L, profile.strategicGoalSinceTick);
        assertEquals(itemsBefore, profile.totalItems());
        assertEquals(coinsBefore, profile.coins);
        assertEquals(0, profile.countItem("minecraft:iron_ingot"));
    }

    @Test
    void repeatedPreparationIsIdempotentWhenNoMaterialsAreAvailable() {
        NpcProfile profile = furnishedMiner();

        assertTrue(NpcVirtualMaintenanceService.prepare(profile, 100L));
        int itemsAfterFirstPass = profile.totalItems();
        assertFalse(NpcVirtualMaintenanceService.prepare(profile, 105L));

        assertEquals(itemsAfterFirstPass, profile.totalItems());
        assertTrue(NpcStrategicPlanner.hasIronArmorGoal(profile));
        assertEquals(100L, profile.strategicGoalSinceTick);
    }

    @Test
    void preparationDoesNotStartStrategicProgressionForAnUnfurnishedNpc() {
        NpcProfile profile = furnishedMiner();
        profile.homeFurnished = false;

        assertFalse(NpcVirtualMaintenanceService.prepare(profile, 200L));
        assertFalse(NpcStrategicPlanner.hasIronArmorGoal(profile));
        assertEquals(0, profile.totalItems());
        assertEquals(0, profile.coins);
    }
}
