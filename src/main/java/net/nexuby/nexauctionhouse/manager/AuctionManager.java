package net.nexuby.nexauctionhouse.manager;
import net.nexuby.nexauctionhouse.util.SearchTextNormalizer;
import net.nexuby.nexauctionhouse.util.ItemSerializer;
import net.nexuby.nexauctionhouse.model.ExpiredItem;
import net.nexuby.nexauctionhouse.util.Tasks;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.api.event.*;
import net.nexuby.nexauctionhouse.config.ConfigManager;
import net.nexuby.nexauctionhouse.database.AuctionDAO;
import net.nexuby.nexauctionhouse.database.MongoAuctionDAO;
import net.nexuby.nexauctionhouse.hook.DiscordWebhook;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.model.AuctionStatus;
import net.nexuby.nexauctionhouse.model.AuctionType;
import net.nexuby.nexauctionhouse.model.Bid;
import net.nexuby.nexauctionhouse.redis.CrossServerManager;
import net.nexuby.nexauctionhouse.util.MiniText;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Container;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.permissions.PermissionAttachmentInfo;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Holds the active listings and settles everything that happens to them.
 *
 * The methods that move money or items are synchronized. Paper calls them from one thread
 * anyway; on Folia two players in different places could otherwise buy, bid on and change
 * the price of the same listing at the same moment.
 */
public class AuctionManager {

    private static final NamespacedKey BUNDLE_ICON = new NamespacedKey("nexauctionhouse", "bundle_icon");

    private final NexAuctionHouse plugin;
    private final AuctionDAO dao;
    private final DiscordWebhook discordWebhook;
    private boolean expirationTaskStarted;

    // Cache of active auctions keyed by auction id
    // In the order of their numbers, which is nearly the order the menu sorts them in
    private final Map<Integer, AuctionItem> activeAuctions = new ConcurrentSkipListMap<>();

    // Extra listings of the players who are here
    private final Map<UUID, Integer> extraListings = new ConcurrentHashMap<>();

    // Cache of average prices by material name
    private final Map<String, Double> avgPriceCache = new ConcurrentHashMap<>();
    private long lastStatsCacheRefresh = 0;
    private final AtomicBoolean statsRefreshInProgress = new AtomicBoolean();

    public AuctionManager(NexAuctionHouse plugin) {
        this.plugin = plugin;
        if (plugin.getDatabaseManager().isUsingMongoDB()) {
            this.dao = new MongoAuctionDAO(plugin, plugin.getDatabaseManager().getMongoManager());
        } else {
            this.dao = new AuctionDAO(plugin);
        }
        this.discordWebhook = new DiscordWebhook(plugin);
    }

    /**
     * Loads all active auctions from the database into memory.
     */
    public void loadActiveAuctions() {
        if (!Bukkit.isPrimaryThread()) {
            Tasks.global(plugin, this::loadActiveAuctions);
            return;
        }

        if (plugin.getConfigManager().isCrossServerEnabled()) {
            restoreInterruptedLater();
        } else {
            int restored = dao.restoreInterruptedPurchases();
            if (restored > 0) {
                plugin.getLogger().warning(restored + " purchase(s) were cut off when the server stopped; the items are on sale again.");
            }
        }

        List<AuctionItem> auctions = dao.getActiveAuctions();
        if (auctions == null) {
            // Better the listings from before than an empty auction house
            startExpirationTask();
            return;
        }
        activeAuctions.clear();

        for (AuctionItem item : auctions) {
            if (item.isExpired()) {
                // Handle freshly expired items
                expireAuction(item);
            } else {
                activeAuctions.put(item.getId(), item);
            }
        }

        plugin.getLogger().info("Loaded " + activeAuctions.size() + " active auctions.");
        startExpirationTask();
    }

    /**
     * With several servers another one may be in the middle of a purchase right now. No purchase
     * takes a minute, so what is still unfinished then belongs to a server that crashed.
     */
    private void restoreInterruptedLater() {
        List<Integer> unfinished = dao.getInterruptedPurchases();
        if (unfinished.isEmpty()) return;
        Tasks.globalLater(plugin, () -> {
            for (int id : unfinished) {
                if (!dao.transitionAuctionStatus(id, AuctionStatus.PROCESSING, AuctionStatus.ACTIVE)) continue;
                AuctionItem item = dao.getAuctionById(id);
                if (item == null) continue;
                activeAuctions.put(id, item);
                publishCrossServer("CREATE", id);
                plugin.getLogger().warning("The purchase of #" + id
                        + " was cut off when a server stopped; the item is on sale again.");
            }
        }, 20L * 60);
    }

    /**
     * After the database refused to change a listing: gone when somebody else was faster, still
     * for sale when only the connection failed.
     */
    private void keepIfForSale(AuctionItem item) {
        AuctionItem persisted = dao.getAuctionById(item.getId());
        if (persisted == null) activeAuctions.put(item.getId(), item);
        else if (persisted.getStatus() == AuctionStatus.ACTIVE) activeAuctions.put(item.getId(), persisted);
        else activeAuctions.remove(item.getId());
    }

    /**
     * Applies general.expired-item-keep-days. The setting had no effect in earlier versions,
     * so nothing is deleted until it has been active for that many days: nobody loses an
     * item on the day of an update. Bought, won and rescued items are never deleted.
     */
    private void deleteForgottenItems() {
        int days = plugin.getConfigManager().getExpiredItemKeepDays();
        if (days <= 0) return;

        long now = System.currentTimeMillis();
        long keep = days * 86_400_000L;
        File file = new File(plugin.getDataFolder(), "retention.yml");
        YamlConfiguration state = YamlConfiguration.loadConfiguration(file);
        if (!state.contains("active-since")) {
            state.set("active-since", now);
            try {
                state.save(file);
            } catch (IOException exception) {
                plugin.getLogger().warning("Could not write retention.yml: " + exception.getMessage());
            }
            return;
        }
        if (now - state.getLong("active-since") < keep) return;

        int deleted = 0;
        for (ExpiredItem forgotten : dao.getForgottenItems(now - keep)) {
            if (!dao.deleteExpiredItem(forgotten.getId())) continue;
            deleted++;
            // Kept in the logs, from where the staff can bring it back
            dao.logTransaction(0, forgotten.getOwnerUuid(), null, forgotten.getItemStack(), 0, 0, "DELETE", "");
        }
        if (deleted > 0) {
            plugin.getLogger().info("Deleted " + deleted + " returned items nobody collected for " + days
                    + " days (general.expired-item-keep-days).");
        }
    }

    /**
     * Periodically checks for expired auctions every minute.
     */
    private void startExpirationTask() {
        if (expirationTaskStarted) return;
        expirationTaskStarted = true;

        Tasks.globalTimer(plugin, () -> {
            for (AuctionItem item : List.copyOf(activeAuctions.values())) {
                if (item.isExpired()) expireAuction(item);
            }
        }, 20L * 60, 20L * 60); // every 60 seconds

        Tasks.asyncTimer(plugin, this::deleteForgottenItems, 20L * 90, 20L * 3600); // every hour
    }

    public int listItem(Player seller, ItemStack itemStack, double price, String currency) {
        return listItem(seller, itemStack, price, currency, false);
    }

