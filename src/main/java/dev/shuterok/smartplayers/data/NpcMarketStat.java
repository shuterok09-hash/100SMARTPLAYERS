package dev.shuterok.smartplayers.data;

/** Persisted rolling item supply, demand and completed trade volume. */
public final class NpcMarketStat {
    public long supplyUnits;
    public long demandUnits;
    public long tradedUnits;
    public long lastUpdatedTick;
    public long lastTradeTick;

    public NpcMarketStat() {
    }
}
