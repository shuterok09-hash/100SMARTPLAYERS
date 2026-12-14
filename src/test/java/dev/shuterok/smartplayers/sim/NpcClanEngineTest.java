package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NpcClanEngineTest {

    @Test
    void npcNeverAttacksPlayerInItsOwnClanAfterPersonalFeud() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        java.util.UUID playerId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000201");
        NpcProfile npc = new NpcProfile("npc-own-clan", "Guard", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);
        var clan = data.createPlayerClan("Shared Banner", playerId, 0, 64, 0, 0L);
        assertTrue(data.addNpcToClan(npc.uuid, clan.id));
        data.adjustRelationship(npc.uuid, playerId.toString(), -100);

        assertFalse(NpcClanEngine.isHostileToPlayer(data, npc, playerId));
    }

    @Test
    void npcAttacksPlayerFromClanThatDeclaredWar() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        java.util.UUID playerId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000202");
        NpcProfile npc = new NpcProfile("npc-war-member", "Raider", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);
        var playerClan = data.createPlayerClan("Defenders", playerId, 0, 64, 0, 0L);
        var npcClan = data.createNpcClan("Raiders", npc.uuid, 0, 64, 0, 0L);
        data.setClanRelation(npcClan.id, playerClan.id, -80);

        assertTrue(NpcClanEngine.isHostileToPlayer(data, npc, playerId));
    }

    @Test
    void personalFeudCanOverrideAllianceWithAnotherClan() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        java.util.UUID playerId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000203");
        NpcProfile npc = new NpcProfile("npc-personal-feud", "Rival", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);
        var playerClan = data.createPlayerClan("Allies", playerId, 0, 64, 0, 0L);
        var npcClan = data.createNpcClan("Other Allies", npc.uuid, 0, 64, 0, 0L);
        data.setClanRelation(npcClan.id, playerClan.id, 80);
        data.adjustRelationship(npc.uuid, playerId.toString(), -70);

        assertTrue(NpcClanEngine.isHostileToPlayer(data, npc, playerId));
    }

    @Test
    void seedsIndependentClansWithoutChangingStartingGroups() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        Map<String, Integer> startingGroups = new LinkedHashMap<>();
        for (int i = 0; i < 100; i++) {
            NpcProfile profile = new NpcProfile(
                    "npc-" + i, "NPC" + i, i % 9 == 0 ? -1 : i % 7, i * 3, 64, i * 5
            );
            data.profiles.put(profile.uuid, profile);
            startingGroups.put(profile.uuid, profile.groupId);
        }

        NpcClanEngine.seedInitialClans(data, RandomSource.create(123456L), 0L);

        assertTrue(data.npcClansSeeded);
        assertTrue(data.clans.size() >= 4);
        assertTrue(data.clans.values().stream().allMatch(clan -> clan.npcFounded));
        assertTrue(data.profiles.values().stream().anyMatch(profile -> profile.clanId.isBlank()));
        assertTrue(data.profiles.values().stream().anyMatch(profile -> !profile.clanId.isBlank()));
        assertTrue(data.profiles.values().stream().allMatch(profile ->
                profile.groupId == startingGroups.get(profile.uuid)));
    }
}
