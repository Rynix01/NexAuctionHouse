package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.util.Tasks;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.database.AuctionDAO;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.TransactionLog;
import org.bukkit.Bukkit;
import org.bukkit.Material;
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
    private Stats stats;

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

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        placeButton(buttons, "overview",
                "{active}", String.valueOf(plugin.getAuctionManager().getActiveAuctionCount()),
                "{sales_day}", String.valueOf(stats.salesDay()),
                "{volume_day}", plugin.getEconomyManager().format(stats.volumeDay()),
                "{sales_week}", String.valueOf(stats.salesWeek()),
                "{volume_week}", plugin.getEconomyManager().format(stats.volumeWeek()));
        placeButton(buttons, "top-sellers");
        closeSlot = placeButton(buttons, backAction == null ? "close" : "back");
        if (closeSlot < 0) closeSlot = placeButton(buttons, "close");

        placeMostExpensiveSale(cfg.getConfigurationSection("most-expensive-sale"), stats.mostExpensive());
        placeTopSellers(cfg.getConfigurationSection("seller"), cfg.getIntegerList("seller-slots"));
        applyFiller(cfg);
    }

    private record Stats(int salesDay, double volumeDay, int salesWeek, double volumeWeek,
                         TransactionLog mostExpensive, List<String[]> topSellers) {
    }

    /** Counting years of sales can take longer than a tick, so the server does not wait for it. */
    @Override
    public void open() {
        FileConfiguration cfg = guiConfig("admin-stats");
        int sellers = cfg == null ? 0 : cfg.getIntegerList("seller-slots").size();
        Tasks.async(plugin, () -> {
            AuctionDAO dao = plugin.getAuctionManager().getDao();
            long now = System.currentTimeMillis();
            long lastDay = now - 86_400_000L;
            long lastWeek = now - 604_800_000L;
            Stats loaded = new Stats(dao.getSaleCountSince(lastDay), dao.getTotalVolumeSince(lastDay),
                    dao.getSaleCountSince(lastWeek), dao.getTotalVolumeSince(lastWeek),
                    dao.getMostExpensiveSale(), sellers == 0 ? List.of() : dao.getTopSellers(sellers));
            Tasks.onPlayer(plugin, viewer, () -> {
                stats = loaded;
                super.open();
            });
        });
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

    private void placeTopSellers(ConfigurationSection section, List<Integer> slots) {
        if (section == null || slots.isEmpty()) return;
        List<String[]> topSellers = stats.topSellers();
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

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        if (event.getRawSlot() != closeSlot || closeSlot < 0 || !checkCooldown(viewer)) return;
        if (backAction != null) backAction.run();
        else viewer.closeInventory();
    }
}
