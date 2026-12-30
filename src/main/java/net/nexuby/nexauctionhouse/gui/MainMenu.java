package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.listener.TextInput;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.listener.ChatInputListener;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.model.SortType;
import net.nexuby.nexauctionhouse.util.AmountParser;
import net.nexuby.nexauctionhouse.util.SearchTextNormalizer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.function.Predicate;

/**
 * The auction house itself. Menus opened from here come back to this same object, so the
 * page, the category, the search and the sort order survive a look at an item.
 */
public class MainMenu extends PaginatedGui {

    // Optional filter (for category browsing)
    private Predicate<AuctionItem> filter;
    private String categoryName;

    // Search and sort state
    private String searchQuery;
    // Shows only what this player sells (/ah view)
    private String seller;
    private SortType sortType = SortType.NEWEST_FIRST;

    // Button slot positions loaded from config
    private int categoriesSlot = -1;
    private int myAuctionsSlot = -1;
    private int refreshSlot = -1;
    private int closeSlot = -1;
    private int searchSlot = -1;
    private int sortSlot = -1;
    private int favoritesSlot = -1;
    private int historySlot = -1;
    private int settingsSlot = -1;
    private int bulkSellSlot = -1;
    private int expiredSlot = -1;

    // Maps item index -> auction id for click handling
    private final List<Integer> auctionIds = new ArrayList<>();

    public MainMenu(NexAuctionHouse plugin, Player viewer) {
        super(plugin, viewer);
    }

    public MainMenu(NexAuctionHouse plugin, Player viewer, Predicate<AuctionItem> filter, String categoryName) {
        super(plugin, viewer);
        this.filter = filter;
        this.categoryName = categoryName;
    }

    public MainMenu(NexAuctionHouse plugin, Player viewer, String searchQuery) {
        super(plugin, viewer);
        this.searchQuery = searchQuery;
    }

    /** Everything one player sells. */
    public static MainMenu ofSeller(NexAuctionHouse plugin, Player viewer, String seller) {
        MainMenu menu = new MainMenu(plugin, viewer);
        menu.seller = seller;
        return menu;
    }

    @Override
    protected String titleKey() {
        return seller == null ? "title" : "seller-title";
    }

    @Override
    protected String[] titlePlaceholders() {
        return new String[]{"{seller}", seller == null ? "" : escapeMiniMessage(seller)};
    }

    public void setSearchQuery(String searchQuery) {
        this.searchQuery = searchQuery;
        this.currentPage = 0;
    }

    /** Shows only the listings of a category; null for both shows everything again. */
    public void setFilter(Predicate<AuctionItem> filter, String categoryName) {
        this.filter = filter;
        this.categoryName = categoryName;
        this.currentPage = 0;
    }

    public void setSortType(SortType sortType) {
        this.sortType = sortType;
    }

    public SortType getSortType() {
        return sortType;
    }

    @Override
    protected String getGuiConfigName() {
        return "main-menu";
    }

    private boolean isSearching() {
        return searchQuery != null && !searchQuery.isBlank();
    }

    @Override
    protected List<ItemStack> getDisplayItems() {
        auctionIds.clear();
        List<AuctionItem> auctions = new ArrayList<>(plugin.getAuctionManager().getActiveAuctionsList());
        auctions.removeIf(AuctionItem::isExpired);

        if (seller != null) auctions.removeIf(item -> !item.getSellerName().equalsIgnoreCase(seller));

        // Apply category filter if set
        if (filter != null) {
            auctions.removeIf(item -> !filter.test(item));
        }

        // Apply search filter if set
        if (isSearching()) {
            String query = SearchTextNormalizer.normalize(searchQuery);
            auctions.removeIf(item -> !matches(item, query));
        }

        auctions.sort(comparator());

        FileConfiguration cfg = plugin.getGuiConfig().getGui(getGuiConfigName());
        List<String> loreTemplate = cfg.getStringList("auction-item-lore");
        List<String> bidLoreTemplate = cfg.getStringList("bid-item-lore");

        List<ItemStack> displayItems = new ArrayList<>();
        for (AuctionItem auction : auctions) {
            boolean bid = auction.isBidAuction() && !bidLoreTemplate.isEmpty();
            displayItems.add(listingDisplay(auction, bid ? bidLoreTemplate : loreTemplate));
            auctionIds.add(auction.getId());
        }
        return displayItems;
    }

