package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Admin GUI - Shows all active auctions with the ability to remove/return any item.
 * Optionally filtered by a specific player name. Laid out by gui/admin.yml.
 */
public class AdminGui extends PaginatedGui {

    private final List<Integer> auctionIds = new ArrayList<>();
    private final String targetPlayer; // null = show all
    private int closeSlot = -1;
    private int refreshSlot = -1;
    private int statsSlot = -1;
    private int blacklistSlot = -1;
    private int logsSlot = -1;

    public AdminGui(NexAuctionHouse plugin, Player viewer) {
        this(plugin, viewer, null);
    }

    public AdminGui(NexAuctionHouse plugin, Player viewer, String targetPlayer) {
        super(plugin, viewer);
        this.targetPlayer = targetPlayer;
    }

    @Override
    protected String getGuiConfigName() {
        return "admin";
    }

    @Override
    protected String[] titlePlaceholders() {
        return new String[]{"{player}", targetPlayer != null
                ? escapeMiniMessage(targetPlayer) : plugin.getLangManager().getRaw("admin.all-players")};
    }

    @Override
    protected List<ItemStack> getDisplayItems() {
        auctionIds.clear();
        List<AuctionItem> auctions = new ArrayList<>(plugin.getAuctionManager().getActiveAuctionsList());
        auctions.removeIf(AuctionItem::isExpired);
        if (targetPlayer != null) {
            auctions.removeIf(auction -> !auction.getSellerName().equalsIgnoreCase(targetPlayer));
        }
        auctions.sort(Comparator.comparingLong(AuctionItem::getCreatedAt).reversed());

        List<String> template = plugin.getGuiConfig().getGui(getGuiConfigName()).getStringList("auction-item-lore");
        List<ItemStack> displayItems = new ArrayList<>();
        for (AuctionItem auction : auctions) {
            displayItems.add(listingDisplay(auction, template));
            auctionIds.add(auction.getId());
        }
        return displayItems;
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

        if (event.isRightClick()) {
            openPreview(auction, this::open);
            return;
        }

        // Admin force-remove: item is returned to seller directly or via expired items
        if (plugin.getAuctionManager().cancelAuction(viewer, auctionId, true)) {
            message("admin.removed", "{player}", auction.getSellerName());
            Player seller = Bukkit.getPlayer(auction.getSellerUuid());
            if (seller != null) {
                seller.sendMessage(plugin.getLangManager().prefixed("admin.force-removed",
                        "{item}", AuctionManager.getItemLabel(auction.getItemStack())));
            }
        } else {
            message("auction.auction-not-found");
        }
        refresh();
    }

    @Override
    protected void addExtraButtons(ConfigurationSection buttons) {
        refreshSlot = placeButton(buttons, "refresh");
        statsSlot = placeButton(buttons, "stats");
        blacklistSlot = placeButton(buttons, "blacklist");
        logsSlot = placeButton(buttons, "logs");
        closeSlot = placeButton(buttons, "close");
    }

    @Override
    protected void handleExtraClick(InventoryClickEvent event, int slot) {
        if (slot == refreshSlot) {
            refresh();
        } else if (slot == statsSlot) {
            new AdminStatsGui(plugin, viewer, this::open).open();
        } else if (slot == blacklistSlot) {
            new BlacklistGui(plugin, viewer, this::open).open();
        } else if (slot == logsSlot) {
            new LogsGui(plugin, viewer, null, null, this::open).open();
        } else if (slot == closeSlot) {
            viewer.closeInventory();
        }
    }
}
