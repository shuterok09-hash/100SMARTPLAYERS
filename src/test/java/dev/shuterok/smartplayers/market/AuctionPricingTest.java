package dev.shuterok.smartplayers.market;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuctionPricingTest {
    @Test
    void fullQuantityAlwaysCostsTheFullListingPrice() {
        assertEquals(1L, AuctionPricing.priceForQuantity(1L, 64, 64));
        assertEquals(101L, AuctionPricing.priceForQuantity(101L, 10, 10));
    }

    @Test
    void partialPurchasesRoundUpWithoutLosingTheOriginalPrice() {
        long first = AuctionPricing.priceForQuantity(101L, 10, 3);
        long second = AuctionPricing.priceForQuantity(101L - first, 7, 2);
        long last = AuctionPricing.priceForQuantity(101L - first - second, 5, 5);

        assertEquals(31L, first);
        assertEquals(20L, second);
        assertEquals(50L, last);
        assertEquals(101L, first + second + last);
    }

    @Test
    void lowValueLargeLotsCannotProduceNegativeOrOverflowingShares() {
        assertEquals(1L, AuctionPricing.priceForQuantity(1L, 64, 1));
        assertEquals(0L, AuctionPricing.priceForQuantity(0L, 64, 1));
        assertEquals(0L, AuctionPricing.priceForQuantity(100L, 0, 1));
        assertEquals(Long.MAX_VALUE,
                AuctionPricing.priceForQuantity(Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE));
    }
}
