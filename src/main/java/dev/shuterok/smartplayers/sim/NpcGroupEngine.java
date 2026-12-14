package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Lightweight social grouping. Starter groups are not clans: a solo NPC may
 * gradually befriend a nearby group and decide to join it.
 */
public final class NpcGroupEngine {
    private static final long UPDATE_INTERVAL = 1200L;
    private static final long INVITATION_RANGE_SQUARED = 16L * 16L;
    private static final int FRIENDSHIP_STEP = 5;
    private static final int JOIN_THRESHOLD = 45;
    private static final int SOCIAL_PERSONALITY_THRESHOLD = 70;

    private NpcGroupEngine() {
    }

    public static void tick(SmartPlayersSavedData data, long tick) {
        if (tick <= 0L || tick % UPDATE_INTERVAL != 0L || data.profiles.size() < 2) return;

        List<NpcProfile> profiles = new ArrayList<>(data.profiles.values());
        for (NpcProfile solo : profiles) {
            if (!solo.alive || solo.groupId >= 0) continue;

            NpcProfile nearestMember = profiles.stream()
                    .filter(candidate -> candidate.alive && candidate.groupId >= 0)
                    .filter(candidate -> distanceSquared(solo, candidate) <= INVITATION_RANGE_SQUARED)
                    .min(Comparator.comparingLong(candidate -> distanceSquared(solo, candidate)))
                    .orElse(null);
            if (nearestMember == null) continue;

            int relationship = data.adjustRelationship(solo.uuid, nearestMember.uuid, FRIENDSHIP_STEP);
            if (relationship < JOIN_THRESHOLD) continue;

            // A stable per-NPC value represents sociability. Some characters remain solo by choice.
            int sociability = Math.floorMod(solo.uuid.hashCode(), 100);
            if (sociability >= SOCIAL_PERSONALITY_THRESHOLD) continue;

            solo.groupId = nearestMember.groupId;
            solo.lastAction = "joined " + nearestMember.name + "'s group";
            data.adjustRelationship(solo.uuid, nearestMember.uuid, 10);
            data.changed();
        }
    }

    private static long distanceSquared(NpcProfile first, NpcProfile second) {
        long dx = (long) first.x - second.x;
        long dz = (long) first.z - second.z;
        return dx * dx + dz * dz;
    }
}
