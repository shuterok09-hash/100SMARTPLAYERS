package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcNetherExplorationTest {
    @Test
    void recognizesVanillaFortressAndBastionPaletteBlocks() {
        assertEquals("fortress", NpcNetherExpedition.structureMarkerType("minecraft:nether_bricks"));
        assertEquals("fortress", NpcNetherExpedition.structureMarkerType("minecraft:nether_brick_fence"));
        assertEquals("bastion", NpcNetherExpedition.structureMarkerType("minecraft:gilded_blackstone"));
        assertEquals("bastion", NpcNetherExpedition.structureMarkerType("minecraft:polished_blackstone_bricks"));
        assertEquals("", NpcNetherExpedition.structureMarkerType("minecraft:netherrack"));
        assertEquals("", NpcNetherExpedition.structureMarkerType("minecraft:stone"));
    }

    @Test
    void dangerousRangedNetherMobsAreMoreRiskyInVirtualEncounters() {
        NpcProfile profile = new NpcProfile("nether-test", "Miner", -1, 0, 64, 0);
        assertTrue(NpcMobCombatSimulator.victoryChance(profile, "blaze")
                < NpcMobCombatSimulator.victoryChance(profile));
        assertTrue(NpcMobCombatSimulator.victoryChance(profile, "ghast")
                < NpcMobCombatSimulator.victoryChance(profile));
    }
}