    /** A bundle is found by any item inside it, not only by the chest that represents it. */
    private boolean matches(AuctionItem auction, String query) {
        if (SearchTextNormalizer.normalize(auction.getSellerName()).contains(query)) return true;
        List<ItemStack> items = auction.isBundle() ? auction.getBundleItems() : List.of(auction.getItemStack());
        for (ItemStack item : items) {
            if (SearchTextNormalizer.normalize(AuctionManager.getItemName(item)).contains(query)
                    || SearchTextNormalizer.normalize(item.getType().name()).contains(query)) {
                return true;
            }
        }
        return false;
    }

    private Comparator<AuctionItem> comparator() {
        // A bid auction is sorted by what it costs now, which is the highest bid.
        Comparator<AuctionItem> byPrice = Comparator.comparingDouble(AuctionItem::getCurrentPrice);
        Comparator<AuctionItem> byName = Comparator.comparing(
                auction -> AuctionManager.getItemName(auction.getItemStack()).toLowerCase(Locale.ROOT));
        return switch (sortType) {
            case NEWEST_FIRST -> Comparator.comparingLong(AuctionItem::getCreatedAt).reversed();
            case OLDEST_FIRST -> Comparator.comparingLong(AuctionItem::getCreatedAt);
            case PRICE_LOW_TO_HIGH -> byPrice;
            case PRICE_HIGH_TO_LOW -> byPrice.reversed();
            case NAME_A_TO_Z -> byName;
            case NAME_Z_TO_A -> byName.reversed();
        };
    }

    @Override
    protected void onItemClick(InventoryClickEvent event, int itemIndex) {
        if (itemIndex >= auctionIds.size()) return;

        int auctionId = auctionIds.get(itemIndex);
        AuctionItem auction = plugin.getAuctionManager().getAuction(auctionId);
        if (auction == null) {
            message("auction.auction-not-found");
            refresh();
            return;
        }

        // Shift+click toggles favorite
        if (event.isShiftClick()) {
            toggleFavorite(auction);
            refresh();
            return;
        }

        // Right-click opens item preview (or bundle preview for bundles)
        if (event.isRightClick()) {
            openPreview(auction, this::open);
            return;
        }

        openListing(auction);
    }

    private void toggleFavorite(AuctionItem auction) {
        AuctionManager manager = plugin.getAuctionManager();
        String itemName = AuctionManager.getItemLabel(auction.getItemStack());
        if (manager.isFavorited(viewer.getUniqueId(), auction.getId())) {
            manager.removeFavorite(viewer, auction.getId());
            message("favorites.removed", "{item}", itemName);
        } else if (manager.addFavorite(viewer, auction.getId())) {
            message("favorites.added", "{item}", itemName);
        } else {
            message("favorites.limit-reached",
                    "{limit}", String.valueOf(plugin.getConfigManager().getMaxFavorites()));
        }
    }

