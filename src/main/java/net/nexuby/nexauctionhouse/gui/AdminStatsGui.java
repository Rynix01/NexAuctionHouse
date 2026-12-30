package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.database.AuctionDAO;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.TransactionLog;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.List;
import java.util.UUID;

/**
 * Server-wide market statistics: sales and volume, the most expensive sale and the best
 * sellers. Laid out by gui/admin-stats.yml.
 */
public class AdminStatsGui extends AbstractGui {

    private final Runnable backAction;
    private int closeSlot = -1;

    public AdminStatsGui(NexAuctionHouse plugin, Player viewer) {
        this(plugin, viewer, null);
    }

    public AdminStatsGui(NexAuctionHouse plugin, Player viewer, Runnable backAction) {
        super(plugin, viewer);
        this.backAction = backAction;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("admin-stats");
        if (cfg == null) return;
        inventory = createInventory(cfg, "admin-stats", 54);

        AuctionDAO dao = plugin.getAuctionManager().getDao();
        long now = System.currentTimeMillis();
        long lastDay = now - 86_400_000L;
        long lastWeek = now - 604_800_000L;

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        placeButton(buttons, "overview",
                "{active}", String.valueOf(plugin.getAuctionManager().getActiveAuctionsList().size()),
                "{sales_day}", String.valueOf(dao.getSaleCountSince(lastDay)),
                "{volume_day}", plugin.getEconomyManager().format(dao.getTotalVolumeSince(lastDay)),
                "{sales_week}", String.valueOf(dao.getSaleCountSince(lastWeek)),
                "{volume_week}", plugin.getEconomyManager().format(dao.getTotalVolumeSince(lastWeek)));
        placeButton(buttons, "top-sellers");
        closeSlot = placeButton(buttons, backAction == null ? "close" : "back");
        if (closeSlot < 0) closeSlot = placeButton(buttons, "close");

        placeMostExpensiveSale(cfg.getConfigurationSection("most-expensive-sale"), dao.getMostExpensiveSale());
        placeTopSellers(cfg.getConfigurationSection("seller"), cfg.getIntegerList("seller-slots"), dao);
        applyFiller(cfg);
    }

    private void placeMostExpensiveSale(ConfigurationSection section, TransactionLog sale) {
        if (section == null) return;
        if (sale == null) {
            ConfigurationSection empty = section.getConfigurationSection("empty");
            if (empty != null) place(section.getInt("slot", -1), createButton(empty));
            return;
        }
        place(section.getInt("slot", -1), withLore(sale.getItemStack(), section.getStringList("lore"),
                "{item}", itemLabel(sale.getItemStack()),
                "{price}", plugin.getEconomyManager().format(sale.getPrice(), sale.getCurrency()),
                "{seller}", playerName(sale.getSellerUuid()),
                "{buyer}", playerName(sale.getBuyerUuid())));
    }

    private void placeTopSellers(ConfigurationSection section, List<Integer> slots, AuctionDAO dao) {
        if (section == null || slots.isEmpty()) return;
        List<String[]> topSellers = dao.getTopSellers(slots.size());
        for (int i = 0; i < topSellers.size() && i < slots.size(); i++) {
            String[] data = topSellers.get(i);
            UUID seller = UUID.fromString(data[0]);
            ItemStack head = createButton(section, Material.PLAYER_HEAD,
                    "{rank}", String.valueOf(i + 1),
                    "{player}", playerName(seller),
                    "{sales}", data[1],
                    "{total}", plugin.getEconomyManager().format(Double.parseDouble(data[2])));
            if (head.getItemMeta() instanceof SkullMeta skull) {
                skull.setOwningPlayer(Bukkit.getOfflinePlayer(seller));
                head.setItemMeta(skull);
            }
            place(slots.get(i), head);
        }
    }

    private String playerName(UUID uuid) {
        if (uuid == null) return "-";
        OfflinePlayer player = Bukkit.getOfflinePlayer(uuid);
        return player.getName() == null
                ? plugin.getLangManager().getRaw("history.unknown-player") : escapeMiniMessage(player.getName());
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (event.getRawSlot() != closeSlot || closeSlot < 0 || !checkCooldown(viewer)) return;
        if (backAction != null) backAction.run();
        else viewer.closeInventory();
    }
}
