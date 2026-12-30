package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.config.ConfigManager;
import net.nexuby.nexauctionhouse.listener.ChatInputListener;
import net.nexuby.nexauctionhouse.util.Numbers;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Admin GUI for the listing rules in config.yml: blocked materials, enchantments, lore, item
 * tags, plugin items, worlds, the whitelist and price limits. Laid out by gui/blacklist.yml.
 *
 * Left click on a list adds an entry (typed in chat), right click removes the last one.
 */
public class BlacklistGui extends AbstractGui {

    /** Button in the menu -> list in config.yml. */
    private static final Map<String, String> LISTS = Map.of(
            "materials", "blacklist.materials",
            "enchantments", "blacklist.enchantments",
            "lore-keywords", "blacklist.lore-keywords",
            "nbt-tags", "blacklist.nbt-tags",
            "custom-items", "blacklist.custom-items",
            "disabled-worlds", "blacklist.disabled-worlds",
            "whitelist-materials", "blacklist.whitelist-materials");

    private static final int SHOWN_ENTRIES = 10;

    private final Runnable backAction;
    private final Map<Integer, String> listSlots = new HashMap<>();
    private int modeSlot = -1;
    private int backSlot = -1;

    public BlacklistGui(NexAuctionHouse plugin, Player viewer) {
        this(plugin, viewer, null);
    }

    public BlacklistGui(NexAuctionHouse plugin, Player viewer, Runnable backAction) {
        super(plugin, viewer);
        this.backAction = backAction;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("blacklist");
        if (cfg == null) return;
        inventory = createInventory(cfg, "blacklist", 54);
        listSlots.clear();

        ConfigManager config = plugin.getConfigManager();
        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        modeSlot = placeButton(buttons, config.isWhitelistMode() ? "mode-whitelist" : "mode-blacklist");
        backSlot = placeButton(buttons, "back");

        ConfigurationSection lists = cfg.getConfigurationSection("lists");
        for (Map.Entry<String, String> entry : LISTS.entrySet()) {
            int slot = placeList(lists, entry.getKey(), config.getConfig().getStringList(entry.getValue()));
            if (slot >= 0) listSlots.put(slot, entry.getKey());
        }

        List<String> priceLimits = new ArrayList<>();
        config.getMaterialPriceLimits().forEach((material, limits) -> priceLimits.add(
                material + ": " + Numbers.money(limits[0]) + " - " + Numbers.money(limits[1])));
        placeList(lists, "price-limits", priceLimits);
        applyFiller(cfg);
    }

    /** The line that contains {entries} is repeated for every entry of the list. */
    private int placeList(ConfigurationSection lists, String key, List<String> entries) {
        ConfigurationSection section = lists == null ? null : lists.getConfigurationSection(key);
        if (section == null) return -1;
        int slot = section.getInt("slot", -1);
        if (slot < 0 || slot >= inventory.getSize()) return -1;

        List<String> lines = new ArrayList<>();
        for (String line : section.getStringList("lore")) {
            if (!line.contains("{entries}")) {
                lines.add(line);
                continue;
            }
            if (entries.isEmpty()) {
                lines.add(line.replace("{entries}", plugin.getLangManager().getRaw("blacklist.none")));
            }
            for (int i = 0; i < Math.min(SHOWN_ENTRIES, entries.size()); i++) {
                lines.add(line.replace("{entries}", escapeMiniMessage(entries.get(i))));
            }
            if (entries.size() > SHOWN_ENTRIES) {
                lines.add(line.replace("{entries}", plugin.getLangManager().getRaw("blacklist.more",
                        "{count}", String.valueOf(entries.size() - SHOWN_ENTRIES))));
            }
        }

        var item = createButton(section);
        var meta = item.getItemMeta();
        if (meta != null) {
            meta.lore(lore(lines, "{count}", String.valueOf(entries.size())));
            item.setItemMeta(meta);
        }
        inventory.setItem(slot, item);
        return slot;
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == backSlot) {
            if (backAction != null) backAction.run();
            else viewer.closeInventory();
        } else if (slot == modeSlot) {
            toggleMode();
        } else if (listSlots.containsKey(slot)) {
            if (event.isRightClick()) removeLast(LISTS.get(listSlots.get(slot)));
            else promptAdd(listSlots.get(slot));
        }
    }

    private void toggleMode() {
        String newMode = plugin.getConfigManager().isWhitelistMode() ? "blacklist" : "whitelist";
        save("blacklist.mode", newMode);
        viewer.sendMessage(plugin.getLangManager().prefixedParsed("blacklist.mode-changed",
                "{mode}", plugin.getLangManager().getRaw("blacklist.mode-" + newMode)));
        open();
    }

    private void promptAdd(String list) {
        String path = LISTS.get(list);
        ChatInputListener.ask(plugin, viewer, "blacklist.enter-value", input -> {
            String value = input == null ? null : clean(list, input);
            List<String> entries = new ArrayList<>(plugin.getConfig().getStringList(path));
            if (input == null) {
                message("blacklist.action-cancelled");
            } else if (value == null) {
                message("blacklist.invalid-value", "{value}", input);
            } else if (entries.contains(value)) {
                message("blacklist.already-exists", "{value}", value);
            } else {
                entries.add(value);
                save(path, entries);
                message("blacklist.added", "{value}", value);
            }
            open();
        }, "{type}", plugin.getLangManager().getRaw("blacklist.type-" + list));
    }

    /**
     * Writes the value the way the rules compare it, or returns null when it can never match.
     * "diamond sword" used to be saved as typed and then blocked nothing.
     */
    private static String clean(String list, String input) {
        String value = input.trim();
        String key = value.toLowerCase(Locale.ROOT).replace(' ', '_');
        return switch (list) {
            case "materials", "whitelist-materials" -> {
                Material material = Material.matchMaterial(key);
                yield material == null ? null : material.name();
            }
            case "enchantments" -> {
                NamespacedKey enchantment = NamespacedKey.fromString(key);
                yield enchantment == null || Registry.ENCHANTMENT.get(enchantment) == null
                        ? null : enchantment.getKey().toUpperCase(Locale.ROOT);
            }
            case "nbt-tags" -> key.contains(":") && NamespacedKey.fromString(key) != null ? key : null;
            case "custom-items" -> value.contains(":") ? value : null;
            default -> value.isEmpty() ? null : value;
        };
    }

    private void removeLast(String path) {
        List<String> entries = new ArrayList<>(plugin.getConfig().getStringList(path));
        if (entries.isEmpty()) {
            message("blacklist.list-empty");
            return;
        }
        String removed = entries.removeLast();
        save(path, entries);
        message("blacklist.removed", "{value}", removed);
        open();
    }

    private void save(String path, Object value) {
        plugin.getConfig().set(path, value);
        plugin.saveConfig();
        plugin.getConfigManager().load();
    }
}