    /**
     * Lists a new item on the auction house.
     * Returns the auction id, or -1 if it failed.
     */
    public synchronized int listItem(Player seller, ItemStack itemStack, double price, String currency, boolean autoRelist) {
        if (writesPausedForMigration()) return -1;
        if (!isValidAuctionAmount(price, currency)) return -1;

        ConfigManager config = plugin.getConfigManager();

        // Determine tax rate for this player
        double taxRate = getPlayerTaxRate(seller);
        if (!isValidSettlementAmount(price, taxRate, currency)) return -1;

        // Determine auction duration for this player
        int durationHours = getPlayerAuctionDuration(seller);
        long now = System.currentTimeMillis();
        long expiresAt = now + (durationHours * 3600000L);

        AuctionItem auctionItem = new AuctionItem(
                0, seller.getUniqueId(), seller.getName(), itemStack,
                price, currency, taxRate, now, expiresAt, AuctionStatus.ACTIVE
        );

        if (autoRelist && config.isAutoRelistEnabled()) {
            auctionItem.setAutoRelist(true);
            auctionItem.setMaxRelists(config.getMaxAutoRelists());
        }

        // Fire API event
        AuctionListEvent listEvent = new AuctionListEvent(seller, auctionItem);
        Bukkit.getPluginManager().callEvent(listEvent);
        if (listEvent.isCancelled()) return -1;

        int id = dao.insertAuction(auctionItem);
        if (id > 0) {
            AuctionItem withId = new AuctionItem(
                    id, seller.getUniqueId(), seller.getName(), itemStack,
                    price, currency, taxRate, now, expiresAt, AuctionStatus.ACTIVE
            );
            if (auctionItem.isAutoRelist()) {
                withId.setAutoRelist(true);
                withId.setMaxRelists(auctionItem.getMaxRelists());
            }
            activeAuctions.put(id, withId);

            // Log the listing
            dao.logTransaction(id, seller.getUniqueId(), null, itemStack, price, 0, "LIST", currency);

            // Cross-server sync
            publishCrossServer("CREATE", id);

            // Discord notification
            discordWebhook.sendListingNotification(seller.getName(), itemStack, price, currency);

            // Broadcast to online players
            broadcastNewListing(seller, itemStack, price, currency, false);
        }

        return id;
    }

    /**
     * Lists the item in one inventory slot and tells the player how it went. The item leaves
     * the slot only for the moment of listing and comes back when the listing fails.
     */
    public boolean sellFromSlot(Player seller, int slot, double price, String currency,
                                boolean bidAuction, boolean autoRelist) {
        ItemStack inSlot = seller.getInventory().getItem(slot);
        if (inSlot == null || inSlot.getType().isAir()) {
            seller.sendMessage(plugin.getLangManager().prefixed("auction.no-item-in-hand"));
            return false;
        }

        ItemStack toSell = inSlot.clone();
        seller.getInventory().setItem(slot, null);
        int id = bidAuction
                ? listBidItem(seller, toSell, price, currency, autoRelist)
                : listItem(seller, toSell, price, currency, autoRelist);
        if (id <= 0) {
            giveBack(seller, slot, toSell);
            seller.sendMessage(plugin.getLangManager().prefixed("auction.list-failed"));
            return false;
        }

        Tasks.save(seller);
        seller.sendMessage(plugin.getLangManager().prefixed(bidAuction ? "bid.listed" : "auction.listed",
                "{item}", getItemLabel(toSell),
                "{price}", plugin.getEconomyManager().format(price, currency)));
        if (autoRelist) {
            seller.sendMessage(plugin.getLangManager().prefixed("auto-relist.enabled",
                    "{max}", String.valueOf(plugin.getConfigManager().getMaxAutoRelists())));
        }
        return true;
    }

    /** Returns an item to its slot, or anywhere else when the slot was filled in the meantime. */
    private void giveBack(Player player, int slot, ItemStack item) {
        ItemStack occupied = player.getInventory().getItem(slot);
        if (occupied == null || occupied.getType().isAir()) {
            player.getInventory().setItem(slot, item);
            return;
        }
        for (ItemStack leftover : player.getInventory().addItem(item).values()) {
            player.getWorld().dropItem(player.getLocation(), leftover);
        }
    }

    public int listBidItem(Player seller, ItemStack itemStack, double startingPrice, String currency) {
        return listBidItem(seller, itemStack, startingPrice, currency, false);
    }

    /**
     * Lists a new bid auction (auction type) on the auction house.
     * Returns the auction id, or -1 if it failed.
     */
    public synchronized int listBidItem(Player seller, ItemStack itemStack, double startingPrice, String currency, boolean autoRelist) {
        if (writesPausedForMigration()) return -1;
        if (!isValidAuctionAmount(startingPrice, currency)) return -1;

        double taxRate = getPlayerTaxRate(seller);
        if (!isValidSettlementAmount(startingPrice, taxRate, currency)) return -1;
        int durationHours = plugin.getConfigManager().getBidDefaultDuration();
        long now = System.currentTimeMillis();
        long expiresAt = now + (durationHours * 3600000L);

        AuctionItem auctionItem = new AuctionItem(
                0, seller.getUniqueId(), seller.getName(), itemStack,
                startingPrice, currency, taxRate, now, expiresAt, AuctionStatus.ACTIVE,
                AuctionType.AUCTION, 0, null, null
        );

        if (autoRelist && plugin.getConfigManager().isAutoRelistEnabled()) {
            auctionItem.setAutoRelist(true);
            auctionItem.setMaxRelists(plugin.getConfigManager().getMaxAutoRelists());
        }

        // Fire API event
        AuctionListEvent listEvent = new AuctionListEvent(seller, auctionItem);
        Bukkit.getPluginManager().callEvent(listEvent);
        if (listEvent.isCancelled()) return -1;

        int id = dao.insertAuction(auctionItem);
        if (id > 0) {
            AuctionItem withId = new AuctionItem(
                    id, seller.getUniqueId(), seller.getName(), itemStack,
                    startingPrice, currency, taxRate, now, expiresAt, AuctionStatus.ACTIVE,
                    AuctionType.AUCTION, 0, null, null
            );
            if (auctionItem.isAutoRelist()) {
                withId.setAutoRelist(true);
                withId.setMaxRelists(auctionItem.getMaxRelists());
            }
            activeAuctions.put(id, withId);
            dao.logTransaction(id, seller.getUniqueId(), null, itemStack, startingPrice, 0, "LIST_AUCTION", currency);

            // Cross-server sync
            publishCrossServer("CREATE", id);

            discordWebhook.sendListingNotification(seller.getName(), itemStack, startingPrice, currency);

            // Broadcast to online players
            broadcastNewListing(seller, itemStack, startingPrice, currency, true);
        }

        return id;
    }

    /**
     * Lists a bundle of items as a single auction.
     * Bundles always use a chest as their marketplace representative so they
     * cannot be mistaken for a normal single-item listing.
     * Returns the auction id, or -1 if it failed.
     */
    public synchronized int listBundle(Player seller, List<ItemStack> items, double price, String currency) {
        if (writesPausedForMigration()) return -1;
        if (!isValidAuctionAmount(price, currency) || items == null || items.isEmpty()) return -1;

        ConfigManager config = plugin.getConfigManager();
        double taxRate = getPlayerTaxRate(seller);
        if (!isValidSettlementAmount(price, taxRate, currency)) return -1;
        int durationHours = getPlayerAuctionDuration(seller);
        long now = System.currentTimeMillis();
        long expiresAt = now + (durationHours * 3600000L);

        ItemStack displayItem = bundleIcon(items.size());

        AuctionItem auctionItem = new AuctionItem(
                0, seller.getUniqueId(), seller.getName(), displayItem,
                price, currency, taxRate, now, expiresAt, AuctionStatus.ACTIVE
        );
        auctionItem.setBundle(true);
        auctionItem.setBundleItems(items);

        // Fire API event
        AuctionListEvent listEvent = new AuctionListEvent(seller, auctionItem);
        Bukkit.getPluginManager().callEvent(listEvent);
        if (listEvent.isCancelled()) return -1;

        int id = dao.insertAuction(auctionItem);
        if (id > 0) {
            AuctionItem withId = new AuctionItem(
                    id, seller.getUniqueId(), seller.getName(), displayItem,
                    price, currency, taxRate, now, expiresAt, AuctionStatus.ACTIVE
            );
            withId.setBundle(true);
            withId.setBundleItems(items);
            activeAuctions.put(id, withId);
            dao.logTransaction(id, seller.getUniqueId(), null, displayItem, price, 0, "LIST_BUNDLE", currency);

            // Cross-server sync
            publishCrossServer("CREATE", id);

            discordWebhook.sendListingNotification(seller.getName(), displayItem, price, currency);

            // Broadcast to online players
            broadcastNewListing(seller, displayItem, price, currency, false);
        }

        return id;
    }

    /** The chest that stands for a bundle in menus, chat, Discord and the history. */
    private ItemStack bundleIcon(int items) {
        ItemStack icon = new ItemStack(Material.CHEST);
        icon.editMeta(meta -> {
            meta.displayName(MiniText.parse(plugin.getLangManager()
                    .getRaw("listing.bundle-name", "{count}", String.valueOf(items))));
            meta.getPersistentDataContainer().set(BUNDLE_ICON, PersistentDataType.BYTE, (byte) 1);
        });
        return icon;
    }

