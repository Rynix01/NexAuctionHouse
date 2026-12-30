package net.nexuby.nexauctionhouse.update;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginVersionTest {

    private static PluginVersion version(String text) {
        return PluginVersion.parse(text).orElseThrow();
    }

    @ParameterizedTest
    @CsvSource({"1.0.1,1.0.0", "1.10.0,1.9.9", "2.0,1.9.9", "1.1.0.1,1.1.0", "1.1.0,1.1.0-beta", "v1.2,1.1.9", "1.2.0-beta,1.1.0"})
    void recognisesTheNewerVersion(String newer, String older) {
        assertTrue(version(newer).isNewerThan(version(older)));
        assertFalse(version(older).isNewerThan(version(newer)));
    }

    @Test
    void writingTheSameVersionDifferentlyIsNoUpdate() {
        assertFalse(version("1.1").isNewerThan(version("1.1.0")));
        assertFalse(version("v1.1.0").isNewerThan(version("1.1.0")));
        assertFalse(version("1.1.0+build5").isNewerThan(version("1.1.0")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Invalid resource", "<html>503</html>", "1.0.1 <click:run_command:/op x>", "99999999999.0"})
    void ignoresAnythingElse(String text) {
        assertTrue(PluginVersion.parse(text).isEmpty());
    }
}
