package net.nexuby.nexauctionhouse.gui;

import net.nexuby.nexauctionhouse.util.Tasks;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.ThemeManager;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Theme picker, laid out by gui/theme-select.yml. The themes themselves are files in themes/. */
public class ThemeSelectGui extends AbstractGui {

    private final Runnable backAction;
    private final Map<Integer, String> themeSlots = new HashMap<>();
    private int backSlot = -1;

    public ThemeSelectGui(NexAuctionHouse plugin, Player viewer, Runnable backAction) {
        super(plugin, viewer);
        this.backAction = backAction;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = guiConfig("theme-select");
        if (cfg == null) return;

        ThemeManager themes = plugin.getThemeManager();
        String currentTheme = themes.getPlayerTheme(viewer.getUniqueId());
        inventory = createInventory(cfg, "theme-select", 54);
        themeSlots.clear();

        List<Integer> slots = cfg.getIntegerList("theme-slots");
        int index = 0;
        for (String themeId : themes.getThemeIds()) {
            if (index >= slots.size()) {
                report("gui/theme-select.yml has fewer theme-slots than there are themes; some themes are not shown.");
                break;
            }
            int slot = slots.get(index++);
            boolean selected = themeId.equalsIgnoreCase(currentTheme);
            place(slot, themeIcon(cfg.getConfigurationSection(selected ? "selected-theme" : "theme"), themeId));
            themeSlots.put(slot, themeId);
        }

        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        placeButton(buttons, "header", "{theme}", themes.getThemeName(currentTheme));
        backSlot = placeButton(buttons, "back");
        applyFiller(cfg);
    }

    private ItemStack themeIcon(ConfigurationSection template, String themeId) {
        ThemeManager themes = plugin.getThemeManager();
        String description = themes.getThemeDescription(themeId);
        ItemStack styled = createButton(template,
                "{theme}", themes.getThemeName(themeId),
                "{description}", description.isEmpty() ? null : description);

        // The look comes from the template, the material from the theme itself
        ItemStack icon = new ItemStack(themes.getThemeIcon(themeId));
        ItemMeta look = styled.getItemMeta();
        ItemMeta meta = icon.getItemMeta();
        if (look == null || meta == null) return styled;
        meta.displayName(look.displayName());
        meta.lore(look.lore());
        if (look.hasEnchantmentGlintOverride()) meta.setEnchantmentGlintOverride(look.getEnchantmentGlintOverride());
        icon.setItemMeta(meta);
        return icon;
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        if (slot == backSlot) {
            if (backAction != null) backAction.run();
            else viewer.closeInventory();
            return;
        }

        String theme = themeSlots.get(slot);
        ThemeManager themes = plugin.getThemeManager();
        if (theme == null || theme.equalsIgnoreCase(themes.getPlayerTheme(viewer.getUniqueId()))) return;

        // Used at once by the menu below, written to the database in the background
        themes.setPlayerTheme(viewer.getUniqueId(), theme);
        Tasks.async(plugin, () -> themes.savePlayerTheme(viewer.getUniqueId(), theme));

        if (plugin.getNotificationManager().hasSoundEnabled(viewer.getUniqueId())) {
            viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);
        }
        message("theme.selected", "{theme}", themes.getThemeName(theme));
        open();
    }
}
