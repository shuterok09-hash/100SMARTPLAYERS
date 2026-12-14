package dev.shuterok.smartplayers.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.serialization.Codec;
import dev.shuterok.smartplayers.SmartPlayersMod;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class SmartPlayersSavedData extends SavedData {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public static final Codec<SmartPlayersSavedData> CODEC =
            Codec.STRING.xmap(SmartPlayersSavedData::fromJson, SmartPlayersSavedData::toJson);

    public static final SavedDataType<SmartPlayersSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(SmartPlayersMod.MOD_ID, "server_state"),
            SmartPlayersSavedData::new,
            CODEC
    );

    public final Map<String, NpcProfile> profiles = new LinkedHashMap<>();
    public final Map<String, Long> wallets = new LinkedHashMap<>();
    public final Map<Long, AuctionListing> auction = new LinkedHashMap<>();
    public final Map<String, NpcClan> clans = new LinkedHashMap<>();
    public final Map<String, String> playerClans = new LinkedHashMap<>();
    public final Map<String, String> clanInvites = new LinkedHashMap<>();
    public final Map<String, Integer> relationships = new LinkedHashMap<>();
    public final Map<String, Integer> clanRelations = new LinkedHashMap<>();
    public long nextListingId = 1L;
    public boolean populationCreated;
    public boolean npcClansSeeded;
    public int offlineCursor;
    public int socialCursor;

    public SmartPlayersSavedData() {
    }

    public static SmartPlayersSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public NpcProfile profile(String uuid) {
        return profiles.get(uuid);
    }

    public NpcProfile findProfile(String name) {
        if (name == null) return null;
        return profiles.values().stream()
                .filter(profile -> profile.name != null && profile.name.equalsIgnoreCase(name))
                .findFirst().orElse(null);
    }

    public NpcClan clan(String clanId) {
        return clanId == null || clanId.isBlank() ? null : clans.get(clanId);
    }

    public NpcClan playerClan(UUID playerId) {
        return playerId == null ? null : clan(playerClans.get(playerId.toString()));
    }

    public long getBalance(UUID playerId) {
        return wallets.getOrDefault(playerId.toString(), 0L);
    }

    public void ensureStartingBalance(UUID playerId, long startingAmount) {
        if (!wallets.containsKey(playerId.toString())) {
            wallets.put(playerId.toString(), Math.max(0L, startingAmount));
            setDirty();
        }
    }

    public void addBalance(UUID playerId, long amount) {
        if (amount <= 0L) return;
        String key = playerId.toString();
        wallets.put(key, saturatingAdd(getBalance(playerId), amount, Long.MAX_VALUE / 2L));
        setDirty();
    }

    public boolean withdraw(UUID playerId, long amount) {
        if (amount <= 0L || getBalance(playerId) < amount) return false;
        wallets.put(playerId.toString(), getBalance(playerId) - amount);
        setDirty();
        return true;
    }

    public void addNpcCoins(String npcUuid, long amount) {
        NpcProfile profile = profiles.get(npcUuid);
        if (profile == null || amount <= 0L) return;
        profile.coins = saturatingAdd(profile.coins, amount, Long.MAX_VALUE / 2L);
        setDirty();
    }

    public long createListing(String sellerUuid, String sellerName, String stackData, long price) {
        long id = nextListingId++;
        auction.put(id, new AuctionListing(id, sellerUuid, sellerName, stackData, price));
        setDirty();
        return id;
    }

    public AuctionListing removeListing(long id) {
        AuctionListing removed = auction.remove(id);
        if (removed != null) setDirty();
        return removed;
    }

    public NpcClan createNpcClan(String name, String leaderUuid, int x, int y, int z, long tick) {
        NpcProfile leader = profiles.get(leaderUuid);
        if (leader == null || !leader.alive) return null;
        String id = UUID.randomUUID().toString();
        if (leader.clanId != null && !leader.clanId.isBlank()) removeNpcFromClan(leaderUuid);
        NpcClan clan = new NpcClan(id, normalizeClanName(name), "npc:" + leaderUuid,
                true, x, y, z, tick);
        clan.npcMembers.add(leaderUuid);
        clans.put(id, clan);
        leader.clanId = id;
        setDirty();
        return clan;
    }

    public NpcClan createPlayerClan(String name, UUID playerId, int x, int y, int z, long tick) {
        if (playerClans.containsKey(playerId.toString())) return null;
        String id = UUID.randomUUID().toString();
        NpcClan clan = new NpcClan(id, normalizeClanName(name), "player:" + playerId,
                false, x, y, z, tick);
        clan.playerMembers.add(playerId.toString());
        clans.put(id, clan);
        playerClans.put(playerId.toString(), id);
        setDirty();
        return clan;
    }

    public boolean addNpcToClan(String npcUuid, String clanId) {
        NpcProfile profile = profiles.get(npcUuid);
        NpcClan target = clans.get(clanId);
        if (profile == null || target == null || !profile.alive) return false;
        if (clanId.equals(profile.clanId)) return true;

        removeNpcFromClan(npcUuid);
        profile.clanId = clanId;
        target.npcMembers.add(npcUuid);
        setDirty();
        return true;
    }

    public void removeNpcFromClan(String npcUuid) {
        NpcProfile profile = profiles.get(npcUuid);
        if (profile == null) return;
        NpcClan previous = clans.get(profile.clanId);
        if (previous != null) {
            previous.npcMembers.remove(npcUuid);
            if (previous.isEmpty()) clans.remove(previous.id);
            else if (previous.isNpcLeader(npcUuid)) {
                previous.leaderId = previous.npcMembers.stream().findFirst()
                        .map(id -> "npc:" + id).orElseGet(() ->
                                previous.playerMembers.stream().findFirst().map(id -> "player:" + id).orElse(""));
            }
        }
        profile.clanId = "";
        setDirty();
    }

    public boolean inviteNpcToPlayerClan(UUID playerId, String npcUuid) {
        NpcClan clan = playerClan(playerId);
        NpcProfile npc = profiles.get(npcUuid);
        if (clan == null || clan.npcFounded || npc == null || !npc.alive) return false;
        if (!npc.clanId.equals(clan.id)
                && relationship(npc.uuid, playerId.toString()) < 30) return false;
        return addNpcToClan(npcUuid, clan.id);
    }

    public boolean createPlayerInvite(UUID inviterId, UUID inviteeId) {
        NpcClan clan = playerClan(inviterId);
        String invitee = inviteeId.toString();
        if (clan == null || clan.npcFounded || !clan.isPlayerLeader(inviterId.toString())
                || inviterId.equals(inviteeId) || playerClans.containsKey(invitee)) return false;
        clanInvites.put(invitee, clan.id);
        setDirty();
        return true;
    }

    public NpcClan acceptPlayerInvite(UUID playerId) {
        String playerKey = playerId.toString();
        String clanId = clanInvites.remove(playerKey);
        NpcClan clan = clans.get(clanId);
        if (clan == null || clan.npcFounded || playerClans.containsKey(playerKey)) {
            setDirty();
            return null;
        }
        playerClans.put(playerKey, clan.id);
        clan.playerMembers.add(playerKey);
        setDirty();
        return clan;
    }

    public void declinePlayerInvite(UUID playerId) {
        if (clanInvites.remove(playerId.toString()) != null) setDirty();
    }

    public boolean transferClanLeadership(UUID currentLeader, UUID nextLeader) {
        NpcClan clan = playerClan(currentLeader);
        if (clan == null || !clan.isPlayerLeader(currentLeader.toString())
                || !clan.playerMembers.contains(nextLeader.toString())) return false;
        clan.leaderId = "player:" + nextLeader;
        setDirty();
        return true;
    }


    public void removePlayerFromClan(UUID playerId) {
        String playerKey = playerId.toString();
        String clanId = playerClans.remove(playerKey);
        clanInvites.remove(playerKey);
        NpcClan clan = clans.get(clanId);
        if (clan != null) {
            clan.playerMembers.remove(playerKey);
            if (clan.isEmpty()) clans.remove(clan.id);
            else if (clan.isPlayerLeader(playerKey)) {
                clan.leaderId = clan.playerMembers.stream().findFirst()
                        .map(id -> "player:" + id).orElseGet(() ->
                                clan.npcMembers.stream().findFirst().map(id -> "npc:" + id).orElse(""));
            }
        }
        setDirty();
    }

    public void disbandClan(String clanId) {
        NpcClan clan = clans.remove(clanId);
        if (clan == null) return;
        for (String npcUuid : clan.npcMembers) {
            NpcProfile profile = profiles.get(npcUuid);
            if (profile != null) profile.clanId = "";
        }
        for (String playerUuid : clan.playerMembers) playerClans.remove(playerUuid);
        clanInvites.entrySet().removeIf(entry -> clanId.equals(entry.getValue()));
        clanRelations.keySet().removeIf(key -> key.startsWith(clanId + "|") || key.endsWith("|" + clanId));
        setDirty();
    }

    public int relationship(String firstId, String secondId) {
        return relationships.getOrDefault(pairKey(firstId, secondId), 0);
    }

    public int adjustRelationship(String firstId, String secondId, int delta) {
        if (firstId == null || secondId == null || firstId.equals(secondId)) return 0;
        String key = pairKey(firstId, secondId);
        int next = clamp(relationships.getOrDefault(key, 0) + delta, -100, 100);
        relationships.put(key, next);
        setDirty();
        return next;
    }

    public int clanRelation(String firstClanId, String secondClanId) {
        if (firstClanId == null || secondClanId == null || firstClanId.isBlank()
                || secondClanId.isBlank()) return 0;
        if (firstClanId.equals(secondClanId)) return 100;
        return clanRelations.getOrDefault(pairKey(firstClanId, secondClanId), 0);
    }

    public void setClanRelation(String firstClanId, String secondClanId, int value) {
        if (firstClanId == null || secondClanId == null || firstClanId.isBlank()
                || secondClanId.isBlank() || firstClanId.equals(secondClanId)) return;
        clanRelations.put(pairKey(firstClanId, secondClanId), clamp(value, -100, 100));
        setDirty();
    }

    public boolean areFriendly(NpcProfile first, NpcProfile second) {
        if (first == null || second == null) return false;
        if (!first.clanId.isBlank() && first.clanId.equals(second.clanId)) return true;

        // Explicit war and personal feuds override pre-existing group friendships.
        if (clanRelation(first.clanId, second.clanId) <= -55
                || relationship(first.uuid, second.uuid) <= -60) return false;

        if (first.groupId >= 0 && first.groupId == second.groupId) return true;
        if (clanRelation(first.clanId, second.clanId) >= 35) return true;
        return relationship(first.uuid, second.uuid) >= 40;
    }

    public boolean areHostile(NpcProfile first, NpcProfile second) {
        if (first == null || second == null) return false;
        if (!first.clanId.isBlank() && first.clanId.equals(second.clanId)) return false;
        return clanRelation(first.clanId, second.clanId) <= -55
                || relationship(first.uuid, second.uuid) <= -60;
    }

    public static String normalizeClanName(String value) {
        if (value == null) return "Unnamed";
        String clean = value.replaceAll("[^\\p{L}\\p{N} _-]", "").trim();
        if (clean.isBlank()) return "Unnamed";
        return clean.length() > 24 ? clean.substring(0, 24) : clean;
    }

    private static String pairKey(String first, String second) {
        return first.compareTo(second) <= 0 ? first + "|" + second : second + "|" + first;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static long saturatingAdd(long current, long amount, long maximum) {
        long safeCurrent = Math.max(0L, Math.min(current, maximum));
        if (amount <= 0L) return safeCurrent;
        if (safeCurrent >= maximum || amount >= maximum - safeCurrent) return maximum;
        return safeCurrent + amount;
    }

    private String toJson() {
        Snapshot snapshot = new Snapshot();
        snapshot.profiles = profiles;
        snapshot.wallets = wallets;
        snapshot.auction = auction;
        snapshot.clans = clans;
        snapshot.playerClans = playerClans;
        snapshot.clanInvites = clanInvites;
        snapshot.relationships = relationships;
        snapshot.clanRelations = clanRelations;
        snapshot.nextListingId = nextListingId;
        snapshot.populationCreated = populationCreated;
        snapshot.npcClansSeeded = npcClansSeeded;
        snapshot.offlineCursor = offlineCursor;
        snapshot.socialCursor = socialCursor;
        return GSON.toJson(snapshot);
    }

    private static SmartPlayersSavedData fromJson(String json) {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        try {
            Snapshot snapshot = GSON.fromJson(json, Snapshot.class);
            if (snapshot != null) {
                if (snapshot.profiles != null) data.profiles.putAll(snapshot.profiles);
                if (snapshot.wallets != null) data.wallets.putAll(snapshot.wallets);
                if (snapshot.auction != null) data.auction.putAll(snapshot.auction);
                if (snapshot.clans != null) data.clans.putAll(snapshot.clans);
                if (snapshot.playerClans != null) data.playerClans.putAll(snapshot.playerClans);
                if (snapshot.clanInvites != null) data.clanInvites.putAll(snapshot.clanInvites);
                if (snapshot.relationships != null) data.relationships.putAll(snapshot.relationships);
                if (snapshot.clanRelations != null) data.clanRelations.putAll(snapshot.clanRelations);
                data.nextListingId = Math.max(1L, snapshot.nextListingId);
                data.populationCreated = snapshot.populationCreated;
                data.npcClansSeeded = snapshot.npcClansSeeded;
                data.offlineCursor = Math.max(0, snapshot.offlineCursor);
                data.socialCursor = Math.max(0, snapshot.socialCursor);
            }
            data.repairIndexes();
        } catch (RuntimeException exception) {
            SmartPlayersMod.LOGGER.error("Could not decode 100 Smart Players save data; starting with empty mod data.", exception);
        }
        return data;
    }

    private void repairIndexes() {
        profiles.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        for (Map.Entry<String, NpcProfile> entry : profiles.entrySet()) {
            NpcProfile profile = entry.getValue();
            profile.uuid = entry.getKey();
            if (profile.name == null || profile.name.isBlank()) profile.name = "Unknown";
            if (profile.inventory == null) profile.inventory = new LinkedHashMap<>();
            profile.inventory.entrySet().removeIf(item -> item.getKey() == null || item.getKey().isBlank()
                    || item.getValue() == null || item.getValue() <= 0);
            for (Map.Entry<String, Integer> item : profile.inventory.entrySet()) {
                item.setValue(Math.min(64 * 36, item.getValue()));
            }
            if (profile.clanId == null || !clans.containsKey(profile.clanId)) profile.clanId = "";
            if (profile.profession == null) profile.profession = "wanderer";
            if (profile.equippedTool == null) profile.equippedTool = "";
            if (profile.commandMode == null || !Set.of("autonomous", "follow", "guard", "stay").contains(profile.commandMode)) {
                profile.commandMode = "autonomous";
            }
            if (profile.commandPlayerId == null) profile.commandPlayerId = "";
            if (profile.lastAction == null) profile.lastAction = "idle";
            if (profile.deathCause == null) profile.deathCause = "";
            profile.commandRadius = clamp(profile.commandRadius, 2, 64);
            profile.health = clamp(profile.health, 0, 20);
            profile.hunger = clamp(profile.hunger, 0, 100);
            profile.coins = Math.max(0L, profile.coins);
        }

        clans.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        for (Map.Entry<String, NpcClan> entry : clans.entrySet()) {
            NpcClan clan = entry.getValue();
            if (clan.id == null || clan.id.isBlank()) clan.id = entry.getKey();
            if (clan.name == null || clan.name.isBlank()) clan.name = "Unnamed";
            if (clan.leaderId == null) clan.leaderId = "";
            if (clan.npcMembers == null) clan.npcMembers = new LinkedHashSet<>();
            if (clan.playerMembers == null) clan.playerMembers = new LinkedHashSet<>();
            clan.npcMembers.clear();
            clan.playerMembers.clear();
            clan.territoryRadius = clamp(clan.territoryRadius, 16, 512);
            clan.treasury = Math.max(0L, clan.treasury);
        }

        for (NpcProfile profile : profiles.values()) {
            if (profile.clanId.isBlank()) continue;
            NpcClan clan = clans.get(profile.clanId);
            if (clan != null) clan.npcMembers.add(profile.uuid);
        }

        playerClans.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null
                || !clans.containsKey(entry.getValue()) || clans.get(entry.getValue()).npcFounded);
        for (Map.Entry<String, String> entry : playerClans.entrySet()) {
            NpcClan clan = clans.get(entry.getValue());
            if (clan != null) clan.playerMembers.add(entry.getKey());
        }

        wallets.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        for (Map.Entry<String, Long> entry : wallets.entrySet()) {
            entry.setValue(Math.max(0L, Math.min(entry.getValue(), Long.MAX_VALUE / 2L)));
        }

        relationships.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        for (Map.Entry<String, Integer> entry : relationships.entrySet()) {
            entry.setValue(clamp(entry.getValue(), -100, 100));
        }

        clanRelations.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        for (Map.Entry<String, Integer> entry : clanRelations.entrySet()) {
            entry.setValue(clamp(entry.getValue(), -100, 100));
        }

        clanInvites.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null
                || !clans.containsKey(entry.getValue()) || clans.get(entry.getValue()).npcFounded
                || playerClans.containsKey(entry.getKey()));

        var clanIterator = clans.entrySet().iterator();
        while (clanIterator.hasNext()) {
            NpcClan clan = clanIterator.next().getValue();
            boolean validNpcLeader = clan.leaderId.startsWith("npc:")
                    && clan.npcMembers.contains(clan.leaderId.substring(4));
            boolean validPlayerLeader = clan.leaderId.startsWith("player:")
                    && clan.playerMembers.contains(clan.leaderId.substring(7));
            if (!validNpcLeader && !validPlayerLeader) {
                if (!clan.playerMembers.isEmpty()) clan.leaderId = "player:" + clan.playerMembers.iterator().next();
                else if (!clan.npcMembers.isEmpty()) clan.leaderId = "npc:" + clan.npcMembers.iterator().next();
                else clanIterator.remove();
            }
        }

        clanInvites.entrySet().removeIf(entry -> !clans.containsKey(entry.getValue()));
        clanRelations.keySet().removeIf(key -> {
            String[] ids = key.split("\\|", 2);
            return ids.length != 2 || !clans.containsKey(ids[0]) || !clans.containsKey(ids[1]);
        });
        nextListingId = Math.max(1L, nextListingId);
    }

    public void changed() {
        setDirty();
    }

    private static final class Snapshot {
        Map<String, NpcProfile> profiles = new LinkedHashMap<>();
        Map<String, Long> wallets = new LinkedHashMap<>();
        Map<Long, AuctionListing> auction = new LinkedHashMap<>();
        Map<String, NpcClan> clans = new LinkedHashMap<>();
        Map<String, String> playerClans = new LinkedHashMap<>();
        Map<String, String> clanInvites = new LinkedHashMap<>();
        Map<String, Integer> relationships = new LinkedHashMap<>();
        Map<String, Integer> clanRelations = new LinkedHashMap<>();
        long nextListingId = 1L;
        boolean populationCreated;
        boolean npcClansSeeded;
        int offlineCursor;
        int socialCursor;
    }
}
