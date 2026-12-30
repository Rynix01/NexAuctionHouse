package net.nexuby.nexauctionhouse.gui;

import java.util.function.Function;
import java.util.AbstractList;
import java.util.Map;
import java.util.HashMap;
import net.kyori.adventure.text.Component;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.listener.ChatInputListener;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.util.MiniText;
import net.nexuby.nexauctionhouse.util.Numbers;
import net.nexuby.nexauctionhouse.util.TimeUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Base class for all custom GUIs. Implements InventoryHolder so we can
 * identify our menus in click events and prevent item duplication.
 *
 * Every menu is laid out by a file in the gui/ folder. A mistake in one of those files must
 * never keep a menu from opening, so sizes, slots and materials are checked here, once.
 */
public abstract class AbstractGui implements InventoryHolder {

    // Tracks which players currently have a GUI open - prevents concurrent menu exploits
    private static final Set<UUID> OPEN_GUIS = ConcurrentHashMap.newKeySet();
    // Mistakes in the gui files that were already reported, so the console is not flooded
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    protected final NexAuctionHouse plugin;
    protected final Player viewer;
    protected Inventory inventory;
    // Buttons with "actions" in the gui file, by slot
    private final Map<Integer, List<String>> buttonActions = new HashMap<>();

    // Click cooldown per player to prevent rapid-fire exploits (millis)
    private static final long CLICK_COOLDOWN = 200L;
    private static final ConcurrentHashMap<UUID, Long> lastClickTime = new ConcurrentHashMap<>();

    public AbstractGui(NexAuctionHouse plugin, Player viewer) {
        this.plugin = plugin;
        this.viewer = viewer;
    }

    /**
     * Build and populate the inventory contents.
     */
    protected abstract void build();

    /**
     * Handle a click event within this GUI.
     */
    public abstract void handleClick(InventoryClickEvent event);

    /**
     * A click in the menu. Buttons with "actions" in the gui file run those; every other
     * click goes to the menu itself.
     */
    public final void click(InventoryClickEvent event) {
        List<String> actions = buttonActions.get(event.getRawSlot());
        if (actions == null) {
            handleClick(event);
            return;
        }
        event.setCancelled(true);
        if (!checkCooldown(viewer)) return;
        ButtonActions.run(plugin, this, actions, () -> {
            lastClickTime.remove(viewer.getUniqueId()); // the same click, not a second one
            handleClick(event);
        });
    }

    /**
     * Called when the GUI is closed.
     */
    public void onClose() {
        OPEN_GUIS.remove(viewer.getUniqueId());
    }

    /**
     * Opens the GUI for the viewer.
     */
    public void open() {
        // A player who opens a menu is no longer answering an earlier "type it in chat" question.
        ChatInputListener.cancelInput(viewer.getUniqueId());
        build();
        if (inventory == null) return;
        viewer.openInventory(inventory);
        // Opening closes the previous menu first, which clears the mark, so it is set afterwards.
        OPEN_GUIS.add(viewer.getUniqueId());
    }

    /**
     * Parses a MiniMessage string and strips the default italic decoration.
     * Minecraft applies italic by default to custom names/lore; this resets it
     * so users can opt-in with <italic> if they want.
     */
    protected static Component text(String miniMessage) {
        return MiniText.parse(miniMessage);
    }

    /** The item's name for a menu text, translated by the player's game unless it was renamed. */
    protected static String itemLabel(ItemStack item) {
        return MiniText.escapeLabel(AuctionManager.getItemLabel(item));
    }

    protected static String escapeMiniMessage(String value) {
        return MiniText.escape(value);
    }

    /**
     * Checks click cooldown to prevent rapid-fire item duplication.
     * Returns true if the click should be allowed.
     */
    public boolean checkCooldown(Player player) {
        long now = System.currentTimeMillis();
        Long last = lastClickTime.get(player.getUniqueId());

        if (last != null && (now - last) < CLICK_COOLDOWN) {
            return false;
        }

        lastClickTime.put(player.getUniqueId(), now);
        return true;
    }

    /**
     * Marks the player as no longer having a GUI open.
     */
    public static void removeViewer(UUID uuid) {
        OPEN_GUIS.remove(uuid);
        lastClickTime.remove(uuid);
    }

