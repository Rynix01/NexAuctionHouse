package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Simple confirmation dialog before purchasing an item.
 * Not paginated - just a small menu with confirm/cancel buttons.
 */
public class ConfirmGui extends AbstractGui {

    private AuctionItem auctionItem;
    private final Runnable backAction;
    private int confirmSlot = -1;
    private int cancelSlot = -1;

    public ConfirmGui(NexAuctionHouse plugin, Player viewer, AuctionItem auctionItem) {
        this(plugin, viewer, auctionItem, () -> new MainMenu(plugin, viewer).open());
    }

    public ConfirmGui(NexAuctionHouse plugin, Player viewer, AuctionItem auctionItem, Runnable backAction) {
        super(plugin, viewer);
        this.auctionItem = auctionItem;
        this.backAction = backAction;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("confirm");
        if (cfg == null) return;

        String[] placeholders = listingPlaceholders(auctionItem);
        inventory = createInventory(cfg, "confirm", 27, placeholders);

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        confirmSlot = placeButton(buttons, "confirm", placeholders);
        cancelSlot = placeButton(buttons, "cancel", placeholders);
        if (buttons != null && buttons.contains("display-item")) {
            place(buttons.getInt("display-item.slot", 13), auctionItem.getItemStack().clone());
        }
        applyFiller(cfg);
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == confirmSlot) {
            handlePurchase();
        } else if (slot == cancelSlot) {
            backAction.run();
        }
    }

    private void handlePurchase() {
        AuctionItem current = plugin.getAuctionManager().getAuction(auctionItem.getId());
        if (current == null) {
            refuse("auction.auction-not-found");
            return;
        }
        if (current.getSellerUuid().equals(viewer.getUniqueId())) {
            refuse("auction.cannot-buy-own");
            return;
        }

        String price = plugin.getEconomyManager().format(current.getPrice(), current.getCurrency());

        // The seller may have changed the price while this menu was open. The buyer agreed
        // to the price on the button, so the new one has to be confirmed again.
        if (Double.compare(current.getPrice(), auctionItem.getPrice()) != 0) {
            message("auction.price-changed", "{price}", price);
            auctionItem = current;
            open();
            return;
        }

        if (!plugin.getEconomyManager().has(viewer, current.getPrice(), current.getCurrency())) {
            refuse("auction.not-enough-money", "{price}", price);
            return;
        }

        int emptySlots = 0;
        for (ItemStack content : viewer.getInventory().getStorageContents()) {
            if (content == null || content.getType().isAir()) emptySlots++;
        }
        if (current.isBundle() && emptySlots < current.getBundleItems().size()) {
            refuse("bundle.inventory-full",
                    "{required}", String.valueOf(current.getBundleItems().size()),
                    "{available}", String.valueOf(emptySlots));
            return;
        }
        if (emptySlots == 0) {
            refuse("auction.inventory-full");
            return;
        }

        if (!plugin.getAuctionManager().purchaseItem(viewer, auctionItem.getId())) {
            refuse("auction.auction-not-found");
            return;
        }
        message("auction.purchased",
                "{item}", AuctionManager.getItemLabel(current.getItemStack()), "{price}", price);
        viewer.closeInventory();
    }

    private void refuse(String key, String... replacements) {
        message(key, replacements);
        viewer.closeInventory();
    }
}
