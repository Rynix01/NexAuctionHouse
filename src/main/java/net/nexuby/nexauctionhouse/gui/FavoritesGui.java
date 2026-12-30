package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

public class FavoritesGui extends PaginatedGui {

    private final List<Integer> auctionIds = new ArrayList<>();
    private int backSlot = -1;
    private int closeSlot = -1;

    public FavoritesGui(NexAuctionHouse plugin, Player viewer) {
        super(plugin, viewer);
    }

    @Override
    protected String getGuiConfigName() {
        return "favorites";
    }

    @Override
    protected List<ItemStack> getDisplayItems() {
        auctionIds.clear();
        List<String> template = plugin.getGuiConfig().getGui(getGuiConfigName()).getStringList("favorite-item-lore");

        List<ItemStack> displayItems = new ArrayList<>();
        for (AuctionItem auction : plugin.getAuctionManager().getFavoriteAuctions(viewer.getUniqueId())) {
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

        // Shift+click removes from favorites
        if (event.isShiftClick()) {
            plugin.getAuctionManager().removeFavorite(viewer, auctionId);
            message("favorites.removed", "{item}", AuctionManager.getItemLabel(auction.getItemStack()));
            refresh();
            return;
        }

        if (event.isRightClick()) {
            openPreview(auction, this::open);
            return;
        }

        // Normal click opens purchase/bid dialog
        if (auction.isBidAuction()) {
            new BidGui(plugin, viewer, auction, this::open).open();
        } else {
            new ConfirmGui(plugin, viewer, auction, this::open).open();
        }
    }

    @Override
    protected void addExtraButtons(ConfigurationSection buttons) {
        backSlot = placeButton(buttons, "back");
        closeSlot = placeButton(buttons, "close");
    }

    @Override
    protected void handleExtraClick(InventoryClickEvent event, int slot) {
        if (slot == backSlot) {
            new MainMenu(plugin, viewer).open();
        } else if (slot == closeSlot) {
            viewer.closeInventory();
        }
    }
}
