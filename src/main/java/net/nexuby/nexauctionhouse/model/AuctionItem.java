package net.nexuby.nexauctionhouse.model;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class AuctionItem {

    private final int id;
    private final UUID sellerUuid;
    private final String sellerName;
    private final ItemStack itemStack;
    private double price;
    private final String currency;
    private final double taxRate;
    private long createdAt;
    private long expiresAt;
    private AuctionStatus status;
    private final AuctionType auctionType;
    private double highestBid;
    private UUID highestBidderUuid;
    private String highestBidderName;
    private boolean autoRelist;
    private int relistCount;
    private int maxRelists;
    private boolean bundle;
    private List<ItemStack> bundleItems;
    private final AtomicReference<Texts> texts;

    public AuctionItem(int id, UUID sellerUuid, String sellerName, ItemStack itemStack,
                       double price, String currency, double taxRate, long createdAt, long expiresAt, AuctionStatus status) {
        this(id, sellerUuid, sellerName, itemStack, price, currency, taxRate, createdAt, expiresAt, status, AuctionType.BIN, 0, null, null);
    }

    public AuctionItem(int id, UUID sellerUuid, String sellerName, ItemStack itemStack,
                       double price, String currency, double taxRate, long createdAt, long expiresAt, AuctionStatus status,
                       AuctionType auctionType, double highestBid, UUID highestBidderUuid, String highestBidderName) {
        this.texts = new AtomicReference<>();
        this.id = id;
        this.sellerUuid = sellerUuid;
        this.sellerName = sellerName;
        this.itemStack = itemStack.clone();
        this.price = price;
        this.currency = currency;
        this.taxRate = taxRate;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.status = status;
        this.auctionType = auctionType;
        this.highestBid = highestBid;
        this.highestBidderUuid = highestBidderUuid;
        this.highestBidderName = highestBidderName;
        this.autoRelist = false;
        this.relistCount = 0;
        this.maxRelists = 0;
        this.bundle = false;
        this.bundleItems = new ArrayList<>();
    }

    public int getId() {
        return id;
    }

    public UUID getSellerUuid() {
        return sellerUuid;
    }

    public String getSellerName() {
        return sellerName;
    }

    public ItemStack getItemStack() {
        return itemStack.clone();
    }

    public double getPrice() {
        return price;
    }

    public String getCurrency() {
        return currency;
    }

    public double getTaxRate() {
        return taxRate;
    }

    /**
     * Calculates the actual tax amount from the sale price.
     */
    public double getTaxAmount() {
        return price * (taxRate / 100.0);
    }

    /**
     * Returns the amount the seller receives after tax deduction.
     */
    public double getSellerReceives() {
        return price - getTaxAmount();
    }

    public long getCreatedAt() {
        return createdAt;
    }

    /** A relisted item starts anew. */
    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public boolean isExpired() {
        return System.currentTimeMillis() >= expiresAt;
    }

    public long getRemainingTime() {
        return Math.max(0, expiresAt - System.currentTimeMillis());
    }

    public AuctionStatus getStatus() {
        return status;
    }

    public void setStatus(AuctionStatus status) {
        this.status = status;
    }

    public void setPrice(double price) {
        this.price = price;
    }

    public void setExpiresAt(long expiresAt) {
        this.expiresAt = expiresAt;
    }

    public AuctionType getAuctionType() {
        return auctionType;
    }

    public boolean isBidAuction() {
        return auctionType == AuctionType.AUCTION;
    }

    public double getHighestBid() {
        return highestBid;
    }

    public void setHighestBid(double highestBid) {
        this.highestBid = highestBid;
    }

    public UUID getHighestBidderUuid() {
        return highestBidderUuid;
    }

    public void setHighestBidderUuid(UUID highestBidderUuid) {
        this.highestBidderUuid = highestBidderUuid;
    }

    public String getHighestBidderName() {
        return highestBidderName;
    }

    public void setHighestBidderName(String highestBidderName) {
        this.highestBidderName = highestBidderName;
    }

    /**
     * Returns the current effective price for display purposes.
     * For BIN auctions this is the fixed price.
     * For bid auctions this is the highest bid, or the starting price if no bids.
     */
    public double getCurrentPrice() {
        if (auctionType == AuctionType.AUCTION && highestBid > 0) {
            return highestBid;
        }
        return price;
    }

    public boolean isAutoRelist() {
        return autoRelist;
    }

    public void setAutoRelist(boolean autoRelist) {
        this.autoRelist = autoRelist;
    }

    public int getRelistCount() {
        return relistCount;
    }

    public void setRelistCount(int relistCount) {
        this.relistCount = relistCount;
    }

    public int getMaxRelists() {
        return maxRelists;
    }

    public void setMaxRelists(int maxRelists) {
        this.maxRelists = maxRelists;
    }

    public boolean isBundle() {
        return bundle;
    }

    public void setBundle(boolean bundle) {
        this.bundle = bundle;
    }

    public List<ItemStack> getBundleItems() {
        return bundleItems.stream().map(ItemStack::clone).toList();
    }

    public void setBundleItems(List<ItemStack> bundleItems) {
        this.bundleItems = bundleItems != null
                ? bundleItems.stream().map(ItemStack::clone).collect(java.util.stream.Collectors.toCollection(ArrayList::new))
                : new ArrayList<>();
        texts.set(null);
    }

    /**
     * A copy whose price, bids and times no longer change, for menus and other plugins. The item
     * itself is shared: nobody gets hold of it, because getItemStack() always returns a clone.
     */
    public AuctionItem snapshot() {
        return new AuctionItem(this);
    }

    private AuctionItem(AuctionItem other) {
        id = other.id;
        sellerUuid = other.sellerUuid;
        sellerName = other.sellerName;
        itemStack = other.itemStack;
        price = other.price;
        currency = other.currency;
        taxRate = other.taxRate;
        createdAt = other.createdAt;
        expiresAt = other.expiresAt;
        status = other.status;
        auctionType = other.auctionType;
        highestBid = other.highestBid;
        highestBidderUuid = other.highestBidderUuid;
        highestBidderName = other.highestBidderName;
        autoRelist = other.autoRelist;
        relistCount = other.relistCount;
        maxRelists = other.maxRelists;
        bundle = other.bundle;
        bundleItems = other.bundleItems;
        texts = other.texts;
    }

    /** What sorting and searching compare: the name in small letters, and all searchable text. */
    public record Texts(String name, String search, long readAt) {
    }

    /**
     * The texts of this listing. Working them out for thousands of listings takes a moment, so
     * they are kept for ten minutes; not longer, because other plugins can rename their items.
     */
    public Texts texts(Supplier<Texts> read) {
        Texts known = texts.get();
        if (known == null || System.currentTimeMillis() - known.readAt() > 600_000L) {
            known = read.get();
            texts.set(known);
        }
        return known;
    }
}
