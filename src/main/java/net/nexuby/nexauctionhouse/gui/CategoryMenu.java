package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Shows category buttons. When a category is clicked, the main menu is shown again with
 * only the items of that category; its search and sort order stay as they were.
 */
public class CategoryMenu extends AbstractGui {

    private final MainMenu menu;
    private final Map<Integer, Predicate<Material>> categorySlots = new HashMap<>();
    private final Map<Integer, String> categoryNames = new HashMap<>();
    private int backSlot = -1;

    public CategoryMenu(NexAuctionHouse plugin, Player viewer) {
        this(plugin, viewer, new MainMenu(plugin, viewer));
    }

    public CategoryMenu(NexAuctionHouse plugin, Player viewer, String searchQuery) {
        this(plugin, viewer, new MainMenu(plugin, viewer, searchQuery));
    }

    public CategoryMenu(NexAuctionHouse plugin, Player viewer, MainMenu menu) {
        super(plugin, viewer);
        this.menu = menu;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("categories");
        if (cfg == null) return;

        inventory = createInventory(cfg, "categories", 36);
        categorySlots.clear();

        ConfigurationSection categories = cfg.getConfigurationSection("categories");
        if (categories != null) {
            for (String key : categories.getKeys(false)) {
                ConfigurationSection category = categories.getConfigurationSection(key);
                int slot = placeButton(categories, key);
                if (slot >= 0) {
                    categorySlots.put(slot, filter(category, categories));
                    categoryNames.put(slot, category.getString("name", key));
                }
            }
        }

        backSlot = placeButton(cfg.getConfigurationSection("buttons"), "back");
        applyFiller(cfg);
    }

    private Predicate<Material> filter(ConfigurationSection category, ConfigurationSection all) {
        List<String> patterns = category.getStringList("filter").stream()
                .map(pattern -> pattern.toUpperCase(Locale.ROOT)).toList();
        return switch (category.getString("filter-type", "").toLowerCase(Locale.ROOT)) {
            case "block" -> Material::isBlock;
            case "food" -> Material::isEdible;
            case "misc" -> uncategorized(all);
            default -> patterns.isEmpty()
                    ? material -> true
                    : material -> patterns.stream().anyMatch(material.name()::contains);
        };
    }

    /** "Everything else" is what no other category shows; it used to include swords and tools. */
    private Predicate<Material> uncategorized(ConfigurationSection all) {
        List<Predicate<Material>> others = new ArrayList<>();
        for (String key : all.getKeys(false)) {
            ConfigurationSection category = all.getConfigurationSection(key);
            if (category == null) continue;
            boolean misc = category.getString("filter-type", "").equalsIgnoreCase("misc");
            boolean unfiltered = category.getString("filter-type", "").isEmpty() && category.getStringList("filter").isEmpty();
            if (!misc && !unfiltered) others.add(filter(category, all));
        }
        return material -> others.stream().noneMatch(other -> other.test(material));
    }

    /** A bundle belongs to every category one of its items belongs to. */
    private static boolean matches(AuctionItem auction, Predicate<Material> filter) {
        if (!auction.isBundle()) return filter.test(auction.getItemStack().getType());
        for (ItemStack item : auction.getBundleItems()) {
            if (filter.test(item.getType())) return true;
        }
        return false;
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == backSlot) {
            menu.setFilter(null, null);
            menu.open();
            return;
        }

        Predicate<Material> filter = categorySlots.get(slot);
        if (filter != null) {
            menu.setFilter(auction -> matches(auction, filter), categoryNames.get(slot));
            menu.open();
        }
    }
}
