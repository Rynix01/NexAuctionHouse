package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.util.Tasks;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.database.AuctionDAO;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.ExpiredItem;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Items waiting for the player: expired and cancelled listings, and anything that did not fit. */
public class ExpiredGui extends PaginatedGui {

    private final Runnable backAction;
    private final List<ExpiredItem> expiredItems = new ArrayList<>();
    private int collectAllSlot = -1;
    private int backSlot = -1;
    private int closeSlot = -1;

    public ExpiredGui(NexAuctionHouse plugin, Player viewer) {
        this(plugin, viewer, () -> new MainMenu(plugin, viewer).open());
    }

    public ExpiredGui(NexAuctionHouse plugin, Player viewer, Runnable backAction) {
        super(plugin, viewer);
        this.backAction = backAction;
    }

    @Override
    protected String getGuiConfigName() {
        return "expired";
    }

    @Override
    protected List<ItemStack> getDisplayItems() {
        expiredItems.clear();
        expiredItems.addAll(plugin.getAuctionManager().getDao().getExpiredItems(viewer.getUniqueId()));

        List<String> template = plugin.getGuiConfig().getGui(getGuiConfigName()).getStringList("expired-item-lore");
        SimpleDateFormat dateFormat = plugin.getConfigManager().getDateFormat();

        List<ItemStack> displayItems = new ArrayList<>();
        for (ExpiredItem expired : expiredItems) {
            displayItems.add(withLore(expired.getItemStack(), template,
                    "{item}", itemLabel(expired.getItemStack()),
                    // The price is not kept with these items. The line used to read "N/A"; now it is left out.
                    "{price}", null,
                    "{reason}", plugin.getLangManager().getRaw(
                            "expired-reason." + expired.getReason().toLowerCase(Locale.ROOT).replace('_', '-')),
                    "{date}", dateFormat.format(new Date(expired.getCreatedAt()))));
        }
        return displayItems;
    }

    @Override
    protected void onItemClick(InventoryClickEvent event, int itemIndex) {
        if (itemIndex >= expiredItems.size()) return;
        if (collect(expiredItems.get(itemIndex)) == Result.NO_SPACE) message("auction.inventory-full");
        Tasks.save(viewer);
        refresh();
    }

    private enum Result { COLLECTED, NO_SPACE, GONE }

    private Result collect(ExpiredItem expired) {
        // Checked first: claiming and storing again gave the item a new date with every click.
        if (!hasRoomFor(expired.getItemStack())) return Result.NO_SPACE;

        AuctionDAO dao = plugin.getAuctionManager().getDao();
        if (!dao.claimExpiredItem(expired.getId(), viewer.getUniqueId())) return Result.GONE;

        var leftovers = viewer.getInventory().addItem(expired.getItemStack().clone());
        for (ItemStack leftover : leftovers.values()) {
            dao.insertExpiredItem(viewer.getUniqueId(), viewer.getName(), leftover, expired.getReason());
        }
        dao.logTransaction(0, viewer.getUniqueId(), null, expired.getItemStack(), 0, 0, "COLLECT", "");
        return Result.COLLECTED;
    }

    private boolean hasRoomFor(ItemStack item) {
        int room = 0;
        for (ItemStack content : viewer.getInventory().getStorageContents()) {
            if (content == null || content.getType().isAir()) return true;
            if (content.isSimilar(item)) room += content.getMaxStackSize() - content.getAmount();
        }
        return room >= item.getAmount();
    }

    private void collectAll() {
        int collected = 0;
        boolean noSpace = false;
        for (ExpiredItem expired : new ArrayList<>(expiredItems)) {
            switch (collect(expired)) {
                case COLLECTED -> collected++;
                case NO_SPACE -> noSpace = true;
                case GONE -> { }
            }
        }
        if (collected > 0) Tasks.save(viewer);
        if (collected > 0) message("auction.collected", "{amount}", String.valueOf(collected));
        if (noSpace) message("auction.inventory-full");
    }

    @Override
    protected void addExtraButtons(ConfigurationSection buttons) {
        collectAllSlot = placeButton(buttons, "collect-all", "{count}", String.valueOf(expiredItems.size()));
        backSlot = placeButton(buttons, "back");
        closeSlot = placeButton(buttons, "close");
    }

    @Override
    protected void handleExtraClick(InventoryClickEvent event, int slot) {
        if (slot == collectAllSlot) {
            collectAll();
            refresh();
        } else if (slot == backSlot) {
            backAction.run();
        } else if (slot == closeSlot) {
            viewer.closeInventory();
        }
    }
}
