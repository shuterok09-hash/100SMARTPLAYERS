package dev.shuterok.smartplayers.data;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class NpcClan {
    public String id = "";
    public String name = "New Clan";
    public String leaderId = "";
    public String dimension = "minecraft:overworld";
    public boolean npcFounded;
    public int homeX;
    public int homeY;
    public int homeZ;
    public long createdAt;
    public long treasury;
    public int territoryRadius = 96;
    /** Items available in the clan's shared warehouse when member chunks are unloaded. */
    public Map<String, Integer> sharedInventory = new LinkedHashMap<>();
    /** Bilateral settlement trade trust, keyed by partner clan id and clamped to 0..100. */
    public Map<String, Integer> tradeRelations = new LinkedHashMap<>();
    public Set<String> npcMembers = new LinkedHashSet<>();
    public Set<String> playerMembers = new LinkedHashSet<>();

    public NpcClan() {
    }

    public NpcClan(String id, String name, String leaderId, boolean npcFounded,
                   int homeX, int homeY, int homeZ, long createdAt) {
        this.id = id;
        this.name = name;
        this.leaderId = leaderId;
        this.npcFounded = npcFounded;
        this.homeX = homeX;
        this.homeY = homeY;
        this.homeZ = homeZ;
        this.createdAt = createdAt;
    }

    public int memberCount() {
        return npcMembers.size() + playerMembers.size();
    }

    public boolean isEmpty() {
        return npcMembers.isEmpty() && playerMembers.isEmpty();
    }

    public boolean isPlayerLeader(String playerUuid) {
        return leaderId.equals("player:" + playerUuid);
    }

    public boolean isNpcLeader(String npcUuid) {
        return leaderId.equals("npc:" + npcUuid);
    }
}
