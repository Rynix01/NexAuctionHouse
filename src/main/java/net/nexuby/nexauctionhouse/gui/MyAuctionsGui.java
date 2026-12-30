package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Shows the player's own active auctions with an option to manage them.
 * Uses its own fully configurable layout and only shows the player's listings.
 */
public class MyAuctionsGui extends PaginatedGui {

    private final List<Integer> auctionIds = new ArrayList<>();
    private int backSlot = -1;
    private int closeSlot = -1;
    private int expiredSlot = -1;

    public MyAuctionsGui(NexAuctionHouse plugin, Player viewer) {
        super(plugin, viewer);
    }

    @Override
    protected String getGuiConfigName() {
        return "my-auctions";
    }

    @Override
    protected List<ItemStack> getDisplayItems() {
        auctionIds.clear();
        List<AuctionItem> myAuctions = new ArrayList<>();
        for (AuctionItem item : plugin.getAuctionManager().getActiveAuctionsList()) {
            if (item.getSellerUuid().equals(viewer.getUniqueId()) && !item.isExpired()) {
                myAuctions.add(item);
            }
        }
        myAuctions.sort(Comparator.comparingLong(AuctionItem::getCreatedAt).reversed());

        FileConfiguration cfg = plugin.getGuiConfig().getGui(getGuiConfigName());
        List<String> binLore = cfg.getStringList("auction-item-lore");
        List<String> bidLore = cfg.getStringList("bid-item-lore");

        List<ItemStack> displayItems = new ArrayList<>();
        for (AuctionItem auction : myAuctions) {
            displayItems.add(listingDisplay(auction, auction.isBidAuction() && !bidLore.isEmpty() ? bidLore : binLore));
            auctionIds.add(auction.getId());
        }
        return displayItems;
    }

    @Override
    protected void onItemClick(InventoryClickEvent event, int itemIndex) {
        if (itemIndex >= auctionIds.size()) return;

        AuctionItem auction = plugin.getAuctionManager().getAuction(auctionIds.get(itemIndex));
        if (auction == null) {
            message("auction.auction-not-found");
            refresh();
            return;
        }
        new AuctionEditGui(plugin, viewer, auction).open();
    }

    @Override
    protected String[] infoPlaceholders() {
        return new String[]{"{limit}", String.valueOf(plugin.getAuctionManager().getPlayerListingLimit(viewer))};
    }

    @Override
    protected void addExtraButtons(ConfigurationSection buttons) {
        backSlot = placeButton(buttons, "back");
        expiredSlot = placeButton(buttons, "expired-items");
        closeSlot = placeButton(buttons, "close");
    }

    @Override
    protected void handleExtraClick(InventoryClickEvent event, int slot) {
        if (slot == backSlot) {
            new MainMenu(plugin, viewer).open();
        } else if (slot == expiredSlot) {
            new ExpiredGui(plugin, viewer, () -> new MyAuctionsGui(plugin, viewer).open()).open();
        } else if (slot == closeSlot) {
            viewer.closeInventory();
        }
    }
}
