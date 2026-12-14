package dev.shuterok.smartplayers.data;

import java.util.HashMap;
import java.util.Map;

public final class NpcProfile {
    public String uuid;
    public String name;
    public int groupId = -1;
    public int x;
    public int y;
    public int z;
    public long coins;
    public long lastSimTick;
    public int decisions;
    public boolean alive = true;
    public boolean homeBuilt;
    public int homeX;
    public int homeY;
    public int homeZ;
    public String lastAction = "spawned";
    public Map<String, Integer> inventory = new HashMap<>();

    public NpcProfile() {
    }

    public NpcProfile(String uuid, String name, int groupId, int x, int y, int z) {
        this.uuid = uuid;
        this.name = name;
        this.groupId = groupId;
        this.x = x;
        this.y = y;
        this.z = z;
        this.coins = 0L;
    }

    public int countItem(String id) {
        return inventory.getOrDefault(id, 0);
    }

    public void addItem(String id, int count) {
        if (count > 0) inventory.merge(id, count, Integer::sum);
    }

    public boolean takeItem(String id, int count) {
        int current = countItem(id);
        if (count <= 0 || current < count) return false;
        int next = current - count;
        if (next == 0) inventory.remove(id);
        else inventory.put(id, next);
        return true;
    }

    public int totalLogs() {
        return inventory.entrySet().stream()
                .filter(entry -> entry.getKey().endsWith("_log") || entry.getKey().endsWith("_stem"))
                .mapToInt(Map.Entry::getValue)
                .sum();
    }
}
