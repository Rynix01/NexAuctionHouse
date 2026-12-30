package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.TreeSet;
import java.util.stream.IntStream;

/**
 * Lets a player pick several items from their inventory and list each of them at one price.
 * Laid out by gui/bulk-sell.yml.
 */
public class BulkSellGui extends AbstractGui {

    private final double price;
    private final String currency;
    private final TreeSet<Integer> selectedSlots = new TreeSet<>();
    private List<Integer> playerSlots = List.of();
    private int confirmSlot = -1;
    private int cancelSlot = -1;

    public BulkSellGui(NexAuctionHouse plugin, Player viewer, double price, String currency) {
        super(plugin, viewer);
        this.price = price;
        this.currency = currency;
    }

    private String[] placeholders() {
        return new String[]{
                "{selected}", String.valueOf(selectedSlots.size()),
                "{price}", plugin.getEconomyManager().format(price, currency),
                "{total}", plugin.getEconomyManager().format(price * selectedSlots.size(), currency)
        };
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("bulk-sell");
        if (cfg == null) return;
        inventory = createInventory(cfg, "bulk-sell", 54, placeholders());
        populate(cfg);
    }

    private void populate(FileConfiguration cfg) {
        playerSlots = cfg.getIntegerList("player-slots");
        if (playerSlots.isEmpty()) playerSlots = IntStream.range(0, 36).boxed().toList();

        String[] placeholders = placeholders();
        ItemStack[] contents = viewer.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && i < playerSlots.size(); i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType().isAir()) continue;
            String lore = selectedSlots.contains(i) ? "item-lore.selected" : "item-lore.available";
            place(playerSlots.get(i), withLore(item, cfg.getStringList(lore), placeholders));
        }

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        confirmSlot = placeButton(buttons, "confirm", placeholders);
        placeButton(buttons, "info", placeholders);
        cancelSlot = placeButton(buttons, "cancel", placeholders);
        applyFiller(cfg);
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == confirmSlot) {
            confirmBulkSell();
        } else if (slot == cancelSlot) {
            viewer.closeInventory();
        } else {
            toggle(playerSlots.indexOf(slot));
        }
    }

    private void toggle(int playerSlot) {
        ItemStack[] contents = viewer.getInventory().getStorageContents();
        if (playerSlot < 0 || playerSlot >= contents.length) return;
        if (contents[playerSlot] == null || contents[playerSlot].getType().isAir()) return;

        if (!selectedSlots.remove(playerSlot)) {
            if (!viewer.hasPermission("nexauctions.bypass.blacklist")
                    && plugin.getAuctionManager().isBlacklisted(contents[playerSlot])) {
                message("auction.blacklisted-item");
                return;
            }
            selectedSlots.add(playerSlot);
        }

        FileConfiguration cfg = guiConfig("bulk-sell");
        if (cfg == null) return;
        inventory.clear();
        populate(cfg);
    }

    private void confirmBulkSell() {
        if (selectedSlots.isEmpty()) {
            message("bulk.no-items-selected");
            return;
        }

        AuctionManager manager = plugin.getAuctionManager();
        int limit = manager.getPlayerListingLimit(viewer);
        int available = limit - manager.getPlayerActiveListings(viewer.getUniqueId());
        viewer.closeInventory();

        int listed = 0;
        int skipped = 0;
        int overLimit = 0;
        for (int playerSlot : selectedSlots) {
            ItemStack item = viewer.getInventory().getItem(playerSlot);
            if (item == null || item.getType().isAir()) continue;
            if (listed >= available) {
                overLimit++;
                continue;
            }

            boolean blocked = !viewer.hasPermission("nexauctions.bypass.blacklist") && manager.isBlacklisted(item);
            double[] limits = manager.getMaterialPriceLimits(item.getType().name());
            boolean wrongPrice = limits != null && (price < limits[0] || price > limits[1]);
            if (blocked || wrongPrice) {
                skipped++;
                continue;
            }

            ItemStack toSell = item.clone();
            viewer.getInventory().setItem(playerSlot, null);
            if (manager.listItem(viewer, toSell, price, currency) > 0) {
                listed++;
            } else {
                viewer.getInventory().setItem(playerSlot, toSell);
                skipped++;
            }
        }

        if (listed > 0) {
            message("bulk.listed", "{count}", String.valueOf(listed),
                    "{price}", plugin.getEconomyManager().format(price, currency));
        }
        if (skipped > 0) message("bulk.skipped", "{count}", String.valueOf(skipped));
        if (overLimit > 0) {
            message("bulk.limit-warning", "{count}", String.valueOf(overLimit), "{limit}", String.valueOf(limit));
        }
    }
}
