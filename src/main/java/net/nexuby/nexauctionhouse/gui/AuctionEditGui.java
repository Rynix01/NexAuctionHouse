package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.listener.ChatInputListener;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.util.AmountParser;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

/**
 * Lets the seller edit the price of a listing, extend it or take it back.
 * Laid out by gui/auction-edit.yml; the extend buttons and their hours can be chosen freely.
 */
public class AuctionEditGui extends AbstractGui {

    private final Runnable backAction;
    private AuctionItem auctionItem;
    private final Map<Integer, Integer> extendHours = new HashMap<>();
    private int editPriceSlot = -1;
    private int cancelSlot = -1;
    private int backSlot = -1;

    public AuctionEditGui(NexAuctionHouse plugin, Player viewer, AuctionItem auctionItem) {
        this(plugin, viewer, auctionItem, () -> new MyAuctionsGui(plugin, viewer).open());
    }

    public AuctionEditGui(NexAuctionHouse plugin, Player viewer, AuctionItem auctionItem, Runnable backAction) {
        super(plugin, viewer);
        this.auctionItem = auctionItem;
        this.backAction = backAction;
    }

    private boolean hasBids() {
        return auctionItem.isBidAuction() && auctionItem.getHighestBid() > 0;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("auction-edit");
        if (cfg == null) return;

        String[] placeholders = listingPlaceholders(auctionItem);
        inventory = createInventory(cfg, "auction-edit", 27, placeholders);

        List<String> bidLore = cfg.getStringList("bid-item-lore");
        place(cfg.getInt("item-slot", 4), listingDisplay(auctionItem,
                auctionItem.isBidAuction() && !bidLore.isEmpty() ? bidLore : cfg.getStringList("auction-item-lore")));

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        editPriceSlot = placeButton(buttons, auctionItem.isBidAuction() ? "edit-price-locked" : "edit-price", placeholders);
        cancelSlot = placeButton(buttons, hasBids() ? "cancel-locked" : "cancel", placeholders);
        backSlot = placeButton(buttons, "back", placeholders);

        placeExtendButtons(cfg.getConfigurationSection("extend"));
        applyFiller(cfg);
    }

    private void placeExtendButtons(ConfigurationSection extend) {
        extendHours.clear();
        if (extend == null) return;
        ConfigurationSection slots = extend.getConfigurationSection("slots");
        if (slots == null) return;

        int maxHours = plugin.getConfigManager().getMaxAuctionDuration();
        boolean canExtend = auctionItem.getExpiresAt() - auctionItem.getCreatedAt() < maxHours * 3_600_000L;
        ConfigurationSection button = extend.getConfigurationSection(canExtend ? "available" : "limit-reached");

        for (String key : slots.getKeys(false)) {
            int hours;
            try {
                hours = Integer.parseInt(key);
            } catch (NumberFormatException exception) {
                report("gui/auction-edit.yml: '" + key + "' under extend.slots is not a number of hours.");
                continue;
            }
            int slot = slots.getInt(key, -1);
            place(slot, createButton(button, "{hours}", String.valueOf(hours), "{max}", String.valueOf(maxHours)));
            extendHours.put(slot, hours);
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == backSlot) {
            backAction.run();
            return;
        }

        // The listing may have been sold or changed while this menu was open
        AuctionItem current = plugin.getAuctionManager().getAuction(auctionItem.getId());
        if (current == null) {
            message("auction.auction-not-found");
            backAction.run();
            return;
        }
        auctionItem = current;

        if (slot == editPriceSlot) {
            if (!auctionItem.isBidAuction()) handleEditPrice();
        } else if (slot == cancelSlot) {
            handleCancel();
        } else if (extendHours.containsKey(slot)) {
            handleExtend(extendHours.get(slot));
        }
    }

    private void handleEditPrice() {
        double[] limits = plugin.getAuctionManager().getPriceLimits(auctionItem);
        String currency = auctionItem.getCurrency();
        String min = plugin.getEconomyManager().format(limits[0], currency);
        String max = plugin.getEconomyManager().format(limits[1], currency);

        ChatInputListener.ask(plugin, viewer, "auction.enter-new-price", input -> {
            OptionalDouble price = input == null ? OptionalDouble.empty() : AmountParser.parse(input);
            if (input == null) {
                message("auction.price-edit-cancelled");
            } else if (price.isEmpty()) {
                message("auction.invalid-price");
            } else if (price.getAsDouble() < limits[0]) {
                message("auction.price-too-low", "{min}", min);
            } else if (price.getAsDouble() > limits[1]) {
                message("auction.price-too-high", "{max}", max);
            } else if (plugin.getAuctionManager().updatePrice(viewer, auctionItem.getId(), price.getAsDouble())) {
                message("auction.price-updated",
                        "{price}", plugin.getEconomyManager().format(price.getAsDouble(), currency));
            } else {
                message("auction.auction-not-found");
            }
            reopen();
        }, "{min}", min, "{max}", max);
    }

    private void handleExtend(int hours) {
        if (plugin.getAuctionManager().extendDuration(viewer, auctionItem.getId(), hours)) {
            message("auction.duration-extended", "{hours}", String.valueOf(hours));
        } else {
            message("auction.extend-failed");
        }
        reopen();
    }

    private void handleCancel() {
        // AuctionManager enforces this too, but show a clear UI message
        if (hasBids()) {
            message("bid.cannot-cancel-with-bids");
            return;
        }
        boolean cancelled = plugin.getAuctionManager().cancelAuction(viewer, auctionItem.getId(), false);
        message(cancelled ? "auction.cancelled" : "auction.auction-not-found");
        backAction.run();
    }

    /** Shows the menu again with the listing as it is now. */
    private void reopen() {
        AuctionItem current = plugin.getAuctionManager().getAuction(auctionItem.getId());
        if (current == null) {
            backAction.run();
            return;
        }
        auctionItem = current;
        open();
    }
}
