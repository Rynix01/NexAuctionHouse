package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.util.Numbers;
import net.nexuby.nexauctionhouse.util.TimeUtil;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Confirmation dialog before listing an item for sale. Shows the item, price, duration and tax.
 *
 * The item stays in the player's inventory until they confirm. It used to be taken when the
 * menu opened and put back into the main hand afterwards, which destroyed whatever had been
 * picked up into that slot in the meantime and lost the item when the server stopped.
 */
public class SellConfirmGui extends AbstractGui {

    private final ItemStack itemToSell;
    private final int inventorySlot;
    private final double price;
    private final String currency;
    private final boolean isBidAuction;
    private final boolean isAutoRelist;

    private int confirmSlot = -1;
    private int cancelSlot = -1;
    private boolean answered;

    /** Offers the item the player holds in the main hand. */
    public SellConfirmGui(NexAuctionHouse plugin, Player viewer, double price, String currency,
                          boolean isBidAuction, boolean isAutoRelist) {
        super(plugin, viewer);
        this.inventorySlot = viewer.getInventory().getHeldItemSlot();
        this.itemToSell = viewer.getInventory().getItemInMainHand().clone();
        this.price = price;
        this.currency = currency;
        this.isBidAuction = isBidAuction;
        this.isAutoRelist = isAutoRelist;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("sell-confirm");
        if (cfg == null) return;

        AuctionManager manager = plugin.getAuctionManager();
        int durationHours = isBidAuction
                ? plugin.getConfigManager().getBidDefaultDuration() : manager.getPlayerAuctionDuration(viewer);
        double taxRate = manager.getPlayerTaxRate(viewer);

        String[] placeholders = {
                "{item}", itemLabel(itemToSell),
                "{amount}", String.valueOf(itemToSell.getAmount()),
                "{price}", plugin.getEconomyManager().format(price, currency),
                "{receive}", plugin.getEconomyManager().format(price - price * taxRate / 100.0, currency),
                "{duration}", TimeUtil.formatDuration(durationHours * 3_600_000L),
                "{tax}", Numbers.format(taxRate),
                "{type}", plugin.getLangManager().getRaw(isBidAuction ? "listing.type-bid" : "listing.type-bin")
        };
        inventory = createInventory(cfg, "sell-confirm", 27, placeholders);

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        confirmSlot = placeButton(buttons, "confirm", placeholders);
        cancelSlot = placeButton(buttons, "cancel", placeholders);
        if (buttons != null && buttons.contains("display-item")) {
            place(buttons.getInt("display-item.slot", 13), itemToSell.clone());
        }
        applyFiller(cfg);
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == confirmSlot) {
            answered = true;
            viewer.closeInventory();
            confirmListing();
        } else if (slot == cancelSlot) {
            viewer.closeInventory();
        }
    }

    private void confirmListing() {
        ItemStack current = viewer.getInventory().getItem(inventorySlot);
        if (!itemToSell.equals(current)) {
            message("auction.item-changed");
            return;
        }

        AuctionManager manager = plugin.getAuctionManager();
        int limit = manager.getPlayerListingLimit(viewer);
        if (manager.getPlayerActiveListings(viewer.getUniqueId()) >= limit) {
            message("auction.listing-limit-reached", "{limit}", String.valueOf(limit));
            return;
        }
        manager.sellFromSlot(viewer, inventorySlot, price, currency, isBidAuction, isAutoRelist);
    }

    @Override
    public void onClose() {
        super.onClose();
        if (!answered) {
            answered = true;
            message("auction.listing-cancelled");
        }
    }
}
