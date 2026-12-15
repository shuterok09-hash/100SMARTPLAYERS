package dev.shuterok.smartplayers.market;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcMarketEconomyPolicyTest {
    @Test
    void transactionFeeNeverConsumesTheEntireSellerProceeds() {
        assertEquals(0L, NpcMarketEconomy.transactionFee(0L));
        assertEquals(0L, NpcMarketEconomy.transactionFee(1L));
        assertEquals(1L, NpcMarketEconomy.transactionFee(2L));
        assertEquals(3L, NpcMarketEconomy.transactionFee(100L));

        assertEquals(1L, NpcMarketEconomy.sellerProceeds(1L));
        assertEquals(1L, NpcMarketEconomy.sellerProceeds(2L));
        assertEquals(97L, NpcMarketEconomy.sellerProceeds(100L));
    }
}
