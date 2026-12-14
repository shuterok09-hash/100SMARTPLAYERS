package dev.shuterok.smartplayers.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClanDiplomacyTest {
    @Test
    void clanMembershipIsSeparateFromRandomStartingGroup() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile first = new NpcProfile("npc-a", "Alpha", 7, 10, 64, 10);
        NpcProfile second = new NpcProfile("npc-b", "Beta", 7, 12, 64, 12);
        data.profiles.put(first.uuid, first);
        data.profiles.put(second.uuid, second);

        NpcClan clan = data.createNpcClan("Iron Wolves", first.uuid, 10, 64, 10, 0L);
        assertNotNull(clan);
        assertTrue(data.addNpcToClan(second.uuid, clan.id));

        assertEquals(7, first.groupId);
        assertEquals(7, second.groupId);
        assertEquals(clan.id, first.clanId);
        assertEquals(clan.id, second.clanId);
        assertNotEquals(Integer.toString(first.groupId), first.clanId);
    }

    @Test
    void hostileClansFightWhenMembersAreNotInTheSameStartingGroup() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile first = new NpcProfile("npc-c", "Cinder", 1, 0, 64, 0);
        NpcProfile second = new NpcProfile("npc-d", "Frost", 2, 10, 64, 10);
        data.profiles.put(first.uuid, first);
        data.profiles.put(second.uuid, second);

        NpcClan cinder = data.createNpcClan("Cinder Guard", first.uuid, 0, 64, 0, 0L);
        NpcClan frost = data.createNpcClan("Frost Guard", second.uuid, 10, 64, 10, 0L);
        data.setClanRelation(cinder.id, frost.id, -80);

        assertTrue(data.areHostile(first, second));
        assertEquals(-80, data.clanRelation(frost.id, cinder.id));
    }

    @Test
    void relationshipsAreSymmetricAndClamped() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();

        assertEquals(75, data.adjustRelationship("npc-a", "player-a", 75));
        assertEquals(75, data.relationship("player-a", "npc-a"));
        assertEquals(100, data.adjustRelationship("npc-a", "player-a", 100));
        assertEquals(-100, data.adjustRelationship("npc-a", "player-a", -500));
    }

    @Test
    void unalignedNpcsDoNotBecomeFriendlyWithEveryClanByDefault() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile unaligned = new NpcProfile("npc-e", "Solo", -1, 0, 64, 0);
        NpcProfile clanMember = new NpcProfile("npc-f", "Member", 4, 10, 64, 10);
        data.profiles.put(unaligned.uuid, unaligned);
        data.profiles.put(clanMember.uuid, clanMember);
        NpcClan clan = data.createNpcClan("Maple Order", clanMember.uuid, 10, 64, 10, 0L);

        assertEquals(0, data.clanRelation("", clan.id));
        assertFalse(data.areFriendly(unaligned, clanMember));
        assertFalse(data.areHostile(unaligned, clanMember));
    }

    @Test
    void clanNamesSupportRussianAndAreLengthLimited() {
        assertEquals("Волки Севера", SmartPlayersSavedData.normalizeClanName("Волки Севера"));
        assertEquals(24, SmartPlayersSavedData.normalizeClanName("VeryLongClanName_ThatIsLongerThan24").length());
        assertEquals("Unnamed", SmartPlayersSavedData.normalizeClanName("%%%"));
    }
}
