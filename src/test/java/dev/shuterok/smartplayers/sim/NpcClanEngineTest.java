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
