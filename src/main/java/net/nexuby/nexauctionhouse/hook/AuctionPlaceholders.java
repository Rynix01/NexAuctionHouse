package net.nexuby.nexauctionhouse.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.util.Numbers;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * PlaceholderAPI expansion for NexAuctionHouse.
 *
 * Available placeholders:
 *   %nexauction_total_listings%      - Total active listings on the server
 *   %nexauction_player_listings%     - Player's active listing count
 *   %nexauction_player_limit%        - Player's listing limit
 *   %nexauction_player_expired%      - Player's uncollected expired items count
 *   %nexauction_player_tax%          - Player's tax rate
 *   %nexauction_player_total_sales%  - Player's total completed sale count
 *   %nexauction_player_total_revenue% - Player's total revenue earned
 *   %nexauction_player_total_purchases% - Player's total purchase count
 *   %nexauction_avg_price_<MATERIAL>% - Average price for a material (configured window)
 */
public class AuctionPlaceholders extends PlaceholderExpansion {

    private final NexAuctionHouse plugin;
    private final Map<String, Value> cache = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Value> eldest) {
            return size() > 5_000;
        }
    });

    public AuctionPlaceholders(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "nexauction";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Rynix";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    /**
     * Scoreboards ask for the same values for every player several times a second. What needs
     * the database is therefore read at most every ten seconds.
     */
    private String cached(OfflinePlayer player, String name, Supplier<String> query) {
        long now = System.currentTimeMillis();
        return cache.compute(player.getUniqueId() + ":" + name, (key, old) ->
                old != null && now - old.readAt() < 10_000L ? old : new Value(query.get(), now)).text();
    }

    private record Value(String text, long readAt) {
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        AuctionManager manager = plugin.getAuctionManager();

        // Server-wide placeholders
        if (params.equalsIgnoreCase("total_listings")) {
            return String.valueOf(manager.getActiveAuctionsList().size());
        }

        // Average price by material: avg_price_DIAMOND_SWORD
        if (params.toLowerCase(Locale.ROOT).startsWith("avg_price_")) {
            String material = params.substring("avg_price_".length()).toUpperCase(Locale.ROOT);
            double avg = manager.getAveragePrice(material);
            return avg > 0 ? plugin.getEconomyManager().format(avg) : "0";
        }

        // Player-specific placeholders require a valid player
        if (player == null) return null;

        switch (params.toLowerCase(Locale.ROOT)) {
            case "player_listings":
                return String.valueOf(manager.getPlayerActiveListings(player.getUniqueId()));

            case "player_limit":
                if (player.isOnline()) {
                    return String.valueOf(manager.getPlayerListingLimit(player.getPlayer()));
                }
                return String.valueOf(plugin.getConfigManager().getDefaultListingLimit());

            case "player_expired":
                return cached(player, "expired", () -> String.valueOf(
                        manager.getDao().getExpiredItems(player.getUniqueId()).size()));

            case "player_tax":
                if (player.isOnline()) {
                    return Numbers.percent(manager.getPlayerTaxRate(player.getPlayer()));
                }
                return Numbers.percent(plugin.getConfigManager().getDefaultTaxRate());

            case "player_total_sales":
                return cached(player, "sales", () -> String.valueOf(
                        manager.getDao().getPlayerTotalSales(player.getUniqueId())));

            case "player_total_revenue":
                return cached(player, "revenue", () -> plugin.getEconomyManager().format(
                        manager.getDao().getPlayerTotalRevenue(player.getUniqueId())));

            case "player_total_purchases":
                return cached(player, "purchases", () -> String.valueOf(
                        manager.getDao().getPlayerTotalPurchases(player.getUniqueId())));

            default:
                return null;
        }
    }
}
