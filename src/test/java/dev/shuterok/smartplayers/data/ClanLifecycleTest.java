package dev.shuterok.smartplayers.data;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ClanLifecycleTest {
    @Test
    void deadNpcLeaderIsRemovedAndLeadershipPassesToLivingMember() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile founder = new NpcProfile("npc-founder", "Founder", -1, 0, 64, 0);
        NpcProfile successor = new NpcProfile("npc-successor", "Successor", 2, 5, 64, 5);
        data.profiles.put(founder.uuid, founder);
        data.profiles.put(successor.uuid, successor);
        NpcClan clan = data.createNpcClan("Pine Guard", founder.uuid, 0, 64, 0, 0L);
        assertTrue(data.addNpcToClan(successor.uuid, clan.id));

        data.markNpcDead(founder.uuid, "combat");

        assertFalse(founder.alive);
        assertEquals("", founder.clanId);
        assertEquals(clan.id, successor.clanId);
        assertEquals("npc:" + successor.uuid, clan.leaderId);
        assertEquals(1, clan.memberCount());
    }

    @Test
    void playerClanSupportsInvitesLeadershipTransferAndKicking() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        UUID founder = UUID.randomUUID();
        UUID invited = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        NpcClan clan = data.createPlayerClan("Builders", founder, 0, 64, 0, 0L);

        assertTrue(data.invitePlayerToClan(founder, invited));
        assertFalse(data.invitePlayerToClan(invited, outsider));
        assertEquals(clan.id, data.playerClan(invited).id);
        assertTrue(data.transferPlayerLeadership(founder, invited));
        assertFalse(data.transferPlayerLeadership(founder, outsider));
        assertTrue(data.removePlayerFromClan(invited, founder));
        assertNull(data.playerClan(founder));
        assertEquals("player:" + invited, clan.leaderId);
    }
}
