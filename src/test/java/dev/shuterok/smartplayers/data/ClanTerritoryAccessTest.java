package dev.shuterok.smartplayers.data;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ClanTerritoryAccessTest {
    @Test
    void onlyMembersAlliesAndWarringClansMayModifyClaimedTerritory() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        UUID ownerPlayerId = UUID.randomUUID();
        NpcClan owner = data.createPlayerClan("Oak Guard", ownerPlayerId, 0, 64, 0, 0L);
        UUID allyLeaderId = UUID.randomUUID();
        NpcClan allyClan = data.createPlayerClan("Allies", allyLeaderId, 40, 64, 40, 0L);
        UUID warLeaderId = UUID.randomUUID();
        NpcClan warClan = data.createPlayerClan("Raiders", warLeaderId, 60, 64, 60, 0L);
        UUID neutralLeaderId = UUID.randomUUID();
        NpcClan neutralClan = data.createPlayerClan("Neutral", neutralLeaderId, 80, 64, 80, 0L);

        data.setClanRelation(allyClan.id, owner.id, 65);
        data.setClanRelation(warClan.id, owner.id, -80);

        assertFalse(ClanTerritoryAccess.canModify(data, owner, UUID.randomUUID()));
        assertTrue(ClanTerritoryAccess.canModify(data, owner, ownerPlayerId));
        assertTrue(ClanTerritoryAccess.canModify(data, owner, allyLeaderId));
        assertTrue(ClanTerritoryAccess.canModify(data, owner, warLeaderId));
        assertFalse(ClanTerritoryAccess.canModify(data, owner, neutralLeaderId));
        assertNotNull(neutralClan);
    }


    @Test
    void overlappingClaimsRequireAccessToEveryClan() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        UUID ownerAId = UUID.randomUUID();
        NpcClan ownerA = data.createPlayerClan("First", ownerAId, 0, 64, 0, 0L);
        UUID ownerBId = UUID.randomUUID();
        NpcClan ownerB = data.createPlayerClan("Second", ownerBId, 20, 64, 0, 0L);
        UUID visitorId = UUID.randomUUID();
        NpcClan visitor = data.createPlayerClan("Visitor", visitorId, 200, 64, 0, 0L);
        data.setClanRelation(visitor.id, ownerA.id, 75);

        assertFalse(ClanTerritoryAccess.canModify(data, java.util.List.of(ownerA, ownerB), visitorId));

        data.setClanRelation(visitor.id, ownerB.id, -80);
        assertTrue(ClanTerritoryAccess.canModify(data, java.util.List.of(ownerA, ownerB), visitorId));
    }

    @Test
    void playerClaimsRememberTheirDimension() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        UUID playerId = UUID.randomUUID();

        NpcClan clan = data.createPlayerClan("Nether Traders", playerId, 10, 70, 10,
                100L, "minecraft:the_nether");

        assertEquals("minecraft:the_nether", clan.dimension);
    }
}
