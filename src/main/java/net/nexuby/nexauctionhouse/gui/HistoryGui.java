package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.TransactionLog;
import net.nexuby.nexauctionhouse.util.TimeUtil;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class HistoryGui extends PaginatedGui {

    private final UUID targetUuid;
    private final String targetName;
    private List<TransactionLog> logs = List.of();
    private int backSlot = -1;
    private int closeSlot = -1;

    /**
     * Opens a history GUI for the viewer showing their own history.
     */
    public HistoryGui(NexAuctionHouse plugin, Player viewer) {
        this(plugin, viewer, viewer.getUniqueId(), viewer.getName());
    }

    /**
     * Opens a history GUI showing a specific player's history (admin use).
     */
    public HistoryGui(NexAuctionHouse plugin, Player viewer, UUID targetUuid, String targetName) {
        super(plugin, viewer);
        this.targetUuid = targetUuid;
        this.targetName = targetName;
    }

    @Override
    protected String getGuiConfigName() {
        return "history";
    }

    @Override
    protected String[] titlePlaceholders() {
        return new String[]{"{player}", escapeMiniMessage(targetName)};
    }

    @Override
    protected List<ItemStack> getDisplayItems() {
        logs = plugin.getAuctionManager().getDao()
                .getPlayerHistory(targetUuid, plugin.getConfigManager().getHistoryLimit());

        FileConfiguration cfg = plugin.getGuiConfig().getGui(getGuiConfigName());
        List<String> saleLore = cfg.getStringList("sale-item-lore");
        List<String> purchaseLore = cfg.getStringList("purchase-item-lore");

        List<ItemStack> displayItems = new ArrayList<>();
        for (TransactionLog log : logs) {
            boolean isSeller = log.getSellerUuid().equals(targetUuid);
            displayItems.add(withLore(log.getItemStack(), isSeller ? saleLore : purchaseLore,
                    "{item}", itemLabel(log.getItemStack()),
                    "{buyer}", playerName(log.getBuyerUuid()),
                    "{seller}", playerName(log.getSellerUuid()),
                    "{price}", format(log.getPrice(), log),
                    "{tax}", format(log.getTaxAmount(), log),
                    "{revenue}", format(log.getPrice() - log.getTaxAmount(), log),
                    "{time}", TimeUtil.formatDuration(Math.max(1, System.currentTimeMillis() - log.getTimestamp())),
                    "{action}", log.getAction()));
        }
        return displayItems;
    }

    private String format(double amount, TransactionLog log) {
        return plugin.getEconomyManager().format(amount, log.getCurrency());
    }

    private String playerName(UUID uuid) {
        if (uuid == null) return "-";
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        return name == null ? plugin.getLangManager().getRaw("history.unknown-player") : escapeMiniMessage(name);
    }

    @Override
    protected void onItemClick(InventoryClickEvent event, int itemIndex) {
        // Right-click opens item preview
        if (event.isRightClick() && itemIndex < logs.size()) {
            new PreviewGui(plugin, viewer, logs.get(itemIndex).getItemStack(), this::open).open();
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
