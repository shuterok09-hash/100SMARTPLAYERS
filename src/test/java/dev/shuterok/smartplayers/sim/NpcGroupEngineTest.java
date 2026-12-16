package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcGroupEngineTest {
    @Test
    void nearbySoloCanJoinGroupAfterBuildingTrust() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile member = new NpcProfile("group-member", "Member", 4, 20, 64, 20);
        NpcProfile solo = new NpcProfile("0", "Solo", -1, 21, 64, 20);
        data.profiles.put(member.uuid, member);
        data.profiles.put(solo.uuid, solo);
        data.adjustRelationship(solo.uuid, member.uuid, 40);

        NpcGroupEngine.tick(data, 1200L);

        assertEquals(4, solo.groupId);
        assertEquals("joined Member's group", solo.lastAction);
        assertTrue(data.relationship(solo.uuid, member.uuid) >= 55);
        assertTrue(solo.clanId.isBlank());
    }

    @Test
    void distantSoloRemainsIndependent() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile member = new NpcProfile("group-member", "Member", 4, 200, 64, 200);
        NpcProfile solo = new NpcProfile("0", "Solo", -1, -200, 64, -200);
        data.profiles.put(member.uuid, member);
        data.profiles.put(solo.uuid, solo);

        NpcGroupEngine.tick(data, 1200L);

        assertEquals(-1, solo.groupId);
        assertEquals(0, data.relationship(solo.uuid, member.uuid));
    }

    @Test
    void joiningAGroupDoesNotShareOrMergePersonalInventoryWalletOrSurvivalState() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile member = new NpcProfile("independent-member", "Member", 7, 20, 64, 20);
        NpcProfile solo = new NpcProfile("independent-solo", "Solo", -1, 21, 64, 20);
        member.addItem("minecraft:diamond", 3);
        member.coins = 91L;
        member.hunger = 100;
        member.health = 20;
        member.activeTask = "construction";
        solo.addItem("minecraft:dirt", 5);
        solo.coins = 12L;
        solo.hunger = 8;
        solo.health = 6;
        solo.activeTask = "survival";
        solo.taskFailures.put("survival", 2);
        data.profiles.put(member.uuid, member);
        data.profiles.put(solo.uuid, solo);
        data.adjustRelationship(solo.uuid, member.uuid, 40);

        NpcGroupEngine.tick(data, 1_200L);

        assertEquals(7, solo.groupId, "the solo NPC should be able to join socially");
        assertNotSame(member.inventory, solo.inventory,
                "group membership must not alias personal inventory maps");
        assertEquals(3, member.countItem("minecraft:diamond"));
        assertEquals(0, member.countItem("minecraft:dirt"));
        assertEquals(5, solo.countItem("minecraft:dirt"));
        assertEquals(0, solo.countItem("minecraft:diamond"));
        assertEquals(91L, member.coins);
        assertEquals(12L, solo.coins);
        assertEquals(100, member.hunger);
        assertEquals(8, solo.hunger);
        assertEquals(20, member.health);
        assertEquals(6, solo.health);
        assertEquals("construction", member.activeTask);
        assertEquals("survival", solo.activeTask);
        assertEquals(2, solo.taskFailures.get("survival"));
        assertTrue(member.taskFailures.isEmpty());
    }

    @Test
    void lowSociabilityNpcCanRemainSoloAfterMeetingGroup() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile member = new NpcProfile("group-member", "Member", 4, 20, 64, 20);
        NpcProfile solo = new NpcProfile("F", "Loner", -1, 21, 64, 20);
        data.profiles.put(member.uuid, member);
        data.profiles.put(solo.uuid, solo);
        data.adjustRelationship(solo.uuid, member.uuid, 45);

        NpcGroupEngine.tick(data, 1200L);

        assertEquals(-1, solo.groupId);
        assertTrue(data.relationship(solo.uuid, member.uuid) >= 50);
    }
}