    public static boolean isBundleIcon(ItemStack item) {
        return item.getType() == Material.CHEST && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(BUNDLE_ICON);
    }

    /** With several servers the price or the highest bid may be newer in the database. */
    private AuctionItem newest(AuctionItem cached) {
        if (plugin.getCrossServerManager() == null) return cached;
        AuctionItem persisted = dao.getAuctionById(cached.getId());
        return persisted == null ? cached : persisted;
    }

    /**
     * Processes a purchase of an auction item.
     * Returns true if successful.
     */
    public synchronized boolean purchaseItem(Player buyer, int auctionId) {
        if (writesPausedForMigration()) return false;
        AuctionItem item = activeAuctions.get(auctionId);
        if (item == null || item.isExpired() || item.isBidAuction()
                || !isValidAuctionAmount(item.getPrice(), item.getCurrency())
                || !isValidSettlementAmount(item.getPrice(), item.getTaxRate(), item.getCurrency())) {
            return false;
        }

        AuctionItem newest = newest(item);
        if (newest.getStatus() != AuctionStatus.ACTIVE) {
            activeAuctions.remove(auctionId);
            return false;
        }
        if (Double.compare(newest.getPrice(), item.getPrice()) != 0) {
            activeAuctions.put(auctionId, newest);
            return false;
        }

        // Prevents buying own items
        if (item.getSellerUuid().equals(buyer.getUniqueId())) {
            return false;
        }

        String currency = item.getCurrency();

        // Check buyer's balance
        if (!plugin.getEconomyManager().has(buyer, item.getPrice(), currency)) {
            return false;
        }

        // Check inventory space
        if (emptySlots(buyer) < itemsOf(item).size()) return false;

        // Fire API event
        AuctionPurchaseEvent purchaseEvent = new AuctionPurchaseEvent(buyer, item);
        Bukkit.getPluginManager().callEvent(purchaseEvent);
        if (purchaseEvent.isCancelled()) return false;

        // Claim in the shared database before any irreversible side effect.
        if (!dao.transitionAuctionStatus(auctionId, AuctionStatus.ACTIVE, AuctionStatus.PROCESSING)) {
            keepIfForSale(item);
            return false;
        }
        item.setStatus(AuctionStatus.PROCESSING);
        activeAuctions.remove(auctionId);

        // Cross-server sync: remove from other servers immediately
        publishCrossServer("REMOVE", auctionId);

        // Process economy
        if (!plugin.getEconomyManager().withdraw(buyer, item.getPrice(), currency)) {
            item.setStatus(AuctionStatus.ACTIVE);
            if (dao.transitionAuctionStatus(auctionId, AuctionStatus.PROCESSING, AuctionStatus.ACTIVE)) {
                activeAuctions.put(auctionId, item);
                publishCrossServer("CREATE", auctionId);
            }
            return false;
        }

        double sellerReceives = plugin.getEconomyManager().sellerShare(item.getPrice(), item.getTaxRate(), currency);
        double taxAmount = item.getPrice() - sellerReceives;

        // Pay the seller - direct deposit if online, queue if offline
        Player seller = Bukkit.getPlayer(item.getSellerUuid());
        if (seller != null && seller.isOnline()) {
            if (!plugin.getEconomyManager().deposit(seller, sellerReceives, currency)) {
                queueRevenue(item.getSellerUuid(), item.getSellerName(), sellerReceives, currency,
                        auctionId, item.getItemStack(), buyer.getName());
            }
        } else {
            // Seller is offline - queue revenue for delivery on login
            queueRevenue(item.getSellerUuid(), item.getSellerName(), sellerReceives, currency,
                    auctionId, item.getItemStack(), buyer.getName());
        }

        // Give item(s) to buyer
        for (ItemStack bought : itemsOf(item)) deliverOrStore(buyer, bought, "PURCHASED");
        Tasks.save(buyer);

        // Update database
        item.setStatus(AuctionStatus.SOLD);
        if (!dao.transitionAuctionStatus(auctionId, AuctionStatus.PROCESSING, AuctionStatus.SOLD)) {
            plugin.getLogger().severe("Auction #" + auctionId
                    + " was settled but its database status could not be finalized.");
        }
        dao.logTransaction(auctionId, item.getSellerUuid(), buyer.getUniqueId(),
                item.getItemStack(), item.getPrice(), taxAmount, "SALE", item.getCurrency());

        // Notify seller if online (local or cross-server)
        if (seller != null && seller.isOnline()) {
            if (plugin.getNotificationManager().canReceiveSaleNotification(seller.getUniqueId())) {
                seller.sendMessage(plugin.getLangManager().prefixed("auction.sold",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{price}", plugin.getEconomyManager().format(item.getPrice(), currency),
                        "{tax}", plugin.getEconomyManager().format(taxAmount, currency)));
                plugin.getNotificationManager().playSaleSound(seller);
            }
        } else if (plugin.getCrossServerManager() != null) {
            plugin.getCrossServerManager().publishNotificationWithSound(
                    item.getSellerUuid(), "auction.sold", "ENTITY_EXPERIENCE_ORB_PICKUP",
                    "{item}", getItemLabel(item.getItemStack()),
                    "{price}", plugin.getEconomyManager().format(item.getPrice(), currency),
                    "{tax}", plugin.getEconomyManager().format(taxAmount, currency));
        }

        // Discord notification
        discordWebhook.sendSaleNotification(item.getSellerName(), buyer.getName(),
                item.getItemStack(), item.getPrice(), taxAmount, currency);

        // Notify favorite watchers
        notifyFavoriteWatchers(item, "sold");

        return true;
    }

