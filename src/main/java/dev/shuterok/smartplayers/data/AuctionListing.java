package dev.shuterok.smartplayers.data;

public final class AuctionListing {
    public long id;
    public String sellerUuid;
    public String sellerName;
    public String stackData;
    public long price;
    /** Server game-time tick when the listing entered the market. Zero means legacy/uninitialized. */
    public long createdAtTick;
    /** Expiration tick; legacy listings are migrated to a full lifetime on the next market tick. */
    public long expiresAtTick;
    /** Non-refundable coin sink charged when the seller posts the lot. */
    public long listingFeePaid;
    /** Settlement/faction that supplied the item, blank for unaffiliated player listings. */
    public String sellerClanId = "";

    public AuctionListing() {
    }

    public AuctionListing(long id, String sellerUuid, String sellerName, String stackData, long price) {
        this(id, sellerUuid, sellerName, stackData, price, 0L, 0L, "", 0L);
    }

    public AuctionListing(long id, String sellerUuid, String sellerName, String stackData,
                          long price, long createdAtTick, long expiresAtTick,
                          String sellerClanId, long listingFeePaid) {
        this.id = Math.max(0L, id);
        this.sellerUuid = sellerUuid == null ? "" : sellerUuid;
        this.sellerName = sellerName == null ? "Unknown" : sellerName;
        this.stackData = stackData == null ? "" : stackData;
        this.price = Math.max(1L, price);
        this.createdAtTick = Math.max(0L, createdAtTick);
        this.expiresAtTick = Math.max(0L, expiresAtTick);
        this.sellerClanId = sellerClanId == null ? "" : sellerClanId;
        this.listingFeePaid = Math.max(0L, listingFeePaid);
    }
}
