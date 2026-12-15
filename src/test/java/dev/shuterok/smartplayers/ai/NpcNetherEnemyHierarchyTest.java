package dev.shuterok.smartplayers.ai;

import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcNetherEnemyHierarchyTest {
    @Test
    void hoglinIsAnEnemyEvenThoughItIsNotAMonster() {
        assertTrue(Enemy.class.isAssignableFrom(Hoglin.class));
        assertFalse(Monster.class.isAssignableFrom(Hoglin.class));
    }

    @Test
    void fortressHostilesAreCoveredByTheSameEnemyContract() {
        assertTrue(Enemy.class.isAssignableFrom(Blaze.class));
        assertTrue(Enemy.class.isAssignableFrom(WitherSkeleton.class));
    }
}
