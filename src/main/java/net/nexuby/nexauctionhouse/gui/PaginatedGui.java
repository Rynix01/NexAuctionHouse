package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Extends AbstractGui with pagination support.
 * Subclasses provide the full item list, and this class handles page slicing and navigation.
 */
public abstract class PaginatedGui extends AbstractGui {

    protected int currentPage = 0;
    protected List<ItemStack> pageItems = List.of();
    protected List<Integer> itemSlots = List.of();

    // Button slots read from config
    protected int prevPageSlot = -1;
    protected int nextPageSlot = -1;

    public PaginatedGui(NexAuctionHouse plugin, Player viewer) {
        super(plugin, viewer);
    }

    /**
     * Subclasses must return the config name for their GUI (e.g. "main-menu").
     */
    protected abstract String getGuiConfigName();

    /**
     * Subclasses must provide the full list of items to paginate.
     */
    protected abstract List<ItemStack> getDisplayItems();

    /**
     * Called when a non-navigation, non-filler slot is clicked.
     * The index is the item's position in the full getDisplayItems() list.
     */
    protected abstract void onItemClick(InventoryClickEvent event, int itemIndex);

    /**
     * Subclasses place their extra buttons here. The section is null when the file has none.
     */
    protected void addExtraButtons(ConfigurationSection buttons) {
        // Default: no extra buttons
    }

    /** How many items there are on all pages together. */
    protected int totalItems() {
        return pageItems.size();
    }

    /** Position in the whole list of the first item getDisplayItems() returned. */
    protected int firstLoaded() {
        return 0;
    }

    /** Extra placeholders of the "info" button, besides {total}, {page} and {pages}. */
    protected String[] infoPlaceholders() {
        return new String[0];
    }

    /** Placeholders for the menu title. */
    protected String[] titlePlaceholders() {
        return new String[0];
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig(getGuiConfigName());
        if (cfg == null) return;

        inventory = createInventory(cfg, getGuiConfigName(), 54, titlePlaceholders());
        populate(cfg);
    }

    /**
     * Refreshes the GUI contents without closing and reopening.
     */
    public void refresh() {
        FileConfiguration cfg = guiConfig(getGuiConfigName());
        if (cfg == null || inventory == null) return;
        clearMenu();
        populate(cfg);
    }

    private void populate(FileConfiguration cfg) {
        itemSlots = cfg.getIntegerList("item-slots").stream()
                .filter(slot -> slot >= 0 && slot < inventory.getSize()).distinct().toList();
        if (itemSlots.isEmpty()) {
            report("gui/" + getGuiConfigName() + ".yml has no usable item-slots, the menu stays empty.");
        }

        pageItems = getDisplayItems();
        // The list may have become shorter since the player opened this page.
        currentPage = Math.max(0, Math.min(currentPage, getMaxPage()));

        int startIndex = currentPage * itemSlots.size() - firstLoaded();
        for (int i = 0; i < itemSlots.size() && startIndex + i < pageItems.size(); i++) {
            place(itemSlots.get(i), pageItems.get(startIndex + i));
        }

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        prevPageSlot = placeNavigation(buttons, "previous-page", currentPage > 0);
        nextPageSlot = placeNavigation(buttons, "next-page", currentPage < getMaxPage());
        placeInfo(buttons);
        addExtraButtons(buttons);
        applyFiller(cfg);
    }

    /** A sign above the list: what is shown here and how much of it there is. */
    private void placeInfo(ConfigurationSection buttons) {
        List<String> placeholders = new ArrayList<>(List.of(
                "{total}", String.valueOf(totalItems()),
                "{page}", String.valueOf(currentPage + 1), "{pages}", String.valueOf(getMaxPage() + 1)));
        placeholders.addAll(List.of(infoPlaceholders()));
        placeButton(buttons, "info", placeholders.toArray(String[]::new));
    }

    /** A page button, or its placeholder when there is no page in that direction. */
    private int placeNavigation(ConfigurationSection buttons, String key, boolean available) {
        if (available) {
            return placeButton(buttons, key,
                    "{page}", String.valueOf(currentPage + 1), "{pages}", String.valueOf(getMaxPage() + 1));
        }
        ConfigurationSection section = buttons == null ? null : buttons.getConfigurationSection(key);
        if (section != null) place(section.getInt("slot", -1), createNavigationPlaceholder(section));
        return -1;
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);

        if (!checkCooldown((Player) event.getWhoClicked())) {
            return;
        }

        int slot = event.getRawSlot();

        // Ignore clicks outside the GUI inventory
        if (slot < 0 || slot >= inventory.getSize()) {
            return;
        }

        if (slot == prevPageSlot) {
            currentPage--;
            refresh();
            return;
        }
        if (slot == nextPageSlot) {
            currentPage++;
            refresh();
            return;
        }

        // Check if it's an item slot
        int slotIndex = itemSlots.indexOf(slot);
        if (slotIndex >= 0) {
            int itemIndex = (currentPage * itemSlots.size()) + slotIndex;
            if (itemIndex < totalItems()) {
                onItemClick(event, itemIndex);
                return;
            }
        }

        // Pass to subclass for handling extra buttons
        handleExtraClick(event, slot);
    }

    /**
     * Override this to handle clicks on your extra buttons.
     */
    protected void handleExtraClick(InventoryClickEvent event, int slot) {
        // Default: nothing
    }

    protected int getMaxPage() {
        if (totalItems() == 0 || itemSlots.isEmpty()) return 0;
        return (totalItems() - 1) / itemSlots.size();
    }

    protected int getCurrentPage() {
        return currentPage;
    }

    private ItemStack createNavigationPlaceholder(ConfigurationSection section) {
        String configured = section.getString("empty-material", "THEME");
        if (configured.equalsIgnoreCase("THEME")) return createThemedFiller();

        ItemStack placeholder = new ItemStack(material(configured, Material.BLACK_STAINED_GLASS_PANE));
        var meta = placeholder.getItemMeta();
        if (meta != null) {
            nameFiller(meta, section.getString("empty-name", " "));
            placeholder.setItemMeta(meta);
        }
        return placeholder;
    }
}
