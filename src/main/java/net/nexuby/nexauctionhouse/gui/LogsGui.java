package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.database.AuctionDAO;
import net.nexuby.nexauctionhouse.listener.TextInput;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.model.LogFilter;
import net.nexuby.nexauctionhouse.model.TransactionLog;
import net.nexuby.nexauctionhouse.util.TimeUtil;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Everything that happened in the auction house, for the staff. A log can hold far more
 * entries than a menu should load, so only the page on display is read from the database.
 */
public class LogsGui extends PaginatedGui {

    public static final String TAKE_PERMISSION = "nexauctions.admin.take";

    private final Runnable backAction;
    private UUID target; // null = everybody
    private String targetName;
    private LogFilter filter = LogFilter.ALL;

    private List<TransactionLog> logs = List.of();
    private int total;
    private int filterSlot = -1;
    private int playerSlot = -1;
    private int refreshSlot = -1;
    private int backSlot = -1;
    private int closeSlot = -1;

    public LogsGui(NexAuctionHouse plugin, Player viewer, UUID target, String targetName, Runnable backAction) {
        super(plugin, viewer);
        this.target = target;
        this.targetName = targetName;
        this.backAction = backAction;
    }

    @Override
    protected String getGuiConfigName() {
        return "logs";
    }

    @Override
    protected String[] titlePlaceholders() {
        return new String[]{"{player}", target == null
                ? plugin.getLangManager().getRaw("admin.all-players") : escapeMiniMessage(targetName)};
    }

    @Override
    protected int totalItems() {
        return total;
    }

    @Override
    protected int firstLoaded() {
        return currentPage * itemSlots.size();
    }

    @Override
    protected List<ItemStack> getDisplayItems() {
        AuctionDAO dao = plugin.getAuctionManager().getDao();
        total = dao.countLogs(target, filter.actions());
        currentPage = Math.clamp(currentPage, 0, getMaxPage());
        logs = itemSlots.isEmpty() ? List.of()
                : dao.getLogs(target, filter.actions(), firstLoaded(), itemSlots.size());

        FileConfiguration cfg = plugin.getGuiConfig().getGui(getGuiConfigName());
        List<String> template = new ArrayList<>(cfg.getStringList("log-item-lore"));
        if (viewer.hasPermission(TAKE_PERMISSION)) template.addAll(cfg.getStringList("take-lore"));

        List<ItemStack> items = new ArrayList<>();
        for (TransactionLog log : logs) items.add(withLore(log.getItemStack(), template, placeholders(log)));
        return items;
    }

    private String[] placeholders(TransactionLog log) {
        String action = log.getAction();
        String other = log.getBuyerUuid() == null ? null : playerName(log.getBuyerUuid());
        boolean byStaff = action.equals("ADMIN_CANCEL") || action.equals("TAKE");
        boolean ownItem = Set.of("COLLECT", "TAKE", "DELETE").contains(action);
        String owner = playerName(log.getSellerUuid());
        return new String[]{
                "{action}", plugin.getLangManager().getRaw("logs.action." + action.toLowerCase(Locale.ROOT).replace('_', '-')),
                "{item}", itemLabel(log.getItemStack()),
                "{seller}", ownItem ? null : owner,
                "{owner}", ownItem ? owner : null,
                "{buyer}", byStaff || action.equals("BID") ? null : other,
                "{bidder}", action.equals("BID") ? other : null,
                "{staff}", byStaff ? other : null,
                "{price}", log.getPrice() > 0 ? format(log.getPrice(), log) : null,
                "{tax}", log.getTaxAmount() > 0 ? format(log.getTaxAmount(), log) : null,
                "{date}", plugin.getConfigManager().getDateFormat().format(new Date(log.getTimestamp())),
                "{time}", TimeUtil.formatDuration(Math.max(1, System.currentTimeMillis() - log.getTimestamp())),
                "{id}", log.getAuctionId() > 0 ? String.valueOf(log.getAuctionId()) : null
        };
    }

    private String format(double amount, TransactionLog log) {
        return plugin.getEconomyManager().format(amount, log.getCurrency());
    }

