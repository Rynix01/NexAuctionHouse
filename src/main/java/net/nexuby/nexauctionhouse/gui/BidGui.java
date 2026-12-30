package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.listener.ChatInputListener;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.util.AmountParser;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.Arrays;
import java.util.OptionalDouble;

/**
 * Confirmation / bid dialog for auction-type (bid) listings.
 * Shows item info, current bid, and a button to place a bid via chat input.
 */
public class BidGui extends AbstractGui {

    private final AuctionItem auctionItem;
    private final Runnable backAction;
    private int bidSlot = -1;
    private int cancelSlot = -1;

    public BidGui(NexAuctionHouse plugin, Player viewer, AuctionItem auctionItem) {
        this(plugin, viewer, auctionItem, () -> new MainMenu(plugin, viewer).open());
    }

    public BidGui(NexAuctionHouse plugin, Player viewer, AuctionItem auctionItem, Runnable backAction) {
        super(plugin, viewer);
        this.auctionItem = auctionItem;
        this.backAction = backAction;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("bid");
        if (cfg == null) return;

        String[] listing = listingPlaceholders(auctionItem);
        String[] placeholders = Arrays.copyOf(listing, listing.length + 2);
        placeholders[listing.length] = "{min_bid}";
        placeholders[listing.length + 1] = minimumBid(auctionItem);

        inventory = createInventory(cfg, "bid", 27, placeholders);

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        bidSlot = placeButton(buttons, "bid", placeholders);
        cancelSlot = placeButton(buttons, "cancel", placeholders);
        if (buttons != null && buttons.contains("display-item")) {
            place(buttons.getInt("display-item.slot", 13), auctionItem.getItemStack().clone());
        }
        applyFiller(cfg);
    }

    private String minimumBid(AuctionItem auction) {
        return plugin.getEconomyManager().format(
                plugin.getAuctionManager().getMinBid(auction), auction.getCurrency());
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == bidSlot) {
            askForBid();
        } else if (slot == cancelSlot) {
            backAction.run();
        }
    }

    private void askForBid() {
        // Somebody may have bid while this menu was open
        AuctionItem auction = plugin.getAuctionManager().getAuction(auctionItem.getId());
        String problem = problem(auction);
        if (problem != null) {
            message(problem);
            backAction.run();
            return;
        }

        ChatInputListener.ask(plugin, viewer, "bid.enter-bid-amount", input -> {
            if (input == null) message("bid.bid-cancelled");
            else placeBid(input);
            backAction.run();
        }, "{min}", minimumBid(auction));
    }

    /** Why this player cannot bid on the auction at all, or null. */
    private String problem(AuctionItem auction) {
        if (auction == null || auction.isExpired()) return "auction.auction-not-found";
        if (viewer.getUniqueId().equals(auction.getSellerUuid())) return "bid.cannot-bid-own";
        if (viewer.getUniqueId().equals(auction.getHighestBidderUuid())) return "bid.already-highest";
        return null;
    }

    private void placeBid(String input) {
        OptionalDouble parsed = AmountParser.parse(input);
        if (parsed.isEmpty()) {
            message("auction.invalid-price");
            return;
        }
        double amount = parsed.getAsDouble();

        AuctionItem current = plugin.getAuctionManager().getAuction(auctionItem.getId());
        String problem = problem(current);
        if (problem != null) {
            message(problem);
            return;
        }

        String currency = current.getCurrency();
        String amountText = plugin.getEconomyManager().format(amount, currency);
        if (amount < plugin.getAuctionManager().getMinBid(current)) {
            message("bid.bid-too-low", "{min}", minimumBid(current));
        } else if (amount > plugin.getConfigManager().getMaxPrice()) {
            message("auction.price-too-high", "{max}",
                    plugin.getEconomyManager().format(plugin.getConfigManager().getMaxPrice(), currency));
        } else if (!plugin.getEconomyManager().supportsAmount(amount, currency)) {
            message("auction.whole-numbers");
        } else if (!plugin.getEconomyManager().has(viewer, amount, currency)) {
            message("auction.not-enough-money", "{price}", amountText);
        } else if (plugin.getAuctionManager().placeBid(viewer, current.getId(), amount)) {
            message("bid.placed",
                    "{item}", AuctionManager.getItemLabel(current.getItemStack()), "{amount}", amountText);
        } else {
            message("auction.auction-not-found");
        }
    }
}
