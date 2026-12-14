package dev.shuterok.smartplayers.data;

public final class AuctionListing {
    public long id;
    public String sellerUuid;
    public String sellerName;
    public String stackData;
    public long price;

    public AuctionListing() {
    }

    public AuctionListing(long id, String sellerUuid, String sellerName, String stackData, long price) {
        this.id = id;
        this.sellerUuid = sellerUuid;
        this.sellerName = sellerName;
        this.stackData = stackData;
        this.price = price;
    }
}
