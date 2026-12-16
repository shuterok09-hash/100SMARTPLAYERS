package dev.shuterok.smartplayers.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonParseException;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import java.lang.reflect.Type;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.SmartPlayersMod;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class SmartPlayersSavedData extends SavedData {
    private static final JsonDeserializer<Boolean> BOOLEAN_DESERIALIZER =
            (json, type, context) -> decodeBoolean(json);
    private static final Gson GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .registerTypeAdapter(Boolean.class, BOOLEAN_DESERIALIZER)
            .registerTypeAdapter(boolean.class, BOOLEAN_DESERIALIZER)
            .create();

    /**
     * NBT stores booleans as byte tags. Dynamic conversion through JsonOps exposes those
     * as numeric 0/1 primitives, while legacy JSON saves contain actual JSON booleans.
     */
    private static Boolean decodeBoolean(JsonElement json) {
        if (json == null || json.isJsonNull()) return false;
        if (json.isJsonPrimitive()) {
            JsonPrimitive primitive = json.getAsJsonPrimitive();
            if (primitive.isBoolean()) return primitive.getAsBoolean();
            if (primitive.isNumber()) {
                int value = primitive.getAsInt();
                if (value == 0) return false;
                if (value == 1) return true;
            }
        }
        throw new JsonParseException("Expected boolean or NBT byte 0/1, got " + json);
    }

    /**
     * Store the snapshot as structured NBT, not one giant UTF string. Minecraft's NBT
     * string format uses writeUTF and rejects strings above 65,535 encoded bytes.
     * The decoder also accepts the old string representation to preserve existing worlds.
     */
    public static final Codec<SmartPlayersSavedData> CODEC = Codec.PASSTHROUGH.xmap(
            SmartPlayersSavedData::fromDynamic,
            data -> new Dynamic<>(JsonOps.INSTANCE, JsonParser.parseString(data.toJson()))
    );

    private static SmartPlayersSavedData fromDynamic(Dynamic<?> dynamic) {
        var json = dynamic.convert(JsonOps.INSTANCE).getValue();
        String serialized = json != null && json.isJsonPrimitive()
                && json.getAsJsonPrimitive().isString()
                ? json.getAsString()
                : GSON.toJson(json);
        return fromJson(serialized);
    }

    public static final SavedDataType<SmartPlayersSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(SmartPlayersMod.MOD_ID, "server_state"),
            SmartPlayersSavedData::new,
            CODEC
    );

    public final Map<String, NpcProfile> profiles = new LinkedHashMap<>();
    public final Map<String, Long> wallets = new LinkedHashMap<>();
    public final Map<Long, AuctionListing> auction = new LinkedHashMap<>();
    /** Serialized item stacks reserved for players whose inventory was full at delivery time. */
    public final Map<String, List<String>> mailboxes = new LinkedHashMap<>();
    /** Completed trade, cancellation and expiration notices delivered when a player opens /ah mailbox. */
    public final Map<String, List<String>> mailboxMessages = new LinkedHashMap<>();
    /** Persistent rolling supply/demand history by item registry id. */
    public final Map<String, NpcMarketStat> marketStats = new LinkedHashMap<>();
    public final Map<String, NpcClan> clans = new LinkedHashMap<>();
    public final Map<String, String> playerClans = new LinkedHashMap<>();
    public final Map<String, String> pendingPlayerInvites = new LinkedHashMap<>();
    public final Map<String, Integer> relationships = new LinkedHashMap<>();
    public final Map<String, Integer> clanRelations = new LinkedHashMap<>();
    /** Shared finite natural-resource pools for virtual work in unloaded 64x64 regions. */
    public final Map<String, NpcResourcePool> resourcePools = new LinkedHashMap<>();
    /** Positions placed by entities, used to prevent mining rewards from being farmed by re-breaking builds. */
    public final Set<String> placedRewardBlocks = new LinkedHashSet<>();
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
        if (playerId == null || amount <= 0L) return;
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
        long settlementTax = amount / 20L;
        long personalCredit = amount - settlementTax;
        profile.coins = saturatingAdd(profile.coins, personalCredit, Long.MAX_VALUE / 2L);
        NpcClan clan = profile.clanId == null || profile.clanId.isBlank()
                ? null : clans.get(profile.clanId);
        if (clan != null && settlementTax > 0L) {
            clan.treasury = saturatingAdd(clan.treasury, settlementTax, Long.MAX_VALUE / 2L);
        } else {
            // Unaffiliated NPCs retain the full reward rather than burning coins into nowhere.
            profile.coins = saturatingAdd(profile.coins, settlementTax, Long.MAX_VALUE / 2L);
        }
        setDirty();
    }

    public void trackPlacedRewardBlock(String dimension, BlockPos position) {
        if (dimension == null || dimension.isBlank() || position == null) return;
        String key = placedBlockKey(dimension, position);
        if (!placedRewardBlocks.add(key)) return;
        while (placedRewardBlocks.size() > 100_000) {
            var iterator = placedRewardBlocks.iterator();
            if (!iterator.hasNext()) break;
            iterator.next();
            iterator.remove();
        }
        setDirty();
    }

    /** True when a player placed this block in the current world save. */
    public boolean isPlayerPlacedBlock(String dimension, BlockPos position) {
        if (dimension == null || dimension.isBlank() || position == null) return false;
        return placedRewardBlocks.contains(placedBlockKey(dimension, position));
    }

    /** Returns true once when a tracked placed block is broken, then removes the marker. */
    public boolean consumePlacedRewardBlock(String dimension, BlockPos position) {
        if (dimension == null || dimension.isBlank() || position == null) return false;
        boolean removed = placedRewardBlocks.remove(placedBlockKey(dimension, position));
        if (removed) setDirty();
        return removed;
    }

    private static String placedBlockKey(String dimension, BlockPos position) {
        return dimension + "|" + position.getX() + "|" + position.getY() + "|" + position.getZ();
    }

    public long createListing(String sellerUuid, String sellerName, String stackData, long price) {
        return createListing(sellerUuid, sellerName, stackData, price, 0L, 0L, "", 0L);
    }

    public long createListing(String sellerUuid, String sellerName, String stackData, long price,
                              long now, long lifetimeTicks, String sellerClanId, long listingFeePaid) {
        if (sellerUuid == null || sellerUuid.isBlank() || stackData == null || stackData.isBlank()
                || price <= 0L) return -1L;
        long id = nextListingId++;
        long expiresAt = lifetimeTicks > 0L
                ? saturatingAdd(Math.max(0L, now), lifetimeTicks, Long.MAX_VALUE / 2L) : 0L;
        auction.put(id, new AuctionListing(id, sellerUuid, sellerName, stackData, price,
                now, expiresAt, sellerClanId, listingFeePaid));
        setDirty();
        return id;
    }

    public AuctionListing removeListing(long id) {
        AuctionListing removed = auction.remove(id);
        if (removed != null) setDirty();
        return removed;
    }

    public boolean addMailboxItem(String playerUuid, String serializedStack) {
        if (playerUuid == null || playerUuid.isBlank()
                || serializedStack == null || serializedStack.isBlank()) return false;
        List<String> inbox = mailboxes.computeIfAbsent(playerUuid, ignored -> new ArrayList<>());
        if (inbox.size() >= 256) return false;
        inbox.add(serializedStack);
        setDirty();
        return true;
    }

    public List<String> mailboxItems(String playerUuid) {
        List<String> inbox = mailboxes.get(playerUuid);
        return inbox == null ? List.of() : List.copyOf(inbox);
    }

    public String removeMailboxItem(String playerUuid, int index) {
        List<String> inbox = mailboxes.get(playerUuid);
        if (inbox == null || index < 0 || index >= inbox.size()) return null;
        String removed = inbox.remove(index);
        if (inbox.isEmpty()) mailboxes.remove(playerUuid);
        setDirty();
        return removed;
    }

    public boolean replaceMailboxItem(String playerUuid, int index, String serializedStack) {
        List<String> inbox = mailboxes.get(playerUuid);
        if (inbox == null || index < 0 || index >= inbox.size()
                || serializedStack == null || serializedStack.isBlank()) return false;
        inbox.set(index, serializedStack);
        setDirty();
        return true;
    }

    public boolean addMailboxMessage(String ownerUuid, String message) {
        if (ownerUuid == null || ownerUuid.isBlank() || message == null || message.isBlank()) return false;
        List<String> inbox = mailboxMessages.computeIfAbsent(ownerUuid, ignored -> new ArrayList<>());
        if (inbox.size() >= 128) return false;
        String clean = message.length() > 240 ? message.substring(0, 240) : message;
        inbox.add(clean);
        setDirty();
        return true;
    }

    public List<String> mailboxMessages(String ownerUuid) {
        List<String> messages = mailboxMessages.get(ownerUuid);
        return messages == null ? List.of() : List.copyOf(messages);
    }

    public List<String> drainMailboxMessages(String ownerUuid) {
        List<String> messages = mailboxMessages.remove(ownerUuid);
        if (messages == null || messages.isEmpty()) return List.of();
        setDirty();
        return List.copyOf(messages);
    }

    public NpcClan createNpcClan(String name, String leaderUuid, int x, int y, int z, long tick) {
        NpcProfile leader = profiles.get(leaderUuid);
        if (leader == null || !leader.alive) return null;
        if (leader.clanId != null && !leader.clanId.isBlank()) removeNpcFromClan(leaderUuid);
        String id = UUID.randomUUID().toString();
        NpcClan clan = new NpcClan(id, normalizeClanName(name), "npc:" + leaderUuid,
                true, x, y, z, tick);
        clan.npcMembers.add(leaderUuid);
        clans.put(id, clan);
        leader.clanId = id;
        setDirty();
        return clan;
    }

    public NpcClan createPlayerClan(String name, UUID playerId, int x, int y, int z, long tick) {
        return createPlayerClan(name, playerId, x, y, z, tick, "minecraft:overworld");
    }

    public NpcClan createPlayerClan(String name, UUID playerId, int x, int y, int z,
                                    long tick, String dimension) {
        if (playerClans.containsKey(playerId.toString())) return null;
        String id = UUID.randomUUID().toString();
        NpcClan clan = new NpcClan(id, normalizeClanName(name), "player:" + playerId,
                false, x, y, z, tick);
        clan.dimension = dimension == null || dimension.isBlank() ? "minecraft:overworld" : dimension;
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

    public void markNpcDead(String npcUuid, String cause) {
        NpcProfile profile = profiles.get(npcUuid);
        long now = profile == null ? 0L : Math.max(0L, profile.lastSimTick);
        markNpcDead(npcUuid, cause, now);
    }

    /** Records one death, snapshots its drops and schedules the same persistent NPC to return. */
    public void markNpcDead(String npcUuid, String cause, long now) {
        NpcProfile profile = profiles.get(npcUuid);
        if (profile == null || !profile.alive) return;

        profile.deathX = profile.x;
        profile.deathY = profile.y;
        profile.deathZ = profile.z;
        profile.deathDimensionId = profile.dimensionId == null || profile.dimensionId.isBlank()
                ? "minecraft:overworld" : profile.dimensionId;
        profile.deathPositionSaved = true;
        profile.deathClanId = profile.clanId == null ? "" : profile.clanId;

        // Snapshot the old life before clearing its inventory. New-life items must never
        // be mixed into a delayed death-drop queue when the old chunk is still unloaded.
        profile.pendingDeathInventory = new LinkedHashMap<>(profile.inventory);
        profile.inventory.clear();
        profile.pendingDeathInventoryStacks = new ArrayList<>();
        if (profile.richInventory != null) {
            for (NpcStoredStack stack : profile.richInventory) {
                if (stack != null && stack.isValid()) profile.pendingDeathInventoryStacks.add(stack.copy());
            }
            profile.richInventory.clear();
        }
        profile.pendingDeathTool = profile.equippedTool == null ? "" : profile.equippedTool;
        profile.pendingDeathToolData = profile.equippedToolData == null ? "" : profile.equippedToolData;
        profile.pendingDeathToolDamage = profile.equippedToolDamage;
        profile.equippedTool = "";
        profile.equippedToolData = "";
        profile.equippedToolDamage = 0;

        profile.pendingDeathHelmet = profile.helmet == null ? "" : profile.helmet;
        profile.pendingDeathChestplate = profile.chestplate == null ? "" : profile.chestplate;
        profile.pendingDeathLeggings = profile.leggings == null ? "" : profile.leggings;
        profile.pendingDeathBoots = profile.boots == null ? "" : profile.boots;
        profile.pendingDeathHelmetData = profile.helmetData == null ? "" : profile.helmetData;
        profile.pendingDeathChestplateData = profile.chestplateData == null ? "" : profile.chestplateData;
        profile.pendingDeathLeggingsData = profile.leggingsData == null ? "" : profile.leggingsData;
        profile.pendingDeathBootsData = profile.bootsData == null ? "" : profile.bootsData;
        profile.pendingDeathHelmetDamage = profile.helmetDamage;
        profile.pendingDeathChestplateDamage = profile.chestplateDamage;
        profile.pendingDeathLeggingsDamage = profile.leggingsDamage;
        profile.pendingDeathBootsDamage = profile.bootsDamage;
        profile.helmet = "";
        profile.chestplate = "";
        profile.leggings = "";
        profile.boots = "";
        profile.helmetData = "";
        profile.chestplateData = "";
        profile.leggingsData = "";
        profile.bootsData = "";
        profile.helmetDamage = 0;
        profile.chestplateDamage = 0;
        profile.leggingsDamage = 0;
        profile.bootsDamage = 0;

        profile.alive = false;
        profile.health = 0;
        profile.deaths++;
        profile.deathCause = cause == null ? "unknown" : cause;
        profile.activeTask = "idle";
        profile.activeTaskSince = 0L;
        profile.activeTaskDeadline = 0L;
        if (profile.taskCooldowns != null) profile.taskCooldowns.clear();
        if (profile.taskFailures != null) profile.taskFailures.clear();
        profile.pendingDeathDrops = !profile.pendingDeathInventory.isEmpty()
                || !profile.pendingDeathInventoryStacks.isEmpty()
                || !profile.pendingDeathTool.isBlank()
                || !profile.pendingDeathHelmet.isBlank()
                || !profile.pendingDeathChestplate.isBlank()
                || !profile.pendingDeathLeggings.isBlank()
                || !profile.pendingDeathBoots.isBlank();
        profile.respawnAtTick = "invalid UUID".equals(profile.deathCause)
                ? 0L : dev.shuterok.smartplayers.sim.NpcRespawnManager.deadline(now);
        profile.lastAction = "died";
        removeNpcFromClan(npcUuid);
        setDirty();
    }

    public void removeNpcFromClan(String npcUuid) {
        NpcProfile profile = profiles.get(npcUuid);
        if (profile == null) return;
        NpcClan previous = clans.get(profile.clanId);
        if (previous != null) {
            previous.npcMembers.remove(npcUuid);
            if (previous.isEmpty()) {
                clans.remove(previous.id);
                removeClanReferences(previous.id);
            }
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
        if (clan == null || npc == null || !npc.alive) return false;
        if (!npc.clanId.equals(clan.id)
                && relationship(npc.uuid, playerId.toString()) < 30) return false;
        return addNpcToClan(npcUuid, clan.id);
    }

    public boolean invitePlayerToClan(UUID leaderId, UUID invitedId) {
        NpcClan clan = playerClan(leaderId);
        if (clan == null || clan.npcFounded || !clan.isPlayerLeader(leaderId.toString())) return false;
        if (clan.playerMembers.contains(invitedId.toString())) return true;
        if (playerClans.containsKey(invitedId.toString())) return false;
        clan.playerMembers.add(invitedId.toString());
        playerClans.put(invitedId.toString(), clan.id);
        setDirty();
        return true;
    }


    public boolean createPlayerInvite(UUID inviterId, UUID inviteeId) {
        NpcClan clan = playerClan(inviterId);
        if (clan == null || clan.npcFounded || !clan.isPlayerLeader(inviterId.toString())
                || inviterId.equals(inviteeId) || playerClans.containsKey(inviteeId.toString())) return false;
        pendingPlayerInvites.put(inviteeId.toString(), clan.id);
        setDirty();
        return true;
    }

    public NpcClan acceptPlayerInvite(UUID inviteeId) {
        String invitee = inviteeId.toString();
        if (playerClans.containsKey(invitee)) {
            if (pendingPlayerInvites.remove(invitee) != null) setDirty();
            return null;
        }
        String clanId = pendingPlayerInvites.remove(invitee);
        NpcClan clan = clans.get(clanId);
        if (clan == null || clan.npcFounded) {
            setDirty();
            return null;
        }
        clan.playerMembers.add(invitee);
        playerClans.put(invitee, clan.id);
        setDirty();
        return clan;
    }

    public void declinePlayerInvite(UUID inviteeId) {
        if (pendingPlayerInvites.remove(inviteeId.toString()) != null) setDirty();
    }

    public boolean transferClanLeadership(UUID leaderId, UUID successorId) {
        return transferPlayerLeadership(leaderId, successorId);
    }

    public static long saturatingAdd(long value, long delta, long maximum) {
        long max = Math.max(0L, maximum);
        long current = Math.max(0L, Math.min(value, max));
        if (delta <= 0L) return current;
        if (delta >= max - current) return max;
        return current + delta;
    }

    public boolean transferPlayerLeadership(UUID leaderId, UUID successorId) {
        NpcClan clan = playerClan(leaderId);
        if (clan == null || !clan.isPlayerLeader(leaderId.toString())) return false;
        if (leaderId.equals(successorId) || !clan.playerMembers.contains(successorId.toString())) return false;
        clan.leaderId = "player:" + successorId;
        setDirty();
        return true;
    }

    public boolean removePlayerFromClan(UUID actorId, UUID targetId) {
        NpcClan clan = playerClan(actorId);
        if (clan == null || !clan.isPlayerLeader(actorId.toString())) return false;
        if (actorId.equals(targetId) || !clan.playerMembers.contains(targetId.toString())) return false;
        removePlayerFromClan(targetId);
        return true;
    }

    public void removePlayerFromClan(UUID playerId) {
        String playerKey = playerId.toString();
        pendingPlayerInvites.remove(playerKey);
        String clanId = playerClans.remove(playerKey);
        NpcClan clan = clans.get(clanId);
        if (clan != null) {
            clan.playerMembers.remove(playerKey);
            if (clan.isEmpty()) {
                clans.remove(clan.id);
                removeClanReferences(clan.id);
            }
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
        for (NpcProfile profile : profiles.values()) {
            if (clanId.equals(profile.clanId)) profile.clanId = "";
        }
        playerClans.entrySet().removeIf(entry -> clanId.equals(entry.getValue()));
        removeClanReferences(clanId);
        setDirty();
    }

    private void removeClanReferences(String clanId) {
        pendingPlayerInvites.entrySet().removeIf(entry -> clanId.equals(entry.getValue()));
        clanRelations.keySet().removeIf(key -> key.startsWith(clanId + "|") || key.endsWith("|" + clanId));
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

        // A declared war or a severe personal feud overrides the old starter-group friendship.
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

    private String toJson() {
        Snapshot snapshot = new Snapshot();
        snapshot.profiles = profiles;
        snapshot.wallets = wallets;
        snapshot.auction = auction;
        snapshot.mailboxes = mailboxes;
        snapshot.mailboxMessages = mailboxMessages;
        snapshot.marketStats = marketStats;
        snapshot.clans = clans;
        snapshot.playerClans = playerClans;
        snapshot.pendingPlayerInvites = pendingPlayerInvites;
        snapshot.relationships = relationships;
        snapshot.clanRelations = clanRelations;
        snapshot.resourcePools = resourcePools;
        snapshot.placedRewardBlocks = placedRewardBlocks;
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
                if (snapshot.mailboxes != null) {
                    snapshot.mailboxes.forEach((owner, items) -> {
                        if (owner != null && !owner.isBlank() && items != null) {
                            data.mailboxes.put(owner, new ArrayList<>(items));
                        }
                    });
                }
                if (snapshot.mailboxMessages != null) {
                    snapshot.mailboxMessages.forEach((owner, messages) -> {
                        if (owner != null && !owner.isBlank() && messages != null) {
                            data.mailboxMessages.put(owner, new ArrayList<>(messages));
                        }
                    });
                }
                if (snapshot.marketStats != null) data.marketStats.putAll(snapshot.marketStats);
                if (snapshot.clans != null) data.clans.putAll(snapshot.clans);
                if (snapshot.playerClans != null) data.playerClans.putAll(snapshot.playerClans);
                if (snapshot.pendingPlayerInvites != null) data.pendingPlayerInvites.putAll(snapshot.pendingPlayerInvites);
                if (snapshot.relationships != null) data.relationships.putAll(snapshot.relationships);
                if (snapshot.clanRelations != null) data.clanRelations.putAll(snapshot.clanRelations);
                if (snapshot.resourcePools != null) data.resourcePools.putAll(snapshot.resourcePools);
                if (snapshot.placedRewardBlocks != null) data.placedRewardBlocks.addAll(snapshot.placedRewardBlocks);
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

    void repairIndexes() {
        profiles.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        for (Map.Entry<String, NpcProfile> entry : profiles.entrySet()) {
            NpcProfile profile = entry.getValue();
            profile.uuid = entry.getKey();
            if (profile.name == null || profile.name.isBlank()) profile.name = "Unknown";
            if (profile.dimensionId == null || profile.dimensionId.isBlank()) {
                profile.dimensionId = "minecraft:overworld";
            }
            if (profile.deathDimensionId == null || profile.deathDimensionId.isBlank()) {
                profile.deathDimensionId = profile.dimensionId;
            }
            if (profile.homeDimensionId == null || profile.homeDimensionId.isBlank()) {
                profile.homeDimensionId = profile.dimensionId;
            }
            if (profile.inventory == null) profile.inventory = new LinkedHashMap<>();
            if (profile.storageInventory == null) profile.storageInventory = new LinkedHashMap<>();
            profile.storageInventory.entrySet().removeIf(item -> item.getKey() == null || item.getKey().isBlank()
                    || item.getValue() == null || item.getValue() <= 0);
            profile.storageInventory.replaceAll((item, count) -> Math.min(64 * 36, count));
            profile.inventory.entrySet().removeIf(item -> item.getKey() == null || item.getKey().isBlank()
                    || item.getValue() == null || item.getValue() <= 0);
            profile.inventory.replaceAll((item, count) -> Math.min(NpcProfile.MAX_INVENTORY_ITEMS, count));
            if (profile.richInventory == null) profile.richInventory = new ArrayList<>();
            if (profile.pendingDeathInventoryStacks == null) profile.pendingDeathInventoryStacks = new ArrayList<>();
            profile.richInventory.removeIf(stack -> stack == null || !stack.isValid());
            profile.pendingDeathInventoryStacks.removeIf(stack -> stack == null || !stack.isValid());
            if (profile.equippedToolData == null) profile.equippedToolData = "";
            if (profile.structureSites == null) profile.structureSites = new LinkedHashMap<>();
            if (profile.pendingDeathInventory == null) profile.pendingDeathInventory = new LinkedHashMap<>();
            if (profile.taskCooldowns == null) profile.taskCooldowns = new LinkedHashMap<>();
            if (profile.taskFailures == null) profile.taskFailures = new LinkedHashMap<>();
            if (profile.treeHarvestDimensionId == null) profile.treeHarvestDimensionId = "";
            profile.treeHarvestLastProgressTick = Math.max(0L, profile.treeHarvestLastProgressTick);
            if (profile.treeHarvestQueue == null) profile.treeHarvestQueue = new ArrayList<>();
            profile.treeHarvestQueue.removeIf(java.util.Objects::isNull);
            while (profile.treeHarvestQueue.size() > 1_024) {
                profile.treeHarvestQueue.removeLast();
            }
            if (profile.treeHarvestQueue.isEmpty()) {
                profile.treeHarvestActive = false;
                profile.treeHarvestRootX = 0;
                profile.treeHarvestRootY = 0;
                profile.treeHarvestRootZ = 0;
                profile.treeHarvestDimensionId = "";
                profile.treeHarvestLastProgressTick = 0L;
            }
            if (profile.explorationVisitTicks == null) profile.explorationVisitTicks = new LinkedHashMap<>();
            profile.explorationVisitTicks.entrySet().removeIf(visit -> visit.getKey() == null
                    || visit.getKey().isBlank() || visit.getValue() == null || visit.getValue() < 0L);
            while (profile.explorationVisitTicks.size() > 32) {
                String oldest = profile.explorationVisitTicks.entrySet().stream()
                        .min(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
                if (oldest == null) break;
                profile.explorationVisitTicks.remove(oldest);
            }
            if (profile.strategicGoal == null || profile.strategicGoal.length() > 64) profile.strategicGoal = "";
            profile.strategicGoalSinceTick = Math.max(0L, profile.strategicGoalSinceTick);
            profile.virtualFurnaceSmeltItemsRemaining = Math.max(0,
                    Math.min(8, profile.virtualFurnaceSmeltItemsRemaining));
            if (profile.explorationTargetDimension == null) profile.explorationTargetDimension = "";
            profile.explorationTargetExpiresAt = Math.max(0L, profile.explorationTargetExpiresAt);
            profile.explorationNextScanTick = Math.max(0L, profile.explorationNextScanTick);
            if (profile.activeTask == null || profile.activeTask.isBlank()) profile.activeTask = "idle";
            profile.taskCooldowns.entrySet().removeIf(task -> task.getKey() == null || task.getKey().isBlank()
                    || task.getValue() == null || task.getValue() <= 0L);
            profile.taskFailures.entrySet().removeIf(task -> task.getKey() == null || task.getKey().isBlank()
                    || task.getValue() == null || task.getValue() <= 0);
            profile.taskFailures.replaceAll((task, failures) -> Math.min(10, failures));
            if (profile.combatTargetId == null) profile.combatTargetId = "";
            if (!Float.isFinite(profile.combatTargetHealth)) profile.combatTargetHealth = -1.0F;
            profile.combatLastProgressTick = Math.max(0L, profile.combatLastProgressTick);
            profile.experiencePoints = Math.max(0L, Math.min(1_000_000_000L, profile.experiencePoints));
            profile.lastThreatTick = Math.max(0L, profile.lastThreatTick);
            profile.constructionClearingProgress = Math.max(0, profile.constructionClearingProgress);
            Map<String, Integer> sanitizedDeathInventory = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> item : profile.pendingDeathInventory.entrySet()) {
                if (item.getKey() == null || item.getKey().isBlank()
                        || item.getValue() == null || item.getValue() <= 0) continue;
                sanitizedDeathInventory.put(item.getKey(), Math.min(64 * 36, item.getValue()));
            }
            profile.pendingDeathInventory = sanitizedDeathInventory;
            if (profile.pendingDeathTool == null) profile.pendingDeathTool = "";
            if (profile.pendingDeathToolData == null) profile.pendingDeathToolData = "";
            if (profile.pendingDeathHelmet == null) profile.pendingDeathHelmet = "";
            if (profile.pendingDeathChestplate == null) profile.pendingDeathChestplate = "";
            if (profile.pendingDeathLeggings == null) profile.pendingDeathLeggings = "";
            if (profile.pendingDeathBoots == null) profile.pendingDeathBoots = "";
            if (profile.pendingDeathHelmetData == null) profile.pendingDeathHelmetData = "";
            if (profile.pendingDeathChestplateData == null) profile.pendingDeathChestplateData = "";
            if (profile.pendingDeathLeggingsData == null) profile.pendingDeathLeggingsData = "";
            if (profile.pendingDeathBootsData == null) profile.pendingDeathBootsData = "";
            if (profile.helmetData == null) profile.helmetData = "";
            if (profile.chestplateData == null) profile.chestplateData = "";
            if (profile.leggingsData == null) profile.leggingsData = "";
            if (profile.bootsData == null) profile.bootsData = "";
            if (profile.achievements == null) profile.achievements = new LinkedHashSet<>();
            if (profile.homeBuilt && profile.homeTier <= 0 && !profile.homeFurnished) {
                // Legacy nine-log shelters have a 1x1 interior. Treat them as obsolete
                // so the NPC can save toward a new spacious home instead of furnishing a
                // floor plan that physically cannot hold the required furniture.
                profile.homeFurnished = true;
            }
            if (profile.shearsDamage < 0 || profile.shearsDamage >= 238) profile.shearsDamage = 0;
            if (profile.deathClanId == null) profile.deathClanId = "";
            if (profile.respawnAtTick < 0L) profile.respawnAtTick = 0L;
            // Old dead profiles had no separate death-coordinate fields. Their last saved
            // profile coordinates are the best available return point, even when inventory is empty.
            if (!profile.alive && !profile.deathPositionSaved) {
                profile.deathX = profile.x;
                profile.deathY = profile.y;
                profile.deathZ = profile.z;
                profile.deathPositionSaved = true;
            }
            if (profile.pendingDeathTool == null) profile.pendingDeathTool = "";
            if (profile.pendingDeathHelmet == null) profile.pendingDeathHelmet = "";
            if (profile.pendingDeathChestplate == null) profile.pendingDeathChestplate = "";
            if (profile.pendingDeathLeggings == null) profile.pendingDeathLeggings = "";
            if (profile.pendingDeathBoots == null) profile.pendingDeathBoots = "";
            if (profile.pendingDeathDrops && profile.deathX == 0 && profile.deathY == 0 && profile.deathZ == 0) {
                profile.deathX = profile.x;
                profile.deathY = profile.y;
                profile.deathZ = profile.z;
            }

            // Migrate pre-respawn saves: previously dead identities were never scheduled to return.
            if (!profile.alive && profile.respawnAtTick == 0L
                    && !"invalid UUID".equals(profile.deathCause)) {
                profile.respawnAtTick = 1L;
            }

            // Migrate death queues written by versions which kept drops in the live inventory.
            if (profile.pendingDeathDrops && profile.pendingDeathInventory.isEmpty()) {
                profile.pendingDeathInventory.putAll(profile.inventory);
                profile.inventory.clear();
                if (profile.pendingDeathTool == null || profile.pendingDeathTool.isBlank()) {
                    profile.pendingDeathTool = profile.equippedTool == null ? "" : profile.equippedTool;
                    profile.pendingDeathToolDamage = profile.equippedToolDamage;
                    profile.equippedTool = "";
                    profile.equippedToolDamage = 0;
                }
                if (profile.pendingDeathHelmet == null || profile.pendingDeathHelmet.isBlank()) {
                    profile.pendingDeathHelmet = profile.helmet == null ? "" : profile.helmet;
                    profile.pendingDeathHelmetDamage = profile.helmetDamage;
                    profile.helmet = "";
                    profile.helmetDamage = 0;
                }
                if (profile.pendingDeathChestplate == null || profile.pendingDeathChestplate.isBlank()) {
                    profile.pendingDeathChestplate = profile.chestplate == null ? "" : profile.chestplate;
                    profile.pendingDeathChestplateDamage = profile.chestplateDamage;
                    profile.chestplate = "";
                    profile.chestplateDamage = 0;
                }
                if (profile.pendingDeathLeggings == null || profile.pendingDeathLeggings.isBlank()) {
                    profile.pendingDeathLeggings = profile.leggings == null ? "" : profile.leggings;
                    profile.pendingDeathLeggingsDamage = profile.leggingsDamage;
                    profile.leggings = "";
                    profile.leggingsDamage = 0;
                }
                if (profile.pendingDeathBoots == null || profile.pendingDeathBoots.isBlank()) {
                    profile.pendingDeathBoots = profile.boots == null ? "" : profile.boots;
                    profile.pendingDeathBootsDamage = profile.bootsDamage;
                    profile.boots = "";
                    profile.bootsDamage = 0;
                }
            }
            Map<String, Integer> sanitizedInventory = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> item : profile.inventory.entrySet()) {
                if (item.getKey() == null || item.getKey().isBlank()
                        || item.getValue() == null || item.getValue() <= 0) continue;
                sanitizedInventory.put(item.getKey(), Math.min(64 * 36, item.getValue()));
            }
            profile.inventory = sanitizedInventory;
            if (profile.clanId == null || !clans.containsKey(profile.clanId) || !profile.alive) profile.clanId = "";
            if (profile.profession == null) profile.profession = "wanderer";
            if (profile.equippedTool == null) profile.equippedTool = "";
            if (profile.equippedTool.isBlank()) profile.equippedToolDamage = 0;
            else profile.equippedToolDamage = Math.max(0,
                    Math.min(profile.equippedToolDamage,
                            Math.max(0, dev.shuterok.smartplayers.sim.NpcToolCrafting.maxDurability(profile.equippedTool) - 1)));
            profile.helmet = profile.helmet == null ? "" : profile.helmet;
            profile.chestplate = profile.chestplate == null ? "" : profile.chestplate;
            profile.leggings = profile.leggings == null ? "" : profile.leggings;
            profile.boots = profile.boots == null ? "" : profile.boots;
            profile.helmetDamage = clampArmorDamage(profile.helmet, profile.helmetDamage);
            profile.chestplateDamage = clampArmorDamage(profile.chestplate, profile.chestplateDamage);
            profile.leggingsDamage = clampArmorDamage(profile.leggings, profile.leggingsDamage);
            profile.bootsDamage = clampArmorDamage(profile.boots, profile.bootsDamage);
            if (profile.commandMode == null || !Set.of("autonomous", "follow", "guard", "stay").contains(profile.commandMode)) {
                profile.commandMode = "autonomous";
            }
            if (profile.commandPlayerId == null) profile.commandPlayerId = "";
            if (profile.lastAction == null) profile.lastAction = "idle";
            if (profile.deathCause == null) profile.deathCause = "";
            if (profile.biomeId == null || profile.biomeId.isBlank()) profile.biomeId = "minecraft:plains";
            profile.commandRadius = clamp(profile.commandRadius, 2, 64);
            if (profile.lastStarvationTick <= 0L) profile.lastStarvationTick = -1L;
            profile.health = clamp(profile.health, 0, 20);
            profile.hunger = clamp(profile.hunger, 0, 100);
            profile.coins = Math.max(0L, Math.min(profile.coins, Long.MAX_VALUE / 2L));
            if (profile.economicGoal == null || profile.economicGoal.isBlank()) {
                profile.economicGoal = "survival_reserve";
            }
            if (profile.economicGoal.length() > 64) profile.economicGoal = "survival_reserve";
            profile.economicGoalTargetCoins = Math.max(0L,
                    Math.min(profile.economicGoalTargetCoins, 1_000_000_000L));
            profile.economicReserveCoins = Math.max(5L,
                    Math.min(profile.economicReserveCoins, 1_000_000_000L));
            profile.economicPlanUpdatedTick = Math.max(0L, profile.economicPlanUpdatedTick);
        }

        mailboxMessages.entrySet().removeIf(entry -> entry.getKey() == null || entry.getKey().isBlank()
                || entry.getValue() == null);
        mailboxMessages.values().forEach(messages -> {
            messages.removeIf(message -> message == null || message.isBlank());
            while (messages.size() > 128) messages.remove(0);
        });
        marketStats.entrySet().removeIf(entry -> entry.getKey() == null || entry.getKey().isBlank()
                || entry.getValue() == null);
        for (NpcMarketStat stat : marketStats.values()) {
            stat.supplyUnits = Math.max(0L, Math.min(1_000_000_000L, stat.supplyUnits));
            stat.demandUnits = Math.max(0L, Math.min(1_000_000_000L, stat.demandUnits));
            stat.tradedUnits = Math.max(0L, Math.min(1_000_000_000L, stat.tradedUnits));
            stat.lastUpdatedTick = Math.max(0L, stat.lastUpdatedTick);
            stat.lastTradeTick = Math.max(0L, stat.lastTradeTick);
        }
        auction.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null
                || entry.getValue().sellerUuid == null || entry.getValue().sellerUuid.isBlank()
                || entry.getValue().stackData == null || entry.getValue().stackData.isBlank()
                || entry.getValue().price <= 0L);
        for (Map.Entry<Long, AuctionListing> entry : auction.entrySet()) {
            AuctionListing listing = entry.getValue();
            listing.id = entry.getKey();
            if (listing.sellerName == null || listing.sellerName.isBlank()) listing.sellerName = "Unknown";
            if (listing.sellerClanId == null) listing.sellerClanId = "";
            listing.createdAtTick = Math.max(0L, listing.createdAtTick);
            listing.expiresAtTick = Math.max(0L, listing.expiresAtTick);
            listing.listingFeePaid = Math.max(0L, listing.listingFeePaid);
        }
        clans.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        for (Map.Entry<String, NpcClan> entry : clans.entrySet()) {
            NpcClan clan = entry.getValue();
            if (clan.id == null || clan.id.isBlank()) clan.id = entry.getKey();
            if (clan.name == null || clan.name.isBlank()) clan.name = "Unnamed";
            if (clan.leaderId == null) clan.leaderId = "";
            if (clan.dimension == null || clan.dimension.isBlank()) clan.dimension = "minecraft:overworld";
            if (clan.npcMembers == null) clan.npcMembers = new LinkedHashSet<>();
            else clan.npcMembers.clear();
            if (clan.playerMembers == null) clan.playerMembers = new LinkedHashSet<>();
            else clan.playerMembers.clear();
            if (clan.sharedInventory == null) clan.sharedInventory = new LinkedHashMap<>();
            clan.sharedInventory.entrySet().removeIf(item -> item.getKey() == null || item.getKey().isBlank()
                    || item.getValue() == null || item.getValue() <= 0);
            clan.sharedInventory.replaceAll((item, count) -> Math.min(64 * 36, count));
            if (clan.tradeRelations == null) clan.tradeRelations = new LinkedHashMap<>();
            clan.tradeRelations.entrySet().removeIf(relation -> relation.getKey() == null
                    || relation.getKey().isBlank() || relation.getValue() == null);
            clan.tradeRelations.replaceAll((partner, relation) -> clamp(relation, 0, 100));
            clan.territoryRadius = clan.territoryRadius <= 0
                    ? 96 : clamp(clan.territoryRadius, 16, 512);
            clan.treasury = Math.max(0L, Math.min(clan.treasury, Long.MAX_VALUE / 2L));
        }

        // NPC profile clanId is the canonical membership record; rebuild clan member indexes from it.
        for (NpcProfile profile : profiles.values()) {
            if (profile.clanId.isBlank()) continue;
            NpcClan clan = clans.get(profile.clanId);
            if (clan != null && profile.alive) clan.npcMembers.add(profile.uuid);
            else profile.clanId = "";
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

        resourcePools.entrySet().removeIf(entry -> entry.getKey() == null || entry.getKey().isBlank()
                || entry.getValue() == null);
        for (NpcResourcePool pool : resourcePools.values()) {
            pool.stock = Math.max(0, Math.min(4096, pool.stock));
            pool.lastRegrowTick = Math.max(0L, pool.lastRegrowTick);
        }
        while (resourcePools.size() > 100_000) {
            var iterator = resourcePools.keySet().iterator();
            if (!iterator.hasNext()) break;
            iterator.next();
            iterator.remove();
        }

        placedRewardBlocks.removeIf(key -> key == null || key.isBlank());
        while (placedRewardBlocks.size() > 100_000) {
            var iterator = placedRewardBlocks.iterator();
            if (!iterator.hasNext()) break;
            iterator.next();
            iterator.remove();
        }

        pendingPlayerInvites.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null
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

        pendingPlayerInvites.entrySet().removeIf(entry -> !clans.containsKey(entry.getValue()));
        clanRelations.keySet().removeIf(key -> {
            String[] ids = key.split("\\|", 2);
            return ids.length != 2 || !clans.containsKey(ids[0]) || !clans.containsKey(ids[1]);
        });
        auction.entrySet().removeIf(entry -> entry.getKey() == null || entry.getValue() == null);
        mailboxes.entrySet().removeIf(entry -> entry.getKey() == null || entry.getKey().isBlank()
                || entry.getValue() == null);
        for (Map.Entry<String, List<String>> entry : mailboxes.entrySet()) {
            List<String> sanitized = entry.getValue().stream()
                    .filter(value -> value != null && !value.isBlank())
                    .limit(256)
                    .toList();
            entry.setValue(new ArrayList<>(sanitized));
        }
        mailboxes.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        nextListingId = Math.max(1L, nextListingId);
        offlineCursor = Math.max(0, offlineCursor);
        socialCursor = Math.max(0, socialCursor);
    }

    private static int clampArmorDamage(String itemId, int damage) {
        if (itemId == null || itemId.isBlank()) return 0;
        return Math.max(0, Math.min(damage,
                Math.max(0, dev.shuterok.smartplayers.sim.NpcArmorCrafting.maxDurability(itemId) - 1)));
    }

    public void changed() {
        setDirty();
    }

    private static final class Snapshot {
        Map<String, NpcProfile> profiles = new LinkedHashMap<>();
        Map<String, Long> wallets = new LinkedHashMap<>();
        Map<Long, AuctionListing> auction = new LinkedHashMap<>();
        Map<String, List<String>> mailboxes = new LinkedHashMap<>();
        Map<String, List<String>> mailboxMessages = new LinkedHashMap<>();
        Map<String, NpcMarketStat> marketStats = new LinkedHashMap<>();
        Map<String, NpcClan> clans = new LinkedHashMap<>();
        Map<String, String> playerClans = new LinkedHashMap<>();
        Map<String, String> pendingPlayerInvites = new LinkedHashMap<>();
        Map<String, Integer> relationships = new LinkedHashMap<>();
        Map<String, Integer> clanRelations = new LinkedHashMap<>();
        Map<String, NpcResourcePool> resourcePools = new LinkedHashMap<>();
        Set<String> placedRewardBlocks = new LinkedHashSet<>();
        long nextListingId = 1L;
        boolean populationCreated;
        boolean npcClansSeeded;
        int offlineCursor;
        int socialCursor;
    }
}