    /**
     * Places a bid on an auction item.
     * Validates amount, refunds previous highest bidder, applies anti-snipe.
     * Returns true if the bid was placed successfully.
     */
    public synchronized boolean placeBid(Player bidder, int auctionId, double amount) {
        if (writesPausedForMigration()) return false;
        AuctionItem item = activeAuctions.get(auctionId);
        if (item == null || !isValidAuctionAmount(amount, item.getCurrency())
                || !isValidSettlementAmount(amount, item.getTaxRate(), item.getCurrency())) {
            return false;
        }
        if (item.isExpired() || !item.isBidAuction()) {
            return false;
        }

        // Cannot bid on own item
        if (item.getSellerUuid().equals(bidder.getUniqueId())) {
            return false;
        }

        // Cannot bid if already highest bidder
        if (bidder.getUniqueId().equals(item.getHighestBidderUuid())) {
            return false;
        }

        String currency = item.getCurrency();

        // Same rounding as the minimum shown to the player
        if (amount < getMinBid(item)) {
            return false;
        }

        // Check bidder's balance
        if (!plugin.getEconomyManager().has(bidder, amount, currency)) {
            return false;
        }

        // Fire API event
        BidPlaceEvent bidEvent = new BidPlaceEvent(bidder, item, amount);
        Bukkit.getPluginManager().callEvent(bidEvent);
        if (bidEvent.isCancelled()) return false;

        // Capture the state used for the database compare-and-set.
        UUID previousBidderUuid = item.getHighestBidderUuid();
        double previousBidAmount = item.getHighestBid();

        // Withdraw before publishing the bid; a failed database race is compensated below.
        if (!plugin.getEconomyManager().withdraw(bidder, amount, currency)) {
            return false;
        }

        if (!dao.compareAndSetHighestBid(auctionId, previousBidAmount, previousBidderUuid,
                amount, bidder.getUniqueId(), bidder.getName())) {
            if (!plugin.getEconomyManager().deposit(bidder, amount, currency)) {
                queueRevenue(bidder.getUniqueId(), bidder.getName(), amount, currency,
                        auctionId, item.getItemStack(), "BID_RACE_REFUND");
            }
            keepIfForSale(item);
            return false;
        }

        Tasks.save(bidder);

        // Refund previous highest bidder
        if (previousBidderUuid != null && previousBidAmount > 0) {
            Player previousBidder = Bukkit.getPlayer(previousBidderUuid);
            if (previousBidder != null && previousBidder.isOnline()) {
                if (!plugin.getEconomyManager().deposit(previousBidder, previousBidAmount, currency)) {
                    queueRevenue(previousBidderUuid, item.getHighestBidderName(), previousBidAmount,
                            currency, auctionId, item.getItemStack(), "REFUND");
                }
                if (plugin.getNotificationManager().canReceiveBidNotification(previousBidderUuid)) {
                    previousBidder.sendMessage(plugin.getLangManager().prefixed("bid.outbid",
                            "{item}", getItemLabel(item.getItemStack()),
                            "{amount}", plugin.getEconomyManager().format(amount, currency),
                            "{bidder}", bidder.getName()));
                    plugin.getNotificationManager().playBidSound(previousBidder);
                }
            } else {
                // Queue refund for offline player
                queueRevenue(previousBidderUuid, item.getHighestBidderName(), previousBidAmount,
                        currency, auctionId, item.getItemStack(), "REFUND");

                // Cross-server outbid notification
                if (plugin.getCrossServerManager() != null) {
                    plugin.getCrossServerManager().publishNotificationWithSound(
                            previousBidderUuid, "bid.outbid", "ENTITY_ARROW_HIT_PLAYER",
                            "{item}", getItemLabel(item.getItemStack()),
                            "{amount}", plugin.getEconomyManager().format(amount, currency),
                            "{bidder}", bidder.getName());
                }
            }
        }

        // Update the auction with new highest bid
        item.setHighestBid(amount);
        item.setHighestBidderUuid(bidder.getUniqueId());
        item.setHighestBidderName(bidder.getName());
        dao.insertBid(auctionId, bidder.getUniqueId(), bidder.getName(), amount);
        dao.logTransaction(auctionId, item.getSellerUuid(), bidder.getUniqueId(),
                item.getItemStack(), amount, 0, "BID", item.getCurrency());

        // Anti-snipe: extend if bid is within the last X seconds before expiry
        int antiSnipeSeconds = plugin.getConfigManager().getAntiSnipeSeconds();
        long remaining = item.getRemainingTime();
        if (remaining > 0 && remaining < antiSnipeSeconds * 1000L) {
            long newExpiry = System.currentTimeMillis() + (antiSnipeSeconds * 1000L);
            item.setExpiresAt(newExpiry);
            dao.updateAuctionExpiry(auctionId, newExpiry);
        }

        // Cross-server sync
        publishCrossServer("UPDATE", auctionId);

        // Notify seller if online (local or cross-server)
        Player seller = Bukkit.getPlayer(item.getSellerUuid());
        if (seller != null && seller.isOnline()) {
            if (plugin.getNotificationManager().canReceiveBidNotification(seller.getUniqueId())) {
                seller.sendMessage(plugin.getLangManager().prefixed("bid.new-bid-seller",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{bidder}", bidder.getName(),
                        "{amount}", plugin.getEconomyManager().format(amount, currency)));
                plugin.getNotificationManager().playBidSound(seller);
            }
        } else if (plugin.getCrossServerManager() != null) {
            plugin.getCrossServerManager().publishNotificationWithSound(
                    item.getSellerUuid(), "bid.new-bid-seller", "ENTITY_ARROW_HIT_PLAYER",
                    "{item}", getItemLabel(item.getItemStack()),
                    "{bidder}", bidder.getName(),
                    "{amount}", plugin.getEconomyManager().format(amount, currency));
        }

        // Discord notification
        discordWebhook.sendBidNotification(bidder.getName(), item.getSellerName(),
                item.getItemStack(), amount, currency);

        return true;
    }

    /**
     * Cancels an auction and returns the item to the seller.
     */
    public synchronized boolean cancelAuction(Player requester, int auctionId, boolean isAdmin) {
        if (writesPausedForMigration()) return false;
        AuctionItem item = activeAuctions.get(auctionId);
        if (item == null) {
            return false;
        }

        // Only the seller or an admin can cancel
        if (!isAdmin && (requester == null || !item.getSellerUuid().equals(requester.getUniqueId()))) {
            return false;
        }

        // Bid auctions with active bids can only be cancelled by admin
        if (item.isBidAuction() && item.getHighestBid() > 0 && !isAdmin) {
            return false;
        }

        // Another server may have sold or cancelled it in the meantime; only one of them may
        // hand out the item.
        activeAuctions.remove(auctionId);
        if (!dao.transitionAuctionStatus(auctionId, AuctionStatus.ACTIVE, AuctionStatus.CANCELLED)) {
            keepIfForSale(item);
            return false;
        }
        item.setStatus(AuctionStatus.CANCELLED);

        // Fire API event (informational, not cancellable)
        Bukkit.getPluginManager().callEvent(new AuctionCancelEvent(item, requester, isAdmin));

        // Cross-server sync
        publishCrossServer("REMOVE", auctionId);
        dao.logTransaction(auctionId, item.getSellerUuid(), isAdmin && requester != null ? requester.getUniqueId() : null,
                item.getItemStack(), item.getPrice(), 0, isAdmin ? "ADMIN_CANCEL" : "CANCEL", item.getCurrency());

        // Refund highest bidder if this was a bid auction
        if (item.isBidAuction() && item.getHighestBidderUuid() != null && item.getHighestBid() > 0) {
            refundHighestBidder(item);
        }

        handOver(item, item.getSellerUuid(), item.getSellerName(), "CANCELLED");

        // Clean up bids
        if (item.isBidAuction()) {
            dao.deleteBidsByAuction(auctionId);
        }

        // Discord notification
        discordWebhook.sendCancelNotification(item.getSellerName(), item.getItemStack(), item.getPrice(), isAdmin, item.getCurrency());

        // Notify favorite watchers
        notifyFavoriteWatchers(item, "cancelled");

        return true;
    }

    /**
     * Updates the price of an active auction.
     * Only the seller can update the price.
     */
    public synchronized boolean updatePrice(Player seller, int auctionId, double newPrice) {
        if (writesPausedForMigration()) return false;
        AuctionItem item = activeAuctions.get(auctionId);
        if (item == null || !isValidAuctionAmount(newPrice, item.getCurrency())
                || !isValidSettlementAmount(newPrice, item.getTaxRate(), item.getCurrency())) {
            return false;
        }
        if (item == null || item.isExpired()) {
            return false;
        }

        // Cannot edit price of bid auctions
        if (item.isBidAuction()) {
            return false;
        }

        if (!item.getSellerUuid().equals(seller.getUniqueId())) {
            return false;
        }

        double[] limits = getPriceLimits(item);
        if (newPrice < limits[0] || newPrice > limits[1]) {
            return false;
        }

        double oldPrice = item.getPrice();
        item.setPrice(newPrice);

        if (dao.updateAuctionPrice(auctionId, newPrice)) {
            dao.logTransaction(auctionId, seller.getUniqueId(), null,
                    item.getItemStack(), newPrice, 0, "PRICE_UPDATE", item.getCurrency());

            // Cross-server sync
            publishCrossServer("UPDATE", auctionId);

            discordWebhook.sendPriceUpdateNotification(seller.getName(), item.getItemStack(), oldPrice, newPrice, item.getCurrency());
            return true;
        }

        // Revert on failure
        item.setPrice(oldPrice);
        return false;
    }

    /**
     * Extends the duration of an active auction.
     * Only the seller can extend the duration.
     */
    public synchronized boolean extendDuration(Player seller, int auctionId, int additionalHours) {
        if (writesPausedForMigration()) return false;
        AuctionItem item = activeAuctions.get(auctionId);
        if (item == null || item.isExpired()) {
            return false;
        }

        if (!item.getSellerUuid().equals(seller.getUniqueId())) {
            return false;
        }

        int maxDuration = plugin.getConfigManager().getMaxAuctionDuration();
        long maxExpiresAt = item.getCreatedAt() + (maxDuration * 3600000L);
        long newExpiresAt = item.getExpiresAt() + (additionalHours * 3600000L);

        // Cap at max duration
        if (newExpiresAt > maxExpiresAt) {
            newExpiresAt = maxExpiresAt;
        }

        // Already at or past max
        if (newExpiresAt <= item.getExpiresAt()) {
            return false;
        }

        long oldExpiry = item.getExpiresAt();
        item.setExpiresAt(newExpiresAt);

        if (dao.updateAuctionExpiry(auctionId, newExpiresAt)) {
            dao.logTransaction(auctionId, seller.getUniqueId(), null,
                    item.getItemStack(), item.getPrice(), 0, "EXTEND", item.getCurrency());

            // Cross-server sync
            publishCrossServer("UPDATE", auctionId);

            return true;
        }

        // Revert on failure
        item.setExpiresAt(oldExpiry);
        return false;
    }

