package net.nexuby.nexauctionhouse.economy.provider;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CustomProviderTest {

    /** Reading a balance too high would let players buy things they cannot pay for. */
    @Test
    void aDecimalPointIsNeverTakenForAThousandsSeparator() {
        assertEquals(123.456, CustomProvider.readBalance("123.456"));
        assertEquals(1500, CustomProvider.readBalance("1500"));
        assertEquals(1500.5, CustomProvider.readBalance("1,500.50"));
        assertEquals(2000, CustomProvider.readBalance("2k"));
        assertNull(CustomProvider.readBalance("%stars_balance%"));
        assertNull(CustomProvider.readBalance("NaN"));
        assertNull(CustomProvider.readBalance("-5"));
    }
}
