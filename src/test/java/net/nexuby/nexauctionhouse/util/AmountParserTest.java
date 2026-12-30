package net.nexuby.nexauctionhouse.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AmountParserTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "250|250", "1.000|1000", "1,000|1000", "1.000.000|1000000", "1.500,50|1500.5", "1,500.50|1500.5",
            "7.5|7.5", "7,5|7.5", "0.125|0.13", "0,5|0.5", "2k|2000", "1,5K|1500", "1.250k|1250", "3m|3000000", "1 000|1000"
    })
    void readsBothWaysOfWritingNumbers(String input, double expected) {
        assertEquals(expected, AmountParser.parse(input).orElseThrow(), 0.001);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "NaN", "Infinity", "1e5", "-5", "abc", "1.2.3", "1,2,3", "5x", ".", "1.000.00,5", "0x10"})
    void refusesEverythingElse(String input) {
        assertTrue(AmountParser.parse(input).isEmpty(), input);
    }

    @Test
    void suffixesWorkOnATurkishSystem() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals(1500, AmountParser.parse("1.5K").orElseThrow(), 0.001);
        } finally {
            Locale.setDefault(previous);
        }
    }
}
