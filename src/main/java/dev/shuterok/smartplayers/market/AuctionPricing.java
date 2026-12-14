package dev.shuterok.smartplayers.market;

/**
 * Integer coin proration for partial auction purchases.
 * Uses ceiling division so a seller's remaining listing cannot become free through rounding.
 */
public final class AuctionPricing {
    private AuctionPricing() {
    }

    public static long priceForQuantity(long totalPrice, int totalQuantity, int quantity) {
        if (totalPrice <= 0L || totalQuantity <= 0 || quantity <= 0) return 0L;
        if (quantity >= totalQuantity) return totalPrice;

        long whole = totalPrice / totalQuantity;
        long remainder = totalPrice % totalQuantity;
        long fractionalNumerator = remainder * (long) quantity;
        long fractionalCoins = (fractionalNumerator + totalQuantity - 1L) / totalQuantity;
        long wholeCoins = whole * (long) quantity;
        return Math.min(totalPrice, wholeCoins + fractionalCoins);
    }
}
