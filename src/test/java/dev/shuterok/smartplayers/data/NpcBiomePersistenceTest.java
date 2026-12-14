package dev.shuterok.smartplayers.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcBiomePersistenceTest {
    @Test
    void biomeIdIsRetainedByNpcProfileSerialization() {
        NpcProfile profile = new NpcProfile("npc-biome", "Dune", -1, 120, 64, -80);
        profile.biomeId = "minecraft:desert";
        String json = new com.google.gson.Gson().toJson(profile);
        NpcProfile loaded = new com.google.gson.Gson().fromJson(json, NpcProfile.class);
        assertEquals("minecraft:desert", loaded.biomeId);
    }
}
