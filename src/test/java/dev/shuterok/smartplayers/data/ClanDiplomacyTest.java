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
    void declaredClanWarOverridesRandomStartingGroupFriendship() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile first = new NpcProfile("npc-war-a", "WarA", 3, 0, 64, 0);
        NpcProfile second = new NpcProfile("npc-war-b", "WarB", 3, 10, 64, 10);
        data.profiles.put(first.uuid, first);
        data.profiles.put(second.uuid, second);

        NpcClan firstClan = data.createNpcClan("War Alpha", first.uuid, 0, 64, 0, 0L);
        NpcClan secondClan = data.createNpcClan("War Beta", second.uuid, 10, 64, 10, 0L);
        data.setClanRelation(firstClan.id, secondClan.id, -80);

        assertFalse(data.areFriendly(first, second));
        assertTrue(data.areHostile(first, second));
    }

    @Test
    void groupFriendsRemainFriendlyWhenThereIsNoClanWar() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile first = new NpcProfile("npc-friend-a", "FriendA", 3, 0, 64, 0);
        NpcProfile second = new NpcProfile("npc-friend-b", "FriendB", 3, 10, 64, 10);

        assertTrue(data.areFriendly(first, second));
        assertFalse(data.areHostile(first, second));
    }


    @Test
    void playerInvitesAreAcceptedAndLeadershipCanBeTransferred() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        java.util.UUID leader = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
        java.util.UUID invitee = java.util.UUID.fromString("00000000-0000-0000-0000-000000000002");
        NpcClan clan = data.createPlayerClan("Northern Alliance", leader, 0, 64, 0, 0L);

        assertTrue(data.createPlayerInvite(leader, invitee));
        assertNull(data.playerClan(invitee));
        assertEquals(clan.id, data.acceptPlayerInvite(invitee).id);
        assertEquals(clan.id, data.playerClan(invitee).id);
        assertTrue(data.transferClanLeadership(leader, invitee));
        assertTrue(clan.isPlayerLeader(invitee.toString()));
        assertFalse(clan.isPlayerLeader(leader.toString()));
        data.removePlayerFromClan(leader);
        assertEquals(clan.id, data.playerClan(invitee).id);
    }

    @Test
    void playerCannotJoinNpcFoundedClanThroughPlayerInvite() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        java.util.UUID player = java.util.UUID.fromString("00000000-0000-0000-0000-000000000003");
        NpcProfile npc = new NpcProfile("npc-invite", "Founder", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);
        NpcClan npcClan = data.createNpcClan("Old Guard", npc.uuid, 0, 64, 0, 0L);
        assertNull(data.acceptPlayerInvite(player));
        assertTrue(npcClan.npcFounded);
    }


    @Test
    void joiningNpcRequiresTrustEvenWhenItHasNoClan() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        java.util.UUID playerId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000004");
        NpcProfile npc = new NpcProfile("npc-trust", "Trust", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);
        NpcClan clan = data.createPlayerClan("Player Guild", playerId, 0, 64, 0, 0L);

        assertFalse(data.inviteNpcToPlayerClan(playerId, npc.uuid));
        data.adjustRelationship(npc.uuid, playerId.toString(), 30);
        assertTrue(data.inviteNpcToPlayerClan(playerId, npc.uuid));
        assertEquals(clan.id, npc.clanId);
    }


    @Test
    void npcLeaderDeathRemovesMemberAndElectsLivingSuccessor() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile leader = new NpcProfile("npc-leader", "Leader", 1, 0, 64, 0);
        NpcProfile successor = new NpcProfile("npc-successor", "Successor", 2, 4, 64, 0);
        data.profiles.put(leader.uuid, leader);
        data.profiles.put(successor.uuid, successor);

        NpcClan clan = data.createNpcClan("Last Guard", leader.uuid, 0, 64, 0, 0L);
        assertTrue(data.addNpcToClan(successor.uuid, clan.id));
        data.markNpcDead(leader.uuid, "starvation");

        assertFalse(leader.alive);
        assertEquals(1, leader.deaths);
        assertEquals("", leader.clanId);
        assertFalse(clan.npcMembers.contains(leader.uuid));
        assertTrue(clan.npcMembers.contains(successor.uuid));
        assertTrue(clan.isNpcLeader(successor.uuid));
        assertEquals(clan.id, successor.clanId);
    }


    @Test
    void repairIndexesRebuildsMembershipFromCanonicalMaps() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        java.util.UUID leaderId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000101");
        java.util.UUID pendingId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000102");
        NpcProfile npc = new NpcProfile("npc-repair", "Repair", 1, 0, 64, 0);
        npc.clanId = "current-clan";
        npc.health = 90;
        npc.hunger = -5;
        npc.coins = -10L;
        npc.commandMode = "broken-mode";
        npc.inventory.put("minecraft:oak_log", Integer.MAX_VALUE);
        npc.inventory.put(null, 10);
        npc.inventory.put("minecraft:air", -2);
        data.profiles.put(npc.uuid, npc);

        NpcClan stale = new NpcClan("stale-clan", "Stale", "npc:npc-repair",
                true, 0, 64, 0, 0L);
        NpcClan current = new NpcClan("current-clan", "Current", "player:" + leaderId,
                false, 0, 64, 0, 0L);
        stale.npcMembers.add(npc.uuid);
        stale.playerMembers.add(leaderId.toString());
        current.playerMembers.clear();
        data.clans.put(stale.id, stale);
        data.clans.put(current.id, current);
        data.playerClans.put(leaderId.toString(), current.id);
        data.pendingPlayerInvites.put(pendingId.toString(), stale.id);
        data.clanRelations.put(stale.id + "|" + current.id, -80);

        data.repairIndexes();

        assertFalse(data.clans.containsKey(stale.id));
        assertTrue(data.clans.containsKey(current.id));
        assertEquals(current.id, npc.clanId);
        assertTrue(current.npcMembers.contains(npc.uuid));
        assertTrue(current.playerMembers.contains(leaderId.toString()));
        assertEquals(current.id, data.playerClans.get(leaderId.toString()));
        assertFalse(data.pendingPlayerInvites.containsKey(pendingId.toString()));
        assertTrue(data.clanRelations.isEmpty());
        assertEquals(20, npc.health);
        assertEquals(0, npc.hunger);
        assertEquals(0L, npc.coins);
        assertEquals("autonomous", npc.commandMode);
        assertEquals(64 * 36, npc.countItem("minecraft:oak_log"));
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
