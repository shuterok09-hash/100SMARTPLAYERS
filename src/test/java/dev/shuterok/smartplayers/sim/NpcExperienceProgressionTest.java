package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcExperienceProgressionTest {
    @Test
    void vanillaLevelThresholdsAndCurveRemainConsistent() {
        assertEquals(0L, NpcExperienceProgression.pointsForLevel(0));
        assertEquals(7L, NpcExperienceProgression.pointsForLevel(1));
        assertEquals(352L, NpcExperienceProgression.pointsForLevel(16));
        assertEquals(1_395L, NpcExperienceProgression.pointsForLevel(30));
        assertEquals(1_628L, NpcExperienceProgression.pointsForLevel(32));

        for (int level = 0; level < 500; level++) {
            assertEquals(level, NpcExperienceProgression.levelForPoints(
                    NpcExperienceProgression.pointsForLevel(level)));
            assertEquals(level, NpcExperienceProgression.levelForPoints(
                    NpcExperienceProgression.pointsForLevel(level + 1) - 1L));
        }
    }

    @Test
    void experienceRewardsAreBoundedToActualOres() {
        NpcProfile profile = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        int none = NpcExperienceProgression.grantForBlock(profile, "minecraft:stone",
                net.minecraft.util.RandomSource.create(1L));
        assertEquals(0, none);
        assertEquals(0L, profile.experiencePoints);

        int diamond = NpcExperienceProgression.grantForBlock(profile, "minecraft:deepslate_diamond_ore",
                net.minecraft.util.RandomSource.create(2L));
        assertTrue(diamond >= 3 && diamond <= 7);
        assertEquals(diamond, profile.experiencePoints);
    }

    @Test
    void offscreenOreDropsGrantTheSameCategoryOfMiningExperience() {
        NpcProfile profile = new NpcProfile("offscreen-miner", "Miner", -1, 0, 64, 0);
        int none = NpcExperienceProgression.grantForOreDrop(profile, "minecraft:cobblestone",
                net.minecraft.util.RandomSource.create(10L));
        assertEquals(0, none);
        assertEquals(0L, profile.experiencePoints);

        int diamond = NpcExperienceProgression.grantForOreDrop(profile, "minecraft:diamond",
                net.minecraft.util.RandomSource.create(11L));
        assertTrue(diamond >= 3 && diamond <= 7);
        assertEquals(diamond, profile.experiencePoints);

        int iron = NpcExperienceProgression.grantForOreDrop(profile, "minecraft:raw_iron",
                net.minecraft.util.RandomSource.create(12L));
        assertTrue(iron >= 1 && iron <= 3);
        assertEquals(diamond + iron, profile.experiencePoints);
    }

    @Test
    void spendingLevelsPreservesProgressBarFraction() {
        NpcProfile profile = new NpcProfile("enchanter", "Enchanter", -1, 0, 64, 0);
        profile.experiencePoints = NpcExperienceProgression.pointsForLevel(30) + 10L;
        assertTrue(NpcExperienceProgression.spendLevels(profile, 3));
        assertEquals(27, NpcExperienceProgression.level(profile));
        assertTrue(NpcExperienceProgression.progressWithinLevel(profile) > 0L);
        assertFalse(NpcExperienceProgression.spendLevels(profile, 30));
    }
}
