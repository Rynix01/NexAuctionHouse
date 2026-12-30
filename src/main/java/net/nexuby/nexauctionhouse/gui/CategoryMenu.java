package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.manager.AuctionManager;
import java.util.stream.Collectors;
import java.util.regex.Pattern;
import java.util.Arrays;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.model.AuctionItem;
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
    private final Map<Integer, Predicate<ItemStack>> categorySlots = new HashMap<>();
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

    /** An item belongs to a category when any of its rules fits; without rules everything does. */
    private Predicate<ItemStack> filter(ConfigurationSection category, ConfigurationSection all) {
        List<Predicate<ItemStack>> rules = new ArrayList<>();
        switch (category.getString("filter-type", "").toLowerCase(Locale.ROOT)) {
            case "block" -> rules.add(item -> item.getType().isBlock());
            case "food" -> rules.add(item -> item.getType().isEdible());
            case "misc" -> rules.add(uncategorized(all));
            default -> { }
        }

        List<String> materials = category.getStringList("filter").stream()
                .map(pattern -> pattern.toUpperCase(Locale.ROOT)).toList();
        if (!materials.isEmpty()) {
            rules.add(item -> materials.stream().anyMatch(item.getType().name()::contains));
        }
        List<Pattern> names = wildcards(category, "item-names");
        if (!names.isEmpty()) rules.add(item -> matchesAny(names, AuctionManager.getItemName(item)));
        List<Pattern> ids = wildcards(category, "custom-items");
        if (!ids.isEmpty()) {
            rules.add(item -> matchesAny(ids, plugin.getItemHookManager().getCustomItemId(item)));
        }
        return rules.isEmpty() ? item -> true : item -> rules.stream().anyMatch(rule -> rule.test(item));
    }

    /** "*" stands for any text: "*Sword", "Magic*", "itemsadder:ruby_*". Upper and lower case are the same. */
    private static List<Pattern> wildcards(ConfigurationSection category, String key) {
        return category.getStringList(key).stream().map(text -> Pattern.compile(
                Arrays.stream(text.split("\\*", -1)).map(Pattern::quote).collect(Collectors.joining(".*")),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)).toList();
    }

    private static boolean matchesAny(List<Pattern> patterns, String text) {
        return text != null && patterns.stream().anyMatch(pattern -> pattern.matcher(text).matches());
    }

    /** "Everything else" is what no other category shows; it used to include swords and tools. */
    private Predicate<ItemStack> uncategorized(ConfigurationSection all) {
        List<Predicate<ItemStack>> others = new ArrayList<>();
        for (String key : all.getKeys(false)) {
            ConfigurationSection category = all.getConfigurationSection(key);
            if (category == null) continue;
            boolean misc = category.getString("filter-type", "").equalsIgnoreCase("misc");
            boolean unfiltered = List.of("filter-type", "filter", "item-names", "custom-items").stream()
                    .noneMatch(category::contains);
            if (!misc && !unfiltered) others.add(filter(category, all));
        }
        return item -> others.stream().noneMatch(other -> other.test(item));
    }

    /** A bundle belongs to every category one of its items belongs to. */
    private static boolean matches(AuctionItem auction, Predicate<ItemStack> filter) {
        return AuctionManager.itemsOf(auction).stream().anyMatch(filter);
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

        Predicate<ItemStack> filter = categorySlots.get(slot);
        if (filter != null) {
            menu.setFilter(auction -> matches(auction, filter), categoryNames.get(slot));
            menu.open();
        }
    }
}
