package net.nexuby.nexauctionhouse.database;

import java.util.concurrent.TimeUnit;
import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoClientSettings;
import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Updates;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import org.bson.Document;

import java.util.logging.Level;

public class MongoManager {

    private final NexAuctionHouse plugin;
    private MongoClient client;
    private MongoDatabase database;
    private boolean connected;

    public MongoManager(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    public boolean connect() {
        try {
            String connectionString = plugin.getConfigManager().getMongoConnectionString();
            String databaseName = plugin.getConfigManager().getMongoDatabase();

            // The driver waits 30 seconds for a database that is away. Purchases run on the server's
            // own thread, so nobody could move for that long. Options in the address still win.
            client = MongoClients.create(MongoClientSettings.builder()
                    .applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(3, TimeUnit.SECONDS))
                    .applyToSocketSettings(socket -> socket.connectTimeout(3, TimeUnit.SECONDS)
                            .readTimeout(15, TimeUnit.SECONDS))
                    .applyToServerSettings(server -> server.heartbeatFrequency(2, TimeUnit.SECONDS))
                    .applyConnectionString(new ConnectionString(connectionString))
                    .build());
            database = client.getDatabase(databaseName);

            // Verify connection
            database.runCommand(new Document("ping", 1));

            createIndexes();
            connected = true;

            plugin.getLogger().info("MongoDB connection established. (Database: " + databaseName + ")");
            return true;
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to connect to MongoDB", e);
            return false;
        }
    }

    private void createIndexes() {
        auctions().createIndex(Indexes.ascending("status"));
        auctions().createIndex(Indexes.ascending("seller_uuid"));
        auctions().createIndex(Indexes.compoundIndex(
                Indexes.ascending("status"), Indexes.descending("created_at")));

        bids().createIndex(Indexes.ascending("auction_id"));
        bids().createIndex(Indexes.compoundIndex(
                Indexes.ascending("auction_id"), Indexes.descending("amount")));

        transactionLogs().createIndex(Indexes.ascending("seller_uuid"));
        transactionLogs().createIndex(Indexes.ascending("buyer_uuid"));
        transactionLogs().createIndex(Indexes.compoundIndex(
                Indexes.ascending("action"), Indexes.descending("timestamp")));

        expiredItems().createIndex(Indexes.ascending("owner_uuid"));

        pendingRevenue().createIndex(Indexes.ascending("player_uuid"));

        rescuedItems().createIndex(Indexes.ascending("player_uuid"));

        favorites().createIndex(
                Indexes.compoundIndex(Indexes.ascending("player_uuid"), Indexes.ascending("auction_id")),
                new IndexOptions().unique(true));
    }

    /** Fails at once while the driver knows that the database is away, instead of waiting for it. */
    private MongoCollection<Document> collection(String name) {
        if (connected && !client.getClusterDescription().hasWritableServer()) {
            throw new MongoTimeoutException("MongoDB cannot be reached right now");
        }
        return database.getCollection(name);
    }

    /**
     * Gets the next auto-increment ID for a given collection.
     * Uses a dedicated 'counters' collection with findAndModify.
     */
    public int getNextId(String collectionName) {
        Document result = collection("counters")
                .findOneAndUpdate(
                        Filters.eq("_id", collectionName),
                        Updates.inc("seq", 1),
                        new FindOneAndUpdateOptions()
                                .upsert(true)
                                .returnDocument(ReturnDocument.AFTER));
        return result.getInteger("seq");
    }

    public MongoCollection<Document> auctions() {
        return collection("auctions");
    }

    public MongoCollection<Document> bids() {
        return collection("bids");
    }

    public MongoCollection<Document> transactionLogs() {
        return collection("transaction_logs");
    }

    public MongoCollection<Document> expiredItems() {
        return collection("expired_items");
    }

    public MongoCollection<Document> pendingRevenue() {
        return collection("pending_revenue");
    }

    public MongoCollection<Document> rescuedItems() {
        return collection("rescued_items");
    }

    public MongoCollection<Document> favorites() {
        return collection("favorites");
    }

    public MongoCollection<Document> playerSettings() {
        return collection("player_settings");
    }

    public MongoDatabase getDatabase() {
        return database;
    }

    public void disconnect() {
        if (client != null) {
            client.close();
            plugin.getLogger().info("MongoDB connection closed.");
        }
    }
}
