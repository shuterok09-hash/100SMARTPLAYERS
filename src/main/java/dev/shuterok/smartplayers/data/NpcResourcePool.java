package dev.shuterok.smartplayers.data;

/** Persisted amount of a renewable or slowly replenishing resource in one world region. */
public final class NpcResourcePool {
    public int stock;
    public long lastRegrowTick;

    public NpcResourcePool() {
    }

    public NpcResourcePool(int stock, long lastRegrowTick) {
        this.stock = Math.max(0, stock);
        this.lastRegrowTick = Math.max(0L, lastRegrowTick);
    }
}