    public static boolean hasOpenGui(UUID uuid) {
        return OPEN_GUIS.contains(uuid);
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    // -- Helper methods for building GUI items from config --

    /** Loads the menu's file, or explains in the console why the menu cannot open. */
    protected FileConfiguration guiConfig(String name) {
        FileConfiguration cfg = plugin.getGuiConfig().getGui(name);
        if (cfg == null) plugin.getLogger().warning("GUI config '" + name + "' not found!");
        return cfg;
    }

    /**
     * Creates the menu's inventory from its "title" and "size". A chest menu has whole rows,
     * so any other size is rounded instead of failing. A title without a colour of its own
     * takes the colour of the player's theme.
     */
    protected Inventory createInventory(FileConfiguration cfg, String name, int defaultSize, String... replacements) {
        int size = cfg.getInt("size", defaultSize);
        int valid = Math.max(9, Math.min(54, (int) Math.ceil(size / 9.0) * 9));
        if (valid != size) {
            report("gui/" + name + ".yml: size " + size + " is not a multiple of 9 between 9 and 54, using " + valid + ".");
        }

        buttonActions.clear();
        String themeColor = plugin.getThemeManager() == null
                ? "" : plugin.getThemeManager().getTitleColor(viewer.getUniqueId());
        return Bukkit.createInventory(this, valid,
                text(themeColor + Objects.requireNonNullElse(
                        fill(cfg.getString(titleKey(), cfg.getString("title", name)), replacements), "")));
    }

    /** Which line of the gui file is the title. */
    protected String titleKey() {
        return "title";
    }

    /** Empties the menu before it is filled again. */
    protected void clearMenu() {
        inventory.clear();
        buttonActions.clear();
    }

    /** Puts an item into the menu; a slot outside the menu is ignored. */
    protected void place(int slot, ItemStack item) {
        if (slot >= 0 && slot < inventory.getSize()) inventory.setItem(slot, item);
    }

    /**
     * Places the button described under the given key and returns its slot,
     * or -1 when the server owner removed the button.
     */
    protected int placeButton(ConfigurationSection buttons, String key, String... replacements) {
        ConfigurationSection section = buttons == null ? null : buttons.getConfigurationSection(key);
        if (section == null) return -1;

        int slot = section.getInt("slot", -1);
        if (slot < 0 || slot >= inventory.getSize()) return -1;
        inventory.setItem(slot, createButton(section, replacements));
        if (section.contains("actions")) buttonActions.put(slot, section.getStringList("actions"));
        else buttonActions.remove(slot);
        return slot;
    }

    /** Buttons the server owner added: any section with a name of its own and "actions". */
    private void placeOwnButtons(ConfigurationSection buttons) {
        if (buttons == null) return;
        for (String key : buttons.getKeys(false)) {
            ConfigurationSection section = buttons.getConfigurationSection(key);
            if (section == null || !section.contains("actions")) continue;
            int slot = section.getInt("slot", -1);
            // What the menu shows there itself comes first
            if (slot >= 0 && slot < inventory.getSize() && inventory.getItem(slot) == null) {
                placeButton(buttons, key, "{player}", escapeMiniMessage(viewer.getName()));
            }
        }
    }

    /** Adds lines below the text of a button that is already in the menu. */
    protected void appendLore(int slot, List<String> lines) {
        ItemStack button = inventory.getItem(slot);
        if (button == null) return;
        ItemMeta meta = button.getItemMeta();
        if (meta == null) return;
        List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
        lore.addAll(lore(lines));
        meta.lore(lore);
        button.setItemMeta(meta);
        inventory.setItem(slot, button);
    }

    protected String playerName(UUID uuid) {
        if (uuid == null) return "-";
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        return name == null ? plugin.getLangManager().getRaw("history.unknown-player") : escapeMiniMessage(name);
    }

    /**
     * Creates an item from a config section. Known keys: material, theme-button, amount, name,
     * lore, glow, custom-model-data (number or list of texts), item-model and flags.
     */
    protected ItemStack createButton(ConfigurationSection section, String... replacements) {
        return createButton(section, Material.STONE, replacements);
    }

    protected ItemStack createButton(ConfigurationSection section, Material fallback, String... replacements) {
        if (section == null) return new ItemStack(fallback);

        Material material = null;
        String themeButton = section.getString("theme-button");
        if (themeButton != null && plugin.getThemeManager() != null) {
            material = plugin.getThemeManager().getButtonMaterial(viewer.getUniqueId(), themeButton);
        }
        if (material == null) material = material(section.getString("material"), fallback);

        ItemStack item = new ItemStack(material, Math.max(1, Math.min(99, section.getInt("amount", 1))));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        if (section.contains("name")) {
            meta.displayName(text(fill(section.getString("name", " "), replacements)));
        }
        if (section.contains("lore")) {
            meta.lore(lore(section.getStringList("lore"), replacements));
        }
        if (section.contains("glow")) {
            meta.setEnchantmentGlintOverride(section.getBoolean("glow"));
        }
        for (String flag : section.getStringList("flags")) {
            try {
                meta.addItemFlags(ItemFlag.valueOf(flag.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException exception) {
                report("Unknown item flag '" + flag + "' at " + section.getCurrentPath() + ".");
            }
        }
        applyModel(section, meta);

        item.setItemMeta(meta);
        return item;
    }

    private void applyModel(ConfigurationSection section, ItemMeta meta) {
        try {
            if (section.isInt("custom-model-data")) {
                meta.setCustomModelData(section.getInt("custom-model-data"));
            } else if (section.contains("custom-model-data")) {
                List<String> strings = section.isList("custom-model-data")
                        ? section.getStringList("custom-model-data")
                        : List.of(section.getString("custom-model-data", ""));
                var component = meta.getCustomModelDataComponent();
                component.setStrings(strings);
                meta.setCustomModelDataComponent(component);
            }
            String model = section.getString("item-model");
            if (model != null) {
                NamespacedKey key = NamespacedKey.fromString(model.toLowerCase(Locale.ROOT));
                if (key != null) meta.setItemModel(key);
                else report("Invalid item-model '" + model + "' at " + section.getCurrentPath() + ".");
            }
        } catch (LinkageError error) {
            report("custom-model-data texts and item-model need Minecraft 1.21.4 or newer.");
        }
    }

    /** Finds a material by name and reports a misspelled one instead of silently showing stone. */
    protected Material material(String name, Material fallback) {
        if (name == null || name.isBlank()) return fallback;
        Material material = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
        if (material != null && material.isItem()) return material;
        report("Unknown material '" + name + "' in a gui file, using " + fallback + ".");
        return fallback;
    }

    /** Lore of an item on display: its own lines, followed by the menu's template. */
    protected ItemStack withLore(ItemStack original, List<String> template, String... replacements) {
        ItemStack display = original.clone();
        ItemMeta meta = display.getItemMeta();
        if (meta == null) return display;

        List<Component> own = meta.lore();
        List<Component> lines = own == null ? new ArrayList<>() : new ArrayList<>(own);
        lines.addAll(lore(template, replacements));
        meta.lore(lines);
        display.setItemMeta(meta);
        return display;
    }

    /** Fills in a lore template. A line whose placeholder has no value (null) is left out. */
    protected List<Component> lore(List<String> template, String... replacements) {
        List<Component> lines = new ArrayList<>();
        for (String line : template) {
            String filled = fill(line, replacements);
            if (filled != null) lines.add(text(filled));
        }
        return lines;
    }

    /** Every value a listing can show. Works in all menus that display listings. */
    protected String[] listingPlaceholders(AuctionItem auction) {
        String currency = auction.getCurrency();
        boolean hasBid = auction.isBidAuction() && auction.getHighestBid() > 0;
        return new String[]{
                "{id}", String.valueOf(auction.getId()),
                "{item}", itemLabel(auction.getItemStack()),
                "{amount}", String.valueOf(auction.getItemStack().getAmount()),
                "{seller}", escapeMiniMessage(auction.getSellerName()),
                "{price}", plugin.getEconomyManager().format(auction.getPrice(), currency),
                "{time}", TimeUtil.formatDuration(auction.getRemainingTime()),
                "{current_bid}", !auction.isBidAuction() ? null : hasBid
                        ? plugin.getEconomyManager().format(auction.getHighestBid(), currency)
                        : plugin.getLangManager().getRaw("bid.no-bids-yet"),
                "{bidder}", !auction.isBidAuction() ? null : auction.getHighestBidderName() == null
                        ? "-" : escapeMiniMessage(auction.getHighestBidderName()),
                "{type}", plugin.getLangManager().getRaw(auction.isBidAuction() ? "listing.type-bid" : "listing.type-bin"),
                "{avg_price}", averagePrice(auction),
                "{avg_window}", String.valueOf(plugin.getConfigManager().getAveragePriceWindowDays()),
                "{tax}", Numbers.percent(auction.getTaxRate()),
                "{receive}", auction.isBidAuction()
                        ? null : plugin.getEconomyManager().format(plugin.getEconomyManager()
                                .sellerShare(auction.getPrice(), auction.getTaxRate(), currency), currency),
                "{relist}", auction.isAutoRelist()
                        ? auction.getRelistCount() + "/" + auction.getMaxRelists() : null,
                "{count}", String.valueOf(auction.isBundle() ? auction.getBundleItems().size() : 1)
        };
    }

    /** What this stack usually sells for, or null (which hides the line) when that is not known. */
    private String averagePrice(AuctionItem auction) {
        String defaultCurrency = plugin.getEconomyManager().getDefaultProvider().getCurrencyName();
        if (auction.isBundle() || !defaultCurrency.equalsIgnoreCase(auction.getCurrency())) return null;
        ItemStack item = auction.getItemStack();
        double average = plugin.getAuctionManager().getAveragePrice(item.getType().name()) * item.getAmount();
        return average > 0 ? plugin.getEconomyManager().format(average) : null;
    }

    /** Extra lines for listings that relist themselves or hold several items. Empty in the language file = hidden. */
    protected List<String> listingExtras(AuctionItem auction) {
        List<String> extras = new ArrayList<>();
        if (auction.isAutoRelist()) extras.add(plugin.getLangManager().getRaw("listing.auto-relist"));
        if (auction.isBundle()) extras.add(plugin.getLangManager().getRaw("listing.bundle"));
        extras.removeIf(String::isEmpty);
        return extras;
    }

    /** The listings as menu items. Each is made when it is shown: a page has room for a few of thousands. */
    protected static List<ItemStack> displays(List<AuctionItem> auctions, Function<AuctionItem, ItemStack> display) {
        return new AbstractList<>() {
            @Override
            public ItemStack get(int index) {
                return display.apply(auctions.get(index));
            }

            @Override
            public int size() {
                return auctions.size();
            }
        };
    }

    protected ItemStack listingDisplay(AuctionItem auction, List<String> template) {
        List<String> lines = new ArrayList<>(template);
        // The extra facts belong to the other facts, above the empty line and the click hints
        int hints = lines.lastIndexOf("");
        lines.addAll(hints > 0 ? hints : lines.size(), listingExtras(auction));
        return withLore(auction.getItemStack(), lines, listingPlaceholders(auction));
    }

    /** Right click on a listing: the contents of a bundle, or the details of a single item. */
    protected void openPreview(AuctionItem auction, Runnable back) {
        if (auction.isBundle()) new BundlePreviewGui(plugin, viewer, auction, back).open();
        else new PreviewGui(plugin, viewer, auction.getItemStack(), back).open();
    }

    /** Left click on a listing: one's own is managed, everybody else's is bought or bid on. */
    protected void openListing(AuctionItem auction) {
        if (auction.getSellerUuid().equals(viewer.getUniqueId())) {
            new AuctionEditGui(plugin, viewer, auction, this::open).open();
        } else if (auction.isBidAuction()) {
            new BidGui(plugin, viewer, auction, this::open).open();
        } else {
            new ConfirmGui(plugin, viewer, auction, this::open).open();
        }
    }

    protected void message(String key, String... replacements) {
        viewer.sendMessage(plugin.getLangManager().prefixed(key, replacements));
    }

    protected static String fill(String template, String... replacements) {
        String result = template;
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            if (!result.contains(replacements[i])) continue;
            if (replacements[i + 1] == null) return null;
            result = result.replace(replacements[i], replacements[i + 1]);
        }
        return result;
    }

    protected void report(String problem) {
        if (REPORTED.add(problem)) plugin.getLogger().warning(problem);
    }

    /** Forgets the reported mistakes; called on reload so a still broken file is reported again. */
    public static void clearReports() {
        REPORTED.clear();
    }

    /**
     * Fills empty slots with a decorative glass pane. Buttons and items are never covered,
     * even when the "slots" list names their slot.
     */
    protected void applyFiller(FileConfiguration cfg) {
        if (cfg == null) return;
        placeOwnButtons(cfg.getConfigurationSection("buttons"));

        ConfigurationSection filler = cfg.getConfigurationSection("filler");
        if (filler == null || !filler.getBoolean("enabled", false)) return;

        // Theme glass is the default, but each GUI can opt out and force its
        // own configured material with filler.use-theme: false.
        ItemStack pane;
        if (filler.getBoolean("use-theme", true)) {
            pane = createThemedFiller();
        } else {
            pane = new ItemStack(material(filler.getString("material"), Material.BLACK_STAINED_GLASS_PANE));
        }
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            nameFiller(meta, filler.getString("name", " "));
            pane.setItemMeta(meta);
        }

        if (filler.contains("slots")) {
            for (int slot : filler.getIntegerList("slots")) {
                if (slot >= 0 && slot < inventory.getSize() && inventory.getItem(slot) == null) {
                    inventory.setItem(slot, pane);
                }
            }
        } else {
            for (int i = 0; i < inventory.getSize(); i++) {
                if (inventory.getItem(i) == null) {
                    inventory.setItem(i, pane);
                }
            }
        }
    }

    /** Names a decorative pane. Without a name it shows nothing at all, not even an empty box. */
    protected static void nameFiller(ItemMeta meta, String name) {
        meta.displayName(text(name));
        meta.setHideTooltip(name.isBlank());
    }

    protected Player getViewer() {
        return viewer;
    }

    /**
     * Creates a filler glass pane using the player's active theme.
     */
    protected ItemStack createThemedFiller() {
        Material material = Material.BLACK_STAINED_GLASS_PANE;
        if (viewer != null && plugin.getThemeManager() != null) {
            material = plugin.getThemeManager().getFillerMaterial(viewer.getUniqueId());
        }
        ItemStack pane = new ItemStack(material);
        ItemMeta meta = pane.getItemMeta();
        if (meta != null) {
            nameFiller(meta, " ");
            pane.setItemMeta(meta);
        }
        return pane;
    }
}