    @Override
    protected void addExtraButtons(ConfigurationSection buttons) {
        categoriesSlot = placeButton(buttons, "categories");
        if (categoriesSlot >= 0 && filter != null && categoryName != null) {
            appendLore(categoriesSlot, List.of("",
                    plugin.getLangManager().getRaw("search.active-category", "{category}", categoryName),
                    plugin.getLangManager().getRaw("search.right-click-to-clear")));
        }
        myAuctionsSlot = placeButton(buttons, "my-auctions");
        refreshSlot = placeButton(buttons, "refresh");
        closeSlot = placeButton(buttons, "close");
        favoritesSlot = placeButton(buttons, "favorites");
        historySlot = placeButton(buttons, "history");
        settingsSlot = placeButton(buttons, "settings");
        bulkSellSlot = placeButton(buttons, "bulk-sell");

        searchSlot = placeButton(buttons, "search");
        if (searchSlot >= 0 && seller != null) {
            appendLore(searchSlot, List.of("",
                    plugin.getLangManager().getRaw("search.active-seller", "{seller}", escapeMiniMessage(seller)),
                    plugin.getLangManager().getRaw("search.click-to-clear")));
        } else if (searchSlot >= 0 && isSearching()) {
            // Show the active search in the lore
            appendLore(searchSlot, List.of("",
                    plugin.getLangManager().getRaw("search.active-query", "{query}", escapeMiniMessage(searchQuery)),
                    plugin.getLangManager().getRaw("search.click-to-clear")));
        }

        sortSlot = placeButton(buttons, "sort");
        if (sortSlot >= 0) {
            List<String> options = new ArrayList<>(List.of(""));
            for (SortType type : SortType.values()) {
                options.add(plugin.getLangManager().getRaw(
                        type == sortType ? "search.sort-selected" : "search.sort-option",
                        "{option}", plugin.getLangManager().getRaw("search.sort-" + type.getConfigKey())));
            }
            appendLore(sortSlot, options);
        }

        expiredSlot = placeButton(buttons, "expired-items");
    }

    @Override
    protected void handleExtraClick(InventoryClickEvent event, int slot) {
        if (slot == categoriesSlot && event.isRightClick() && filter != null) {
            setFilter(null, null);
            refresh();
        } else if (slot == categoriesSlot) {
            new CategoryMenu(plugin, viewer, this).open();
        } else if (slot == myAuctionsSlot) {
            new MyAuctionsGui(plugin, viewer).open();
        } else if (slot == refreshSlot) {
            refresh();
        } else if (slot == closeSlot) {
            viewer.closeInventory();
        } else if (slot == searchSlot) {
            handleSearchClick();
        } else if (slot == sortSlot) {
            sortType = event.isRightClick() ? sortType.previous() : sortType.next();
            currentPage = 0;
            refresh();
        } else if (slot == favoritesSlot) {
            new FavoritesGui(plugin, viewer).open();
        } else if (slot == historySlot) {
            new HistoryGui(plugin, viewer).open();
        } else if (slot == settingsSlot) {
            if (!plugin.getNotificationManager().isEnabled()) {
                message("notifications.system-disabled");
                return;
            }
            new NotificationSettingsGui(plugin, viewer, this::open).open();
        } else if (slot == bulkSellSlot) {
            handleBulkSellClick();
        } else if (slot == expiredSlot) {
            new ExpiredGui(plugin, viewer, this::open).open();
        }
    }

    private void handleSearchClick() {
        if (seller != null) {
            seller = null;
            currentPage = 0;
            open(); // the title changes too
            return;
        }
        if (isSearching()) {
            setSearchQuery(null);
            refresh();
            return;
        }

        TextInput.ask(plugin, viewer, "search", input -> {
            if (input == null) {
                message("search.search-cancelled");
            } else {
                setSearchQuery(input);
            }
            open();
        });
    }

    private void handleBulkSellClick() {
        if (!viewer.hasPermission("nexauctions.sell")) {
            message("general.no-permission");
            return;
        }

        ChatInputListener.ask(plugin, viewer, "bulk.enter-price", input -> {
            if (input == null) {
                message("auction.price-edit-cancelled");
                open();
                return;
            }

            // Price, optionally followed by the currency
            String[] parts = input.split("\\s+");
            OptionalDouble price = AmountParser.parse(parts[0]);
            if (price.isEmpty()
                    || price.getAsDouble() < plugin.getConfigManager().getMinPrice()
                    || price.getAsDouble() > plugin.getConfigManager().getMaxPrice()) {
                message("auction.invalid-price");
                open();
                return;
            }

            String currency = plugin.getEconomyManager().getDefaultProvider().getCurrencyName();
            if (parts.length >= 2) {
                currency = parts[1].toLowerCase(Locale.ROOT);
                if (!plugin.getEconomyManager().isValidCurrency(currency)) {
                    message("auction.invalid-currency",
                            "{currencies}", String.join(", ", plugin.getEconomyManager().getCurrencyNames()));
                    open();
                    return;
                }
            }
            new BulkSellGui(plugin, viewer, price.getAsDouble(), currency).open();
        });
    }
}