    /**
     * Moves an expired auction out of active list and into expired items.
     * For bid auctions with a winner, completes the sale.
     * In cross-server mode, uses distributed locking to prevent double processing.
     */
    private synchronized void expireAuction(AuctionItem item) {
        if (writesPausedForMigration()) return;

        // In cross-server mode, acquire distributed lock before processing
        CrossServerManager csm = plugin.getCrossServerManager();
        if (csm != null) {
            if (!csm.tryLockExpiration(item.getId())) {
                // Another server is handling this expiration
                activeAuctions.remove(item.getId());
                return;
            }
        }

        activeAuctions.remove(item.getId());

        AuctionItem newest = newest(item);
        if (newest.getStatus() == AuctionStatus.ACTIVE && !newest.isExpired()) {
            // Extended or bid on in the last moment on another server
            activeAuctions.put(item.getId(), newest);
            return;
        }
        item = newest;

        // Cross-server sync
        publishCrossServer("REMOVE", item.getId());

        // Fire API event (informational, not cancellable)
        boolean hadWinner = item.isBidAuction() && item.getHighestBidderUuid() != null && item.getHighestBid() > 0;
        Bukkit.getPluginManager().callEvent(new AuctionExpireEvent(item, hadWinner));

        if (item.isBidAuction() && item.getHighestBidderUuid() != null && item.getHighestBid() > 0) {
            // Bid auction with a winner - complete the sale
            completeAuction(item);
        } else {
            // Try auto-relist before moving to expired
            if (tryAutoRelist(item)) {
                return;
            }

            // BIN auction expired with no buyer, or bid auction with no bids
            if (!dao.transitionAuctionStatus(item.getId(), AuctionStatus.ACTIVE, AuctionStatus.EXPIRED)) {
                keepIfForSale(item); // tried again a minute later
                return;
            }
            item.setStatus(AuctionStatus.EXPIRED);
            if (item.isBundle()) {
                for (ItemStack bundleItem : item.getBundleItems()) {
                    dao.insertExpiredItem(item.getSellerUuid(), item.getSellerName(), bundleItem, "EXPIRED");
                }
            } else {
                dao.insertExpiredItem(item.getSellerUuid(), item.getSellerName(), item.getItemStack(), "EXPIRED");
            }
            dao.logTransaction(item.getId(), item.getSellerUuid(), null,
                    item.getItemStack(), item.getPrice(), 0, "EXPIRE", item.getCurrency());

            // Clean up bids if it was a bid auction with no bids
            if (item.isBidAuction()) {
                dao.deleteBidsByAuction(item.getId());
            }

            // Notify seller if online
            Player seller = Bukkit.getPlayer(item.getSellerUuid());
            if (seller != null && seller.isOnline()) {
                if (item.isAutoRelist() && item.getRelistCount() >= item.getMaxRelists()) {
                    seller.sendMessage(plugin.getLangManager().prefixed("auto-relist.limit-reached",
                            "{item}", getItemLabel(item.getItemStack())));
                } else if (plugin.getNotificationManager().canReceiveSaleNotification(seller.getUniqueId())) {
                    seller.sendMessage(plugin.getLangManager().prefixed("auction.expired",
                            "{item}", getItemLabel(item.getItemStack())));
                }
            }

            // Notify favorite watchers
            notifyFavoriteWatchers(item, "expired");
        }
    }

