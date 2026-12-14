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
    void lowSociabilityNpcCanRemainSoloAfterMeetingGroup() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile member = new NpcProfile("group-member", "Member", 4, 20, 64, 20);
        NpcProfile solo = new NpcProfile("99", "Loner", -1, 21, 64, 20);
        data.profiles.put(member.uuid, member);
        data.profiles.put(solo.uuid, solo);
        data.adjustRelationship(solo.uuid, member.uuid, 45);

        NpcGroupEngine.tick(data, 1200L);

        assertEquals(-1, solo.groupId);
        assertTrue(data.relationship(solo.uuid, member.uuid) >= 50);
    }
}
