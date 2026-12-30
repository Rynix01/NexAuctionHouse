package net.nexuby.nexauctionhouse.database;

import java.util.WeakHashMap;
import java.util.Collections;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.config.ConfigManager;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.Locale;

public class DatabaseManager {

    private final NexAuctionHouse plugin;
    private Connection connection;
    private final Map<Thread, Connection> threadConnections = new ConcurrentHashMap<>();
    private final Map<Connection, Long> lastUsed = Collections.synchronizedMap(new WeakHashMap<>());
    private boolean usingSQLite;
    private long retryAt;
    private boolean usingMongoDB;
    private MongoManager mongoManager;

    public DatabaseManager(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    public boolean connect() {
        ConfigManager config = plugin.getConfigManager();
        String type = config.getDatabaseType().toLowerCase(Locale.ROOT);

        try {
            if (type.equals("mongodb")) {
                return connectMongoDB();
            } else if (type.equals("mysql")) {
                connectMySQL(config);
                usingSQLite = false;
            } else {
                connectSQLite();
                usingSQLite = true;
            }

            createTables();
            migrateDatabase();
            threadConnections.put(Thread.currentThread(), connection);
            plugin.getLogger().info("Database connection established. (" + (usingSQLite ? "SQLite" : "MySQL") + ")");
            return true;

        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to connect to database", e);
            return false;
        }
    }

    private boolean connectMongoDB() {
        this.mongoManager = new MongoManager(plugin);
        this.usingMongoDB = true;
        return mongoManager.connect();
    }

    private void connectSQLite() throws SQLException {
        this.connection = openSQLiteConnection();

        // Enable WAL mode for better concurrent read performance
        try (PreparedStatement stmt = connection.prepareStatement("PRAGMA journal_mode=WAL")) {
            stmt.execute();
        }
    }

    private Connection openSQLiteConnection() throws SQLException {
        File dbFile = new File(plugin.getDataFolder(), "data.db");
        Connection result = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
        try (PreparedStatement stmt = result.prepareStatement("PRAGMA busy_timeout=5000")) {
            stmt.execute();
        }
        return result;
    }

    private void connectMySQL(ConfigManager config) throws SQLException {
        String host = config.getMySQLHost();
        int port = config.getMySQLPort();
        String database = config.getMySQLDatabase();
        String username = config.getMySQLUsername();
        String password = config.getMySQLPassword();
        String url = buildMySQLUrl(config, host, port, database);

        this.connection = DriverManager.getConnection(url, username, password);
    }

    private void createTables() throws SQLException {
        // Primary auction table
        String auctionsTable = "CREATE TABLE IF NOT EXISTS auctions ("
                + "id INTEGER PRIMARY KEY " + (usingSQLite ? "AUTOINCREMENT" : "AUTO_INCREMENT") + ","
                + "seller_uuid VARCHAR(36) NOT NULL,"
                + "seller_name VARCHAR(16) NOT NULL,"
                + "item_data LONGTEXT NOT NULL,"
                + "price DOUBLE NOT NULL,"
                + "currency VARCHAR(32) NOT NULL DEFAULT 'money',"
                + "tax_rate DOUBLE NOT NULL DEFAULT 0,"
                + "created_at BIGINT NOT NULL,"
                + "expires_at BIGINT NOT NULL,"
                + "status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',"
                + "auto_relist BOOLEAN NOT NULL DEFAULT 0,"
                + "relist_count INT NOT NULL DEFAULT 0,"
                + "max_relists INT NOT NULL DEFAULT 0"
                + ")";

        // Expired/uncollected items waiting for pickup
        String expiredTable = "CREATE TABLE IF NOT EXISTS expired_items ("
                + "id INTEGER PRIMARY KEY " + (usingSQLite ? "AUTOINCREMENT" : "AUTO_INCREMENT") + ","
                + "owner_uuid VARCHAR(36) NOT NULL,"
                + "owner_name VARCHAR(16) NOT NULL,"
                + "item_data LONGTEXT NOT NULL,"
                + "reason VARCHAR(32) NOT NULL,"
                + "created_at BIGINT NOT NULL,"
                + "claim_token VARCHAR(64) DEFAULT NULL,"
                + "claimed_at BIGINT NOT NULL DEFAULT 0"
                + ")";

        // Transaction log table
        String logsTable = "CREATE TABLE IF NOT EXISTS transaction_logs ("
                + "id INTEGER PRIMARY KEY " + (usingSQLite ? "AUTOINCREMENT" : "AUTO_INCREMENT") + ","
                + "auction_id INTEGER NOT NULL,"
                + "seller_uuid VARCHAR(36) NOT NULL,"
                + "buyer_uuid VARCHAR(36),"
                + "item_data LONGTEXT NOT NULL,"
                + "material_name VARCHAR(64) NOT NULL DEFAULT '',"
                + "price DOUBLE NOT NULL,"
                + "tax_amount DOUBLE NOT NULL DEFAULT 0,"
                + "action VARCHAR(16) NOT NULL,"
                + "timestamp BIGINT NOT NULL"
                + ")";

        // Pending revenue queue for offline players
        String revenueTable = "CREATE TABLE IF NOT EXISTS pending_revenue ("
                + "id INTEGER PRIMARY KEY " + (usingSQLite ? "AUTOINCREMENT" : "AUTO_INCREMENT") + ","
                + "player_uuid VARCHAR(36) NOT NULL,"
                + "player_name VARCHAR(16) NOT NULL,"
                + "amount DOUBLE NOT NULL,"
                + "currency VARCHAR(32) NOT NULL DEFAULT 'money',"
                + "source_auction_id INTEGER NOT NULL,"
                + "item_name VARCHAR(128) NOT NULL,"
                + "buyer_name VARCHAR(16) NOT NULL,"
                + "created_at BIGINT NOT NULL,"
                + "claim_token VARCHAR(64) DEFAULT NULL,"
                + "claimed_at BIGINT NOT NULL DEFAULT 0"
                + ")";

        // Rescued items - cursor/crash protection
        String rescuedTable = "CREATE TABLE IF NOT EXISTS rescued_items ("
                + "id INTEGER PRIMARY KEY " + (usingSQLite ? "AUTOINCREMENT" : "AUTO_INCREMENT") + ","
                + "player_uuid VARCHAR(36) NOT NULL,"
                + "player_name VARCHAR(16) NOT NULL,"
                + "item_data LONGTEXT NOT NULL,"
                + "reason VARCHAR(32) NOT NULL,"
                + "created_at BIGINT NOT NULL"
                + ")";

        // Bids table for auction (bid) system
        String bidsTable = "CREATE TABLE IF NOT EXISTS bids ("
                + "id INTEGER PRIMARY KEY " + (usingSQLite ? "AUTOINCREMENT" : "AUTO_INCREMENT") + ","
                + "auction_id INTEGER NOT NULL,"
                + "bidder_uuid VARCHAR(36) NOT NULL,"
                + "bidder_name VARCHAR(16) NOT NULL,"
                + "amount DOUBLE NOT NULL,"
                + "timestamp BIGINT NOT NULL"
                + ")";

        // Favorites table for watchlist system
        String favoritesTable = "CREATE TABLE IF NOT EXISTS favorites ("
                + "id INTEGER PRIMARY KEY " + (usingSQLite ? "AUTOINCREMENT" : "AUTO_INCREMENT") + ","
                + "player_uuid VARCHAR(36) NOT NULL,"
                + "auction_id INTEGER NOT NULL,"
                + "added_at BIGINT NOT NULL,"
                + "UNIQUE(player_uuid, auction_id)"
                + ")";

        // Player notification settings
        String settingsTable = "CREATE TABLE IF NOT EXISTS player_settings ("
                + "player_uuid VARCHAR(36) PRIMARY KEY,"
                + "notification_sale BOOLEAN NOT NULL DEFAULT 1,"
                + "notification_bid BOOLEAN NOT NULL DEFAULT 1,"
                + "sound_enabled BOOLEAN NOT NULL DEFAULT 1,"
                + "notification_login BOOLEAN NOT NULL DEFAULT 1,"
                + "notification_favorite BOOLEAN NOT NULL DEFAULT 1,"
                + "updated_at BIGINT NOT NULL"
                + ")";

        // Listings an admin gave to or took from a player, on top of the permissions
        String extraTable = "CREATE TABLE IF NOT EXISTS extra_listings ("
                + "player_uuid VARCHAR(36) PRIMARY KEY,"
                + "amount INT NOT NULL"
                + ")";

        try (PreparedStatement stmt1 = connection.prepareStatement(auctionsTable);
             PreparedStatement stmt2 = connection.prepareStatement(expiredTable);
             PreparedStatement stmt3 = connection.prepareStatement(logsTable);
             PreparedStatement stmt4 = connection.prepareStatement(revenueTable);
             PreparedStatement stmt5 = connection.prepareStatement(rescuedTable);
             PreparedStatement stmt6 = connection.prepareStatement(bidsTable);
             PreparedStatement stmt7 = connection.prepareStatement(favoritesTable);
             PreparedStatement stmt8 = connection.prepareStatement(settingsTable);
             PreparedStatement stmt9 = connection.prepareStatement(extraTable)) {
            stmt1.executeUpdate();
            stmt2.executeUpdate();
            stmt3.executeUpdate();
            stmt4.executeUpdate();
            stmt5.executeUpdate();
            stmt6.executeUpdate();
            stmt7.executeUpdate();
            stmt8.executeUpdate();
            stmt9.executeUpdate();
        }
    }

    /**
     * Adds missing columns to existing databases (safe migration).
     */
    private void migrateDatabase() throws SQLException {
        migrateColumn("currency", "VARCHAR(32) NOT NULL DEFAULT 'money'");
        migrateColumn("auction_type", "VARCHAR(16) NOT NULL DEFAULT 'BIN'");
        migrateColumn("highest_bid", "DOUBLE NOT NULL DEFAULT 0");
        migrateColumn("highest_bidder_uuid", "VARCHAR(36) DEFAULT NULL");
        migrateColumn("highest_bidder_name", "VARCHAR(16) DEFAULT NULL");
        migrateColumn("auto_relist", "BOOLEAN NOT NULL DEFAULT 0");
        migrateColumn("relist_count", "INT NOT NULL DEFAULT 0");
        migrateColumn("max_relists", "INT NOT NULL DEFAULT 0");
        migrateColumn("is_bundle", "BOOLEAN NOT NULL DEFAULT 0");
        migrateColumn("bundle_data", "LONGTEXT DEFAULT NULL");
        migrateTableColumn("transaction_logs", "material_name", "VARCHAR(64) NOT NULL DEFAULT ''");
        migrateTableColumn("transaction_logs", "currency", "VARCHAR(32) NOT NULL DEFAULT ''");
        migrateTableColumn("transaction_logs", "amount", "INT NOT NULL DEFAULT 1");
        migrateTableColumn("pending_revenue", "claim_token", "VARCHAR(64) DEFAULT NULL");
        migrateTableColumn("pending_revenue", "claimed_at", "BIGINT NOT NULL DEFAULT 0");
        migrateTableColumn("rescued_items", "claim_token", "VARCHAR(64) DEFAULT NULL");
        migrateTableColumn("rescued_items", "claimed_at", "BIGINT NOT NULL DEFAULT 0");

        // Without them the staff logs read the whole table for every page
        createIndex("transaction_logs", "seller_uuid");
        createIndex("transaction_logs", "buyer_uuid");
        createIndex("transaction_logs", "action");

        // player_settings migrations
        migrateSettingsColumn("theme", "VARCHAR(32) DEFAULT 'default'");
    }

    private void createIndex(String table, String column) throws SQLException {
        String name = "idx_" + table + "_" + column;
        if (!usingSQLite) {
            try (PreparedStatement check = connection.prepareStatement("SHOW INDEX FROM " + table + " WHERE Key_name = ?")) {
                check.setString(1, name);
                if (check.executeQuery().next()) return;
            }
        }
        try (PreparedStatement create = connection.prepareStatement("CREATE INDEX "
                + (usingSQLite ? "IF NOT EXISTS " : "") + name + " ON " + table + " (" + column + ")")) {
            create.executeUpdate();
        }
    }

    private void migrateColumn(String columnName, String columnDef) {
        try {
            String checkSql = usingSQLite
                    ? "PRAGMA table_info(auctions)"
                    : "SHOW COLUMNS FROM auctions LIKE '" + columnName + "'";

            boolean hasColumn = false;

            try (PreparedStatement stmt = connection.prepareStatement(checkSql);
                 var rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (usingSQLite) {
                        if (columnName.equalsIgnoreCase(rs.getString("name"))) {
                            hasColumn = true;
                            break;
                        }
                    } else {
                        hasColumn = true;
                        break;
                    }
                }
            }

            if (!hasColumn) {
                String alterSql = "ALTER TABLE auctions ADD COLUMN " + columnName + " " + columnDef;
                try (PreparedStatement stmt = connection.prepareStatement(alterSql)) {
                    stmt.executeUpdate();
                }
                plugin.getLogger().info("Database migrated: added '" + columnName + "' column to auctions table.");
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Database migration check failed for column: " + columnName, e);
        }
    }

    private void migrateSettingsColumn(String columnName, String columnDef) {
        migrateTableColumn("player_settings", columnName, columnDef);
    }

    private void migrateTableColumn(String tableName, String columnName, String columnDef) {
        try {
            String checkSql = usingSQLite
                    ? "PRAGMA table_info(" + tableName + ")"
                    : "SHOW COLUMNS FROM " + tableName + " LIKE '" + columnName + "'";

            boolean hasColumn = false;

            try (PreparedStatement stmt = connection.prepareStatement(checkSql);
                 var rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (usingSQLite) {
                        if (columnName.equalsIgnoreCase(rs.getString("name"))) {
                            hasColumn = true;
                            break;
                        }
                    } else {
                        hasColumn = true;
                        break;
                    }
                }
            }

            if (!hasColumn) {
                String alterSql = "ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + columnDef;
                try (PreparedStatement stmt = connection.prepareStatement(alterSql)) {
                    stmt.executeUpdate();
                }
                plugin.getLogger().info("Database migrated: added '" + columnName + "' column to " + tableName + " table.");
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Database migration check failed for " + tableName + "." + columnName, e);
        }
    }

    public synchronized Connection getConnection() throws SQLException {
        if (usingMongoDB) return null;
        Thread currentThread = Thread.currentThread();
        Connection current = threadConnections.get(currentThread);
        if (current != null && !isAlive(current)) {
            threadConnections.remove(currentThread);
            current.close();
            current = null;
        }
        if (current == null) {
            current = usingSQLite ? openSQLiteConnection() : reopenMySQL();
            threadConnections.put(currentThread, current);
            closeUnused();
        }
        if (!usingSQLite) lastUsed.put(current, System.currentTimeMillis());
        return current;
    }

    /**
     * Waiting for a database that is away stops the whole server. After a slow failure the next
     * tries fail at once for a while, so that most of the time is still left for the game.
     */
    private Connection reopenMySQL() throws SQLException {
        long start = System.currentTimeMillis();
        if (start < retryAt) throw new SQLException("The database cannot be reached right now");
        try {
            return openMySQLConnection(plugin.getConfigManager());
        } catch (SQLException e) {
            long now = System.currentTimeMillis();
            retryAt = now + 4 * (now - start);
            throw e;
        }
    }

    /**
     * MySQL closes connections nobody has used for some hours, without telling. The first
     * purchase after a quiet night would fail, so an idle connection is asked before it is used.
     */
    private boolean isAlive(Connection connection) throws SQLException {
        if (connection.isClosed()) return false;
        if (usingSQLite || System.currentTimeMillis() - lastUsed.getOrDefault(connection, 0L) < 5_000L) return true;
        return connection.isValid(3);
    }

    /** Servers start and end threads for background work; an ended one leaves its connection behind. */
    private void closeUnused() {
        threadConnections.entrySet().removeIf(entry -> {
            if (entry.getKey().isAlive() || entry.getValue() == connection) return false;
            try {
                entry.getValue().close();
            } catch (SQLException ignored) {
                // Already gone, which is what we want
            }
            return true;
        });
    }

    private Connection openMySQLConnection(ConfigManager config) throws SQLException {
        String url = buildMySQLUrl(config, config.getMySQLHost(), config.getMySQLPort(),
                config.getMySQLDatabase());
        return DriverManager.getConnection(url, config.getMySQLUsername(), config.getMySQLPassword());
    }

    private String buildMySQLUrl(ConfigManager config, String host, int port, String database) {
        return "jdbc:mysql://" + host + ":" + port + "/" + database
                + "?sslMode=" + (config.getMySQLSSL() ? "VERIFY_IDENTITY" : "DISABLED")
                + "&allowPublicKeyRetrieval=" + config.getMySQLAllowPublicKeyRetrieval()
                + "&connectTimeout=3000&socketTimeout=15000"
                + "&characterEncoding=UTF-8";
    }

    public boolean isUsingSQLite() {
        return usingSQLite;
    }

    public boolean isUsingMongoDB() {
        return usingMongoDB;
    }

    public MongoManager getMongoManager() {
        return mongoManager;
    }

    public void disconnect() {
        if (usingMongoDB) {
            if (mongoManager != null) {
                mongoManager.disconnect();
            }
            return;
        }
        for (Connection openConnection : threadConnections.values()) {
            try {
                if (openConnection != null && !openConnection.isClosed()) {
                    openConnection.close();
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Error while closing database connection", e);
            }
        }
        threadConnections.clear();
        plugin.getLogger().info("Database connections closed.");
    }
}