    /**
     * Attempts to auto-relist an expired auction.
     * Returns true if the item was successfully relisted.
     */
    private boolean tryAutoRelist(AuctionItem item) {
        if (!plugin.getConfigManager().isAutoRelistEnabled()) return false;
        if (!item.isAutoRelist()) return false;
        if (item.getRelistCount() >= item.getMaxRelists()) return false;

        double costPercent = plugin.getConfigManager().getAutoRelistCostPercent();
        double cost = item.getPrice() * (costPercent / 100.0);

        if (cost > 0) {
            Player seller = Bukkit.getPlayer(item.getSellerUuid());
            if (seller == null || !seller.isOnline()) return false;
            if (!plugin.getEconomyManager().has(seller, cost, item.getCurrency())) {
                seller.sendMessage(plugin.getLangManager().prefixed("auto-relist.failed-balance",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{cost}", plugin.getEconomyManager().format(cost, item.getCurrency())));
                return false;
            }
            if (!plugin.getEconomyManager().withdraw(seller, cost, item.getCurrency())) {
                return false;
            }
        }

        int newRelistCount = item.getRelistCount() + 1;
        item.setRelistCount(newRelistCount);

        // For as long as before, which also keeps the longer time a permission gave the seller
        long previousCreatedAt = item.getCreatedAt();
        long previousExpiresAt = item.getExpiresAt();
        long longest = Math.max(1, plugin.getConfigManager().getMaxAuctionDuration()) * 3600000L;
        long duration = Math.clamp(previousExpiresAt - previousCreatedAt, 3600000L, longest);
        long now = System.currentTimeMillis();
        long newExpiresAt = now + duration;
        item.setCreatedAt(now);
        item.setExpiresAt(newExpiresAt);
        item.setStatus(AuctionStatus.ACTIVE);

        // Reset bid data for bid auctions with no winner
        if (item.isBidAuction()) {
            item.setHighestBid(0);
            item.setHighestBidderUuid(null);
            item.setHighestBidderName(null);
            dao.deleteBidsByAuction(item.getId());
        }

        if (!dao.updateAutoRelistData(item.getId(), newRelistCount, now, newExpiresAt)) {
            if (cost > 0) {
                Player seller = Bukkit.getPlayer(item.getSellerUuid());
                if (seller != null && seller.isOnline()
                        && !plugin.getEconomyManager().deposit(seller, cost, item.getCurrency())) {
                    queueRevenue(item.getSellerUuid(), item.getSellerName(), cost, item.getCurrency(),
                            item.getId(), item.getItemStack(), "RELIST_REFUND");
                }
            }
            item.setRelistCount(newRelistCount - 1);
            item.setCreatedAt(previousCreatedAt);
            item.setExpiresAt(previousExpiresAt);
            item.setStatus(AuctionStatus.EXPIRED);
            return false;
        }
        activeAuctions.put(item.getId(), item);

        // Cross-server sync: notify other servers of the re-listed auction
        publishCrossServer("CREATE", item.getId());

        dao.logTransaction(item.getId(), item.getSellerUuid(), null,
                item.getItemStack(), item.getPrice(), cost, "AUTO_RELIST", item.getCurrency());

        // Discord notification
        discordWebhook.sendAutoRelistNotification(item.getSellerName(), item.getItemStack(),
                item.getPrice(), newRelistCount, item.getCurrency());

        // Notify seller if online
        Player seller = Bukkit.getPlayer(item.getSellerUuid());
        if (seller != null && seller.isOnline()) {
            if (plugin.getNotificationManager().canReceiveSaleNotification(seller.getUniqueId())) {
                seller.sendMessage(plugin.getLangManager().prefixed("auto-relist.relisted",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{count}", String.valueOf(newRelistCount)));
                plugin.getNotificationManager().playSaleSound(seller);
            }
        }

        return true;
    }

    /**
     * Completes a bid auction: gives the item to the winner and pays the seller.
     */
    private void completeAuction(AuctionItem item) {
        if (!dao.transitionAuctionStatus(item.getId(), AuctionStatus.ACTIVE, AuctionStatus.SOLD)) {
            keepIfForSale(item); // tried again a minute later
            return;
        }
        item.setStatus(AuctionStatus.SOLD);

        double salePrice = item.getHighestBid();
        String currency = item.getCurrency();
        double sellerReceives = plugin.getEconomyManager().sellerShare(salePrice, item.getTaxRate(), currency);
        double taxAmount = salePrice - sellerReceives;

        // Pay the seller
        Player seller = Bukkit.getPlayer(item.getSellerUuid());
        if (seller != null && seller.isOnline()) {
            if (!plugin.getEconomyManager().deposit(seller, sellerReceives, currency)) {
                queueRevenue(item.getSellerUuid(), item.getSellerName(), sellerReceives, currency,
                        item.getId(), item.getItemStack(), item.getHighestBidderName());
            }
            if (plugin.getNotificationManager().canReceiveSaleNotification(seller.getUniqueId())) {
                seller.sendMessage(plugin.getLangManager().prefixed("bid.auction-won-seller",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{winner}", item.getHighestBidderName(),
                        "{price}", plugin.getEconomyManager().format(salePrice, currency),
                        "{tax}", plugin.getEconomyManager().format(taxAmount, currency)));
                plugin.getNotificationManager().playSaleSound(seller);
            }
        } else {
            queueRevenue(item.getSellerUuid(), item.getSellerName(), sellerReceives,
                    currency, item.getId(), item.getItemStack(), item.getHighestBidderName());

            // Cross-server seller notification
            if (plugin.getCrossServerManager() != null) {
                plugin.getCrossServerManager().publishNotificationWithSound(
                        item.getSellerUuid(), "bid.auction-won-seller", "ENTITY_EXPERIENCE_ORB_PICKUP",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{winner}", item.getHighestBidderName(),
                        "{price}", plugin.getEconomyManager().format(salePrice, currency),
                        "{tax}", plugin.getEconomyManager().format(taxAmount, currency));
            }
        }

        // Give item(s) to winner, or keep them in /ah expired when there is no room or nobody online
        Player winner = Bukkit.getPlayer(item.getHighestBidderUuid());
        if (winner != null && winner.isOnline()) {
            if (plugin.getNotificationManager().canReceiveSaleNotification(winner.getUniqueId())) {
                winner.sendMessage(plugin.getLangManager().prefixed("bid.auction-won-buyer",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{price}", plugin.getEconomyManager().format(salePrice, currency)));
                plugin.getNotificationManager().playSaleSound(winner);
            }
        }
        handOver(item, item.getHighestBidderUuid(), item.getHighestBidderName(), "AUCTION_WON");

        dao.logTransaction(item.getId(), item.getSellerUuid(), item.getHighestBidderUuid(),
                item.getItemStack(), salePrice, taxAmount, "AUCTION_COMPLETE", item.getCurrency());

        // Clean up bids
        dao.deleteBidsByAuction(item.getId());

        // Discord notification
        discordWebhook.sendAuctionWonNotification(item.getHighestBidderName(), item.getSellerName(),
                item.getItemStack(), salePrice, currency);

        // Notify favorite watchers
        notifyFavoriteWatchers(item, "sold");
    }

    /** The item, or everything in the bundle. */
    public static List<ItemStack> itemsOf(AuctionItem auction) {
        return auction.isBundle() ? auction.getBundleItems() : List.of(auction.getItemStack());
    }

    /**
     * Gives the listing's items to a player who may be anywhere: into the inventory when the
     * player is here and has room, into /ah expired otherwise.
     */
    private void handOver(AuctionItem auction, UUID ownerUuid, String ownerName, String reason) {
        List<ItemStack> items = itemsOf(auction);
        Runnable store = () -> {
            for (ItemStack item : items) dao.insertExpiredItem(ownerUuid, ownerName, item, reason);
        };
        Player owner = Bukkit.getPlayer(ownerUuid);
        if (owner == null) {
            store.run();
            return;
        }
        Tasks.nowOnPlayer(plugin, owner, () -> {
            if (emptySlots(owner) >= items.size()) {
                for (ItemStack item : items) deliverOrStore(owner, item, reason);
                Tasks.save(owner);
            } else {
                store.run();
                tellStored(owner, auction);
            }
        }, store);
    }

    public static int emptySlots(Player player) {
        int empty = 0;
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot == null || slot.getType().isAir()) empty++;
        }
        return empty;
    }

    /**
     * Refunds the highest bidder of a bid auction.
     */
    private void refundHighestBidder(AuctionItem item) {
        Player bidder = Bukkit.getPlayer(item.getHighestBidderUuid());
        String currency = item.getCurrency();
        if (bidder != null && bidder.isOnline()) {
            if (!plugin.getEconomyManager().deposit(bidder, item.getHighestBid(), currency)) {
                queueRevenue(item.getHighestBidderUuid(), item.getHighestBidderName(),
                        item.getHighestBid(), currency, item.getId(), item.getItemStack(), "REFUND");
            }
            bidder.sendMessage(plugin.getLangManager().prefixed("bid.refund",
                    "{item}", getItemLabel(item.getItemStack()),
                    "{amount}", plugin.getEconomyManager().format(item.getHighestBid(), currency)));
        } else {
            queueRevenue(item.getHighestBidderUuid(), item.getHighestBidderName(),
                    item.getHighestBid(), currency, item.getId(), item.getItemStack(), "REFUND");
            if (plugin.getCrossServerManager() != null) {
                plugin.getCrossServerManager().publishNotification(item.getHighestBidderUuid(), "bid.refund",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{amount}", plugin.getEconomyManager().format(item.getHighestBid(), currency));
            }
        }
    }

    // -- Permission-based limit helpers --

    /** How many listings the player may have: from the permissions, plus what an admin gave. */
    public int getPlayerListingLimit(Player player) {
        return Math.max(0, getPermissionListingLimit(player) + getExtraListings(player.getUniqueId()));
    }

    public int getExtraListings(UUID playerUuid) {
        return extraListings.computeIfAbsent(playerUuid, dao::getExtraListings);
    }

    public boolean setExtraListings(UUID playerUuid, int amount) {
        if (!dao.setExtraListings(playerUuid, amount)) return false;
        if (Bukkit.getPlayer(playerUuid) != null) extraListings.put(playerUuid, amount);
        return true;
    }

    /** Forgets a player who left; another server may change the number in the meantime. */
    public void unloadExtraListings(UUID playerUuid) {
        extraListings.remove(playerUuid);
    }

    public int getPermissionListingLimit(Player player) {
        int limit = plugin.getConfigManager().getDefaultListingLimit();

        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            String perm = info.getPermission();
            if (perm.startsWith("nexauctions.limit.") && info.getValue()) {
                try {
                    int value = Integer.parseInt(perm.substring("nexauctions.limit.".length()));
                    limit = Math.max(limit, value);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return limit;
    }

    public int getPlayerActiveListings(UUID playerUuid) {
        int count = 0;
        for (AuctionItem item : activeAuctions.values()) {
            if (item.getSellerUuid().equals(playerUuid)) {
                count++;
            }
        }
        return count;
    }

    public int getPlayerActiveBundles(UUID playerUuid) {
        int count = 0;
        for (AuctionItem item : activeAuctions.values()) {
            if (item.getSellerUuid().equals(playerUuid) && item.isBundle()) {
                count++;
            }
        }
        return count;
    }

    public int getPlayerAuctionDuration(Player player) {
        int hours = plugin.getConfigManager().getDefaultAuctionDuration();

        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            String perm = info.getPermission();
            if (perm.startsWith("nexauctions.time.") && info.getValue()) {
                try {
                    int value = Integer.parseInt(perm.substring("nexauctions.time.".length()));
                    hours = Math.max(hours, value);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return Math.min(hours, plugin.getConfigManager().getMaxAuctionDuration());
    }

    public double getPlayerTaxRate(Player player) {
        if (!plugin.getConfigManager().isTaxEnabled()) {
            return 0;
        }
        if (player.hasPermission("nexauctions.bypass.tax")) {
            return 0;
        }

        double rate = plugin.getConfigManager().getDefaultTaxRate();

        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            String perm = info.getPermission();
            if (perm.startsWith("nexauctions.tax.") && info.getValue()) {
                try {
                    double value = Double.parseDouble(perm.substring("nexauctions.tax.".length()));
                    rate = Math.min(rate, value); // lower tax is a VIP perk
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return Math.clamp(rate, 0, 100);
    }

    // -- May this item be listed? --

    /** The language key that explains why the player may not list the item, or null when they may. */
    public String whyNotListable(Player player, ItemStack item) {
        if (!player.hasPermission("nexauctions.bypass.blacklist") && isBlacklisted(item)) {
            return "auction.blacklisted-item";
        }
        // For everybody: such an item slows the menu down for whoever opens it
        return isTooLarge(item) ? "auction.item-too-large" : null;
    }

    public boolean isTooLarge(ItemStack item) {
        long limit = plugin.getConfigManager().getMaxItemBytes();
        return limit > 0 && ItemSerializer.sizeOf(item, limit) > limit;
    }

    public boolean isBlacklisted(ItemStack itemStack) {
        return isBlacklisted(itemStack, 0);
    }

    private boolean isBlacklisted(ItemStack itemStack, int depth) {
        if (itemStack == null || itemStack.getType().isAir()) return false;
        ConfigManager config = plugin.getConfigManager();
        String material = itemStack.getType().name();

        // Whitelist mode: only listed materials, and the other rules still apply to those
        if (config.isWhitelistMode() && !config.getWhitelistMaterials().contains(material)) return true;
        if (config.getBlacklistedMaterials().contains(material)) return true;

        // Custom item ID (e.g. "itemsadder:custom_sword")
        if (plugin.getItemHookManager() != null) {
            String customId = plugin.getItemHookManager().getCustomItemId(itemStack);
            if (customId != null && config.getBlacklistedCustomItems().contains(customId)) return true;
        }

        if (!itemStack.hasItemMeta()) return false;
        ItemMeta meta = itemStack.getItemMeta();
        if (hasBlockedLore(meta) || hasBlockedEnchantment(meta) || hasBlockedTag(meta)) return true;

        // A blocked item must not pass inside a shulker box or a bundle
        if (depth >= 4) return false;
        for (ItemStack content : contentsOf(meta)) {
            if (isBlacklisted(content, depth + 1)) return true;
        }
        return false;
    }

    private boolean hasBlockedLore(ItemMeta meta) {
        List<Component> lore = meta.lore();
        List<String> keywords = plugin.getConfigManager().getBlacklistedLoreKeywords();
        if (lore == null || keywords.isEmpty()) return false;
        for (Component line : lore) {
            String plain = PlainTextComponentSerializer.plainText().serialize(line).toLowerCase(Locale.ROOT);
            for (String keyword : keywords) {
                if (!keyword.isBlank() && plain.contains(keyword.toLowerCase(Locale.ROOT))) return true;
            }
        }
        return false;
    }

    private boolean hasBlockedEnchantment(ItemMeta meta) {
        List<String> blocked = plugin.getConfigManager().getBlacklistedEnchantments();
        if (blocked.isEmpty()) return false;
        Set<Enchantment> enchantments = new HashSet<>(meta.getEnchants().keySet());
        if (meta instanceof EnchantmentStorageMeta book) enchantments.addAll(book.getStoredEnchants().keySet());
        for (Enchantment enchantment : enchantments) {
            if (blocked.contains(enchantment.getKey().getKey().toUpperCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private boolean hasBlockedTag(ItemMeta meta) {
        for (String tag : plugin.getConfigManager().getBlacklistedNbtTags()) {
            // A tag that is not written as "plugin:key" cannot exist on an item
            NamespacedKey key = tag.contains(":") ? NamespacedKey.fromString(tag.toLowerCase(Locale.ROOT)) : null;
            if (key != null && meta.getPersistentDataContainer().has(key)) return true;
        }
        return false;
    }

    /** What is inside a shulker box, a filled chest or barrel, or a bundle; empty places are null. */
    public static List<ItemStack> contentsOf(ItemMeta meta) {
        if (meta instanceof BundleMeta bundle) return bundle.getItems();
        if (meta instanceof BlockStateMeta block && block.hasBlockState()
                && block.getBlockState() instanceof Container container) {
            return Arrays.asList(container.getSnapshotInventory().getContents());
        }
        return List.of();
    }

    /**
     * Checks if the player's current world is disabled for auction house usage.
     */
    public boolean isWorldDisabled(Player player) {
        List<String> disabledWorlds = plugin.getConfigManager().getDisabledWorlds();
        return disabledWorlds.contains(player.getWorld().getName());
    }

    /**
     * Returns per-material price limits for the given material, or null if none configured.
     */
    public double[] getMaterialPriceLimits(String materialName) {
        return plugin.getConfigManager().getMaterialPriceLimits().get(materialName.toUpperCase(Locale.ROOT));
    }

    /** The lowest and highest price this listing may have, for its material and in general. */
    public double[] getPriceLimits(AuctionItem item) {
        double min = plugin.getConfigManager().getMinPrice();
        double max = plugin.getConfigManager().getMaxPrice();
        double[] material = item.isBundle() ? null : getMaterialPriceLimits(item.getItemStack().getType().name());
        return material == null
                ? new double[]{min, max}
                : new double[]{Math.max(min, material[0]), Math.min(max, material[1])};
    }

    // -- Utility --

    public int getActiveAuctionCount() {
        return activeAuctions.size();
    }

    /** What the listing can be found by: its seller, and the name and material of every item in it. */
    public static AuctionItem.Texts textsOf(AuctionItem auction) {
        return auction.texts(() -> {
            StringBuilder search = new StringBuilder(SearchTextNormalizer.normalize(auction.getSellerName()));
            for (ItemStack item : itemsOf(auction)) {
                search.append('\n').append(SearchTextNormalizer.normalize(getItemName(item)))
                        .append('\n').append(SearchTextNormalizer.normalize(item.getType().name()));
            }
            return new AuctionItem.Texts(getItemName(auction.getItemStack()).toLowerCase(Locale.ROOT),
                    search.toString(), System.currentTimeMillis());
        });
    }

    public Collection<AuctionItem> getActiveAuctionsList() {
        return activeAuctions.values().stream().map(AuctionItem::snapshot).toList();
    }

    public AuctionItem getAuction(int id) {
        AuctionItem item = activeAuctions.get(id);
        return item != null ? item.snapshot() : null;
    }

    public AuctionDAO getDao() {
        return dao;
    }

    public void saveAll() {
        // Active auctions are already persisted in the database,
        // this is just a safety checkpoint
        plugin.getLogger().info("Auction data saved. (" + activeAuctions.size() + " active auctions)");
    }

    public double getMinBid(AuctionItem item) {
        double incrementPercent = plugin.getConfigManager().getBidMinIncrementPercent();
        if (item.getHighestBid() > 0) {
            double next = Math.ceil(item.getHighestBid() * (1 + incrementPercent / 100.0) * 100) / 100.0;
            // Without a step the same amount would already count as a higher bid
            if (next <= item.getHighestBid()) next = item.getHighestBid() + 0.01;
            return plugin.getEconomyManager().roundUp(next, item.getCurrency());
        }
        return item.getPrice();
    }

    public DiscordWebhook getDiscordWebhook() {
        return discordWebhook;
    }

    // -- Favorites --

    public boolean addFavorite(Player player, int auctionId) {
        int maxFavorites = plugin.getConfigManager().getMaxFavorites();
        int currentCount = dao.getFavoriteCount(player.getUniqueId());
        if (currentCount >= maxFavorites) {
            return false;
        }
        return dao.addFavorite(player.getUniqueId(), auctionId);
    }

    public boolean removeFavorite(Player player, int auctionId) {
        return dao.removeFavorite(player.getUniqueId(), auctionId);
    }

    public boolean isFavorited(UUID playerUuid, int auctionId) {
        return dao.isFavorited(playerUuid, auctionId);
    }

    public List<AuctionItem> getFavoriteAuctions(UUID playerUuid) {
        List<Integer> ids = dao.getFavoriteAuctionIds(playerUuid);
        List<AuctionItem> favorites = new ArrayList<>();
        for (int id : ids) {
            AuctionItem item = activeAuctions.get(id);
            if (item != null && !item.isExpired()) {
                favorites.add(item.snapshot());
            }
        }
        return favorites;
    }

    /**
     * Notifies players who favorited an auction that it has been sold or cancelled.
     * Sends cross-server notifications when the watcher is not on this server.
     */
    public void notifyFavoriteWatchers(AuctionItem item, String reason) {
        List<UUID> watchers = dao.getPlayersWhoFavorited(item.getId());
        String langKey = switch (reason) {
            case "sold" -> "favorites.notify-sold";
            case "cancelled" -> "favorites.notify-cancelled";
            case "expired" -> "favorites.notify-expired";
            default -> null;
        };
        if (langKey == null) return;

        for (UUID watcherUuid : watchers) {
            // Don't notify the seller
            if (watcherUuid.equals(item.getSellerUuid())) continue;

            // Check if this player wants favorite notifications
            if (!plugin.getNotificationManager().canReceiveFavoriteNotification(watcherUuid)) continue;

            Player watcher = Bukkit.getPlayer(watcherUuid);
            if (watcher != null && watcher.isOnline()) {
                watcher.sendMessage(plugin.getLangManager().prefixed(langKey,
                        "{item}", getItemLabel(item.getItemStack()),
                        "{seller}", item.getSellerName()));
                plugin.getNotificationManager().playFavoriteSound(watcher);
            } else if (plugin.getCrossServerManager() != null) {
                plugin.getCrossServerManager().publishNotificationWithSound(
                        watcherUuid, langKey, "BLOCK_NOTE_BLOCK_CHIME",
                        "{item}", getItemLabel(item.getItemStack()),
                        "{seller}", item.getSellerName());
            }
        }
        // Clean up favorites for this auction
        dao.deleteFavoritesByAuction(item.getId());
    }

    public static String getItemName(ItemStack itemStack) {
        // Try custom item hooks first
        NexAuctionHouse instance = NexAuctionHouse.getInstance();
        if (instance != null && instance.getItemHookManager() != null) {
            String customName = instance.getItemHookManager().getCustomItemName(itemStack);
            if (customName != null) return MiniText.stripLegacy(customName);
        }

        if (itemStack.hasItemMeta() && itemStack.getItemMeta().hasDisplayName()) {
            return MiniText.stripLegacy(PlainTextComponentSerializer.plainText()
                    .serialize(itemStack.getItemMeta().displayName()));
        }
        // Format material name: DIAMOND_SWORD -> Diamond Sword
        String name = itemStack.getType().name().replace("_", " ");
        StringBuilder formatted = new StringBuilder();
        for (String word : name.split(" ")) {
            if (!formatted.isEmpty()) formatted.append(" ");
            formatted.append(word.charAt(0)).append(word.substring(1).toLowerCase(Locale.ROOT));
        }
        return formatted.toString();
    }

    /**
     * The item's name for chat and menus. An item without a name of its own is written as a
     * translation tag, so every player reads it in the language of their game.
     */
    public static String getItemLabel(ItemStack itemStack) {
        NexAuctionHouse instance = NexAuctionHouse.getInstance();
        boolean named = itemStack.hasItemMeta() && itemStack.getItemMeta().hasDisplayName()
                || instance != null && instance.getItemHookManager() != null
                && instance.getItemHookManager().getCustomItemName(itemStack) != null;
        return named ? getItemName(itemStack) : "<lang:" + itemStack.translationKey() + ">";
    }

    private void deliverOrStore(Player recipient, ItemStack itemStack, String reason) {
        Map<Integer, ItemStack> leftovers = recipient.getInventory().addItem(itemStack.clone());
        for (ItemStack leftover : leftovers.values()) {
            if (!dao.insertExpiredItem(recipient.getUniqueId(), recipient.getName(), leftover, reason)) {
                // The database did not take it: better at the player's feet than gone
                recipient.getWorld().dropItem(recipient.getLocation(), leftover);
            }
        }
    }

    /** Tells a player that an item is in /ah expired because the inventory had no room for it. */
    private void tellStored(Player player, AuctionItem item) {
        if (player == null || !player.isOnline()) return;
        player.sendMessage(plugin.getLangManager().prefixed("auction.stored",
                "{item}", getItemLabel(item.getItemStack())));
    }

    private void queueRevenue(UUID playerUuid, String playerName, double amount, String currency,
                              int auctionId, ItemStack itemStack, String counterparty) {
        dao.insertPendingRevenue(playerUuid, playerName, amount, currency, auctionId,
                getItemLabel(itemStack), counterparty);
        // The player may be on another server of the network
        CrossServerManager csm = plugin.getCrossServerManager();
        if (csm != null) csm.publishRevenue(playerUuid);
    }

    private boolean isValidAuctionAmount(double amount, String currency) {
        return Double.isFinite(amount) && amount > 0
                && amount >= plugin.getConfigManager().getMinPrice()
                && amount <= plugin.getConfigManager().getMaxPrice()
                && plugin.getEconomyManager().supportsAmount(amount, currency);
    }

    private boolean isValidSettlementAmount(double grossAmount, double taxRate, String currency) {
        return plugin.getEconomyManager().supportsAmount(
                plugin.getEconomyManager().sellerShare(grossAmount, taxRate, currency), currency);
    }

    private boolean writesPausedForMigration() {
        return plugin.getMigrationManager() != null
                && plugin.getMigrationManager().isMigrationInProgress();
    }

    // -- Price History & Statistics --

    /**
     * Returns the cached average price for a material. Refreshes cache if stale.
     */
    public double getAveragePrice(String materialName) {
        refreshStatsCacheIfNeeded();
        return avgPriceCache.getOrDefault(materialName.toUpperCase(Locale.ROOT), 0.0);
    }

    /**
     * Refreshes the average price cache if it has expired.
     */
    private void refreshStatsCacheIfNeeded() {
        long cacheDuration = plugin.getConfigManager().getStatsCacheDurationMinutes() * 60000L;
        if (System.currentTimeMillis() - lastStatsCacheRefresh < cacheDuration) return;

        refreshStatsCache();
    }

    /**
     * Forces a refresh of the statistics cache.
     * Computes average prices from transaction logs for all materials
     * sold within the configured rolling time window.
     */
    public void refreshStatsCache() {
        if (!statsRefreshInProgress.compareAndSet(false, true)) return;

        Tasks.async(plugin, () -> {
            try {
                int windowDays = plugin.getConfigManager().getAveragePriceWindowDays();
                Map<String, Double> freshCache = dao.getAllAveragePrices(windowDays);
                avgPriceCache.clear();
                avgPriceCache.putAll(freshCache);
                lastStatsCacheRefresh = System.currentTimeMillis();
            } finally {
                statsRefreshInProgress.set(false);
            }
        });
    }

    /**
     * Broadcasts a new listing to all online players except the seller.
     */
    private void broadcastNewListing(Player seller, ItemStack itemStack, double price, String currency, boolean isBid) {
        if (!plugin.getConfigManager().areNewListingBroadcastsEnabled()) return;
        String itemName = getItemLabel(itemStack);
        String priceStr = plugin.getEconomyManager().format(price, currency);
        String langKey = isBid ? "auction.broadcast-bid" : "auction.broadcast";

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!plugin.getConfigManager().shouldBroadcastToSeller()
                    && online.getUniqueId().equals(seller.getUniqueId())) continue;
            online.sendMessage(plugin.getLangManager().prefixed(langKey,
                    "{seller}", seller.getName(),
                    "{item}", itemName,
                    "{price}", priceStr));
        }
    }

    // -- Cross-server cache management --

    /**
     * Adds an auction to the local active cache (called by CrossServerManager for remote auctions).
     */
    public void addToCache(AuctionItem item) {
        activeAuctions.put(item.getId(), item);
    }

    /**
     * Removes an auction from the local active cache (called by CrossServerManager for remote events).
     */
    public void removeFromCache(int auctionId) {
        activeAuctions.remove(auctionId);
    }

    /**
     * Publishes a cross-server event if cross-server mode is active.
     */
    private void publishCrossServer(String type, int auctionId) {
        CrossServerManager csm = plugin.getCrossServerManager();
        if (csm == null) return;

        switch (type) {
            case "CREATE" -> csm.publishCreate(auctionId);
            case "REMOVE" -> csm.publishRemove(auctionId, "REMOVED");
            case "UPDATE" -> csm.publishUpdate(auctionId);
        }
    }
}
