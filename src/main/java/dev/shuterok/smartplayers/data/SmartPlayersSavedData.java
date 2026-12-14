package dev.shuterok.smartplayers.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.shuterok.smartplayers.SmartPlayersMod;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import com.mojang.serialization.Codec;

import java.util.LinkedHashMap;
import java.util.Map;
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
    public long nextListingId = 1L;
    public boolean populationCreated;
    public int offlineCursor;

    public SmartPlayersSavedData() {
    }

    public static SmartPlayersSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public NpcProfile profile(String uuid) {
        return profiles.get(uuid);
    }

    public long getBalance(UUID playerId) {
        return wallets.getOrDefault(playerId.toString(), 0L);
    }

    public void addBalance(UUID playerId, long amount) {
        String key = playerId.toString();
        wallets.put(key, Math.max(0L, getBalance(playerId) + amount));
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
        profile.coins = Math.max(0L, profile.coins + amount);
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

    public void changed() {
        setDirty();
    }

    private String toJson() {
        Snapshot snapshot = new Snapshot();
        snapshot.profiles = profiles;
        snapshot.wallets = wallets;
        snapshot.auction = auction;
        snapshot.nextListingId = nextListingId;
        snapshot.populationCreated = populationCreated;
        snapshot.offlineCursor = offlineCursor;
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
                data.nextListingId = Math.max(1L, snapshot.nextListingId);
                data.populationCreated = snapshot.populationCreated;
                data.offlineCursor = Math.max(0, snapshot.offlineCursor);
            }
        } catch (RuntimeException exception) {
            SmartPlayersMod.LOGGER.error("Could not decode 100 Smart Players save data; starting with empty mod data.", exception);
        }
        return data;
    }

    private static final class Snapshot {
        Map<String, NpcProfile> profiles = new LinkedHashMap<>();
        Map<String, Long> wallets = new LinkedHashMap<>();
        Map<Long, AuctionListing> auction = new LinkedHashMap<>();
        long nextListingId = 1L;
        boolean populationCreated;
        int offlineCursor;
    }
}
