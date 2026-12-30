package net.nexuby.nexauctionhouse;

import net.nexuby.nexauctionhouse.database.DatabaseManager;
import net.nexuby.nexauctionhouse.database.MongoManager;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseAwayTest extends MockPluginTestSupport {

    /** Database calls happen on the server's own thread: waiting for long freezes everybody. */
    @Test
    void aMissingMongoDbDoesNotHoldTheServerUp() {
        plugin.getConfig().set("database.mongodb.connection-string", "mongodb://127.0.0.1:1");
        MongoManager mongo = new MongoManager(plugin);
        assertTimeout(Duration.ofSeconds(15), () -> assertFalse(mongo.connect()));
        mongo.disconnect();
    }

    @Test
    void aMissingMySqlIsNotTriedAgainForEveryClick() {
        plugin.getConfig().set("database.type", "mysql");
        plugin.getConfig().set("database.mysql.host", "192.0.2.1"); // reserved, never answers
        DatabaseManager database = new DatabaseManager(plugin);
        assertTimeout(Duration.ofSeconds(15), () -> assertFalse(database.connect()));
        long start = System.currentTimeMillis();
        for (int click = 0; click < 20; click++) assertThrows(SQLException.class, database::getConnection);
        assertTrue(System.currentTimeMillis() - start < 10_000);
        database.disconnect();
    }
}