    @Override
    protected void onItemClick(InventoryClickEvent event, int itemIndex) {
        int index = itemIndex - firstLoaded();
        if (index < 0 || index >= logs.size()) return;
        TransactionLog log = logs.get(index);

        if (event.isShiftClick()) {
            if (viewer.hasPermission(TAKE_PERMISSION)) takeCopy(log);
        } else if (event.isRightClick()) {
            AuctionItem bundle = bundleOf(log);
            if (bundle != null) openPreview(bundle, this::open);
            else new PreviewGui(plugin, viewer, log.getItemStack(), this::open).open();
        }
    }

    /** The log only keeps the chest that stands for a bundle; its items are still in the listing. */
    private AuctionItem bundleOf(TransactionLog log) {
        if (!AuctionManager.isBundleIcon(log.getItemStack())) return null;
        AuctionItem auction = plugin.getAuctionManager().getDao().getAuctionById(log.getAuctionId());
        return auction != null && auction.isBundle() ? auction : null;
    }

    /** Gives the staff member the logged item once more, for example to return it to its owner. */
    private void takeCopy(TransactionLog log) {
        AuctionItem bundle = bundleOf(log);
        if (bundle == null && AuctionManager.isBundleIcon(log.getItemStack())) {
            message("logs.bundle-gone");
            return;
        }
        List<ItemStack> items = bundle != null ? bundle.getBundleItems() : List.of(log.getItemStack());
        if (AuctionManager.emptySlots(viewer) < items.size()) {
            message("auction.inventory-full");
            return;
        }
        for (ItemStack item : items) viewer.getInventory().addItem(item.clone());

        plugin.getAuctionManager().getDao().logTransaction(log.getAuctionId(), log.getSellerUuid(),
                viewer.getUniqueId(), log.getItemStack(), 0, 0, "TAKE", "");
        plugin.getLogger().info(viewer.getName() + " took a copy of " + AuctionManager.getItemName(log.getItemStack())
                + " x" + log.getItemStack().getAmount() + " from the logs (entry " + log.getId() + ").");
        message("logs.taken", "{item}", AuctionManager.getItemLabel(log.getItemStack()));
        refresh();
    }

    @Override
    protected void addExtraButtons(ConfigurationSection buttons) {
        filterSlot = placeButton(buttons, "filter");
        if (filterSlot >= 0) {
            List<String> options = new ArrayList<>(List.of(""));
            for (LogFilter option : LogFilter.values()) {
                options.add(plugin.getLangManager().getRaw(
                        option == filter ? "search.sort-selected" : "search.sort-option",
                        "{option}", plugin.getLangManager().getRaw("logs.filter." + option.key())));
            }
            appendLore(filterSlot, options);
        }
        playerSlot = placeButton(buttons, "player");
        if (playerSlot >= 0 && target != null) {
            appendLore(playerSlot, List.of("",
                    plugin.getLangManager().getRaw("search.active-query", "{query}", escapeMiniMessage(targetName)),
                    plugin.getLangManager().getRaw("search.click-to-clear")));
        }
        refreshSlot = placeButton(buttons, "refresh");
        backSlot = placeButton(buttons, "back");
        closeSlot = placeButton(buttons, "close");
    }

    @Override
    protected void handleExtraClick(InventoryClickEvent event, int slot) {
        if (slot == filterSlot) {
            filter = event.isRightClick() ? filter.previous() : filter.next();
            currentPage = 0;
            refresh();
        } else if (slot == playerSlot) {
            if (target != null) show(null, null);
            else TextInput.ask(plugin, viewer, "logs", this::findPlayer);
        } else if (slot == refreshSlot) {
            refresh();
        } else if (slot == backSlot) {
            backAction.run();
        } else if (slot == closeSlot) {
            viewer.closeInventory();
        }
    }

    private void findPlayer(String name) {
        OfflinePlayer found = name == null ? null : knownPlayer(name);
        if (found != null) {
            show(found.getUniqueId(), found.getName() == null ? name : found.getName());
            return;
        }
        if (name != null) message("history.player-not-found");
        open();
    }

    private void show(UUID player, String name) {
        target = player;
        targetName = name;
        currentPage = 0;
        open();
    }

    /** Only names this server knows: asking Mojang for others would stop the server meanwhile. */
    public static OfflinePlayer knownPlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer offline = Bukkit.getOfflinePlayerIfCached(name);
        return offline != null && offline.hasPlayedBefore() ? offline : null;
    }
}
