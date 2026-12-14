package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcClan;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class NpcClanEngine {
    private static final String[] CLAN_NAMES = {
            "Iron Wolves", "Oak Guardians", "Ember Pact", "River Watch",
            "Stoneborn", "Dawn Raiders", "Moss Circle", "Redstone Union",
            "Frost Company", "Birch Brotherhood", "Night Foxes", "Cave Runners"
    };

    private NpcClanEngine() {
    }

    public static void seedInitialClans(SmartPlayersSavedData data, RandomSource random, long tick) {
        if (data.npcClansSeeded || data.profiles.isEmpty()) return;
        List<NpcProfile> available = new ArrayList<>(data.profiles.values());
        available.removeIf(profile -> !profile.alive || !profile.clanId.isBlank());
        Collections.shuffle(available, new java.util.Random(random.nextLong()));

        List<NpcClan> created = new ArrayList<>();
        int clanCount = Math.min(8, Math.max(4, available.size() / 12));
        int nameIndex = 0;

        for (int i = 0; i < clanCount && available.size() >= 4; i++) {
            NpcProfile leader = available.removeFirst();
            int desired = Math.min(available.size() + 1, 4 + random.nextInt(5));
            List<NpcProfile> members = new ArrayList<>();
            members.add(leader);
            available.stream()
                    .sorted(Comparator.comparingLong(profile -> distanceSquared(profile, leader)))
                    .limit(desired - 1L)
                    .forEach(members::add);
            Set<String> selected = new HashSet<>();
            for (NpcProfile member : members) selected.add(member.uuid);
            available.removeIf(profile -> selected.contains(profile.uuid));

            NpcClan clan = data.createNpcClan(
                    CLAN_NAMES[nameIndex++ % CLAN_NAMES.length],
                    leader.uuid, leader.x, leader.y, leader.z, tick
            );
            if (clan == null) continue;
            for (int m = 1; m < members.size(); m++) {
                data.addNpcToClan(members.get(m).uuid, clan.id);
            }
            created.add(clan);
        }

        for (int i = 0; i < created.size(); i++) {
            for (int j = i + 1; j < created.size(); j++) {
                int roll = random.nextInt(100);
                int relation = roll < 22 ? -75 - random.nextInt(20)
                        : roll < 42 ? 55 + random.nextInt(35)
                        : random.nextInt(41) - 20;
                data.setClanRelation(created.get(i).id, created.get(j).id, relation);
            }
        }

        data.npcClansSeeded = true;
        data.changed();
    }

    public static void tick(MinecraftServer server, long tick) {
        if (tick % 1200L != 0L) return;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(server);
        ServerLevel level = server.overworld();

        if (!data.npcClansSeeded) {
            seedInitialClans(data, RandomSource.create(level.getSeed() ^ 0xC1A4L), tick);
            return;
        }

        if (tick % 24000L != 0L) return;
        collectMemberTaxes(data);
        distributeMemberStipends(data);

        long npcClanCount = data.clans.values().stream().filter(clan -> clan.npcFounded).count();
        if (npcClanCount >= 16) return;

        List<NpcProfile> unaligned = new ArrayList<>(data.profiles.values());
        unaligned.removeIf(profile -> !profile.alive || !profile.clanId.isBlank());
        if (unaligned.size() < 4) return;

        RandomSource random = RandomSource.create(level.getSeed() ^ tick ^ 0xC1A4L);
        NpcProfile founder = unaligned.get(random.nextInt(unaligned.size()));
        List<NpcProfile> nearby = unaligned.stream()
                .filter(profile -> distanceSquared(profile, founder) <= 96L * 96L)
                .sorted(Comparator.comparingLong(profile -> distanceSquared(profile, founder)))
                .limit(8)
                .toList();
        if (nearby.size() < 4) return;

        String name = CLAN_NAMES[(int) Math.floorMod(tick / 24000L, CLAN_NAMES.length)];
        NpcClan newClan = data.createNpcClan(name + " " + (npcClanCount + 1),
                founder.uuid, founder.x, founder.y, founder.z, tick);
        if (newClan == null) return;
        for (NpcProfile member : nearby) {
            if (!member.uuid.equals(founder.uuid)) data.addNpcToClan(member.uuid, newClan.id);
        }
        for (NpcClan existing : data.clans.values()) {
            if (existing.id.equals(newClan.id)) continue;
            data.setClanRelation(newClan.id, existing.id, random.nextInt(161) - 80);
        }
        data.changed();
    }

    private static void collectMemberTaxes(SmartPlayersSavedData data) {
        boolean changed = false;
        for (NpcClan clan : data.clans.values()) {
            for (String npcUuid : clan.npcMembers) {
                NpcProfile npc = data.profile(npcUuid);
                if (npc == null || !npc.alive || npc.coins < 20L) continue;
                long contribution = Math.max(1L, npc.coins / 20L);
                npc.coins -= contribution;
                clan.treasury = SmartPlayersSavedData.saturatingAdd(
                        clan.treasury, contribution, Long.MAX_VALUE / 2L);
                changed = true;
            }
        }
        if (changed) data.changed();
    }

    private static void distributeMemberStipends(SmartPlayersSavedData data) {
        boolean changed = false;
        for (NpcClan clan : data.clans.values()) {
            if (clan.treasury < 5L) continue;
            for (String npcUuid : clan.npcMembers) {
                NpcProfile npc = data.profile(npcUuid);
                if (npc == null || !npc.alive || npc.coins >= 15L) continue;
                long stipend = Math.min(5L, clan.treasury);
                clan.treasury -= stipend;
                npc.coins = SmartPlayersSavedData.saturatingAdd(
                        npc.coins, stipend, Long.MAX_VALUE / 2L);
                npc.lastAction = "received a clan treasury stipend";
                changed = true;
                if (clan.treasury < 5L) break;
            }
        }
        if (changed) data.changed();
    }

    public static void buildRelationships(SmartPlayersSavedData data, long tick) {
        if (tick % 2400L != 0L || data.profiles.isEmpty()) return;
        List<NpcProfile> profiles = new ArrayList<>(data.profiles.values());
        if (profiles.size() < 2) return;

        int batch = Math.min(12, profiles.size());
        for (int i = 0; i < batch; i++) {
            int index = Math.floorMod(data.socialCursor++, profiles.size());
            NpcProfile first = profiles.get(index);
            if (!first.alive) continue;
            for (NpcProfile second : profiles) {
                if (first == second || !second.alive) continue;
                if (distanceSquared(first, second) > 48L * 48L) continue;
                if (first.groupId >= 0 && first.groupId == second.groupId) {
                    if (data.relationship(first.uuid, second.uuid) < 70) {
                        data.adjustRelationship(first.uuid, second.uuid, 2);
                    }
                } else if (!first.clanId.isBlank() && first.clanId.equals(second.clanId)) {
                    if (data.relationship(first.uuid, second.uuid) < 85) {
                        data.adjustRelationship(first.uuid, second.uuid, 1);
                    }
                }
            }
            first.lastSocialTick = tick;
        }
    }

    public static boolean isHostileToPlayer(SmartPlayersSavedData data, NpcProfile npc, UUID playerUuid) {
        if (npc == null || playerUuid == null) return false;
        NpcClan playerClan = data.playerClan(playerUuid);

        // A member never attacks their own clan's players, even after a personal dispute.
        if (playerClan != null && !npc.clanId.isBlank()
                && playerClan.id.equals(npc.clanId)) return false;

        if (data.relationship(npc.uuid, playerUuid.toString()) <= -55) return true;
        return playerClan != null && !npc.clanId.isBlank()
                && data.clanRelation(npc.clanId, playerClan.id) <= -55;
    }

    public static boolean isHostileToNpc(SmartPlayersSavedData data, NpcProfile first, NpcProfile second) {
        return data.areHostile(first, second);
    }

    private static long distanceSquared(NpcProfile first, NpcProfile second) {
        long dx = first.x - second.x;
        long dz = first.z - second.z;
        return dx * dx + dz * dz;
    }
}
