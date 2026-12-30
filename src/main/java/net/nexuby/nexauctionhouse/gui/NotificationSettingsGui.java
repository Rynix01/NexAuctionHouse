package net.nexuby.nexauctionhouse.gui;

import net.kyori.adventure.text.Component;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.manager.NotificationManager;
import net.nexuby.nexauctionhouse.model.NotificationSettings;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Player notification preferences, fully laid out through gui/notifications.yml. */
public class NotificationSettingsGui extends AbstractGui {

    private int saleSlot = -1;
    private int bidSlot = -1;
    private int soundSlot = -1;
    private int loginSlot = -1;
    private int favoriteSlot = -1;
    private int allSlot = -1;
    private int themeSlot = -1;
    private int backSlot = -1;

    // A second place to click for each setting: the dye that shows whether it is on
    private final Map<Integer, Integer> statusSlots = new HashMap<>();

    private final Runnable backAction;

    public NotificationSettingsGui(NexAuctionHouse plugin, Player viewer, Runnable backAction) {
        super(plugin, viewer);
        this.backAction = backAction;
    }

    @Override
    protected void build() {
        FileConfiguration cfg = plugin.getGuiConfig().getGui("notifications");
        if (cfg == null) {
            plugin.getLogger().warning("GUI config 'notifications' not found!");
            return;
        }

        inventory = createInventory(cfg, "notifications", 54);

        NotificationSettings settings = plugin.getNotificationManager().getSettings(viewer.getUniqueId());
        ConfigurationSection buttons = cfg.getConfigurationSection("buttons");
        if (buttons == null) {
            applyFiller(cfg);
            return;
        }

        statusSlots.clear();
        placeButton(buttons, "header");
        saleSlot = placeToggle(buttons, "sale", settings.isSaleNotifications());
        bidSlot = placeToggle(buttons, "bid", settings.isBidNotifications());
        soundSlot = placeToggle(buttons, "sound", settings.isSoundEffects());
        loginSlot = placeToggle(buttons, "login", settings.isLoginNotifications());
        favoriteSlot = placeToggle(buttons, "favorite", settings.isFavoriteNotifications());
        allSlot = placeToggle(buttons, "all", settings.areAllEnabled());

        themeSlot = placeButton(buttons, "theme", "{theme}", plugin.getThemeManager().getThemeName(
                plugin.getThemeManager().getPlayerTheme(viewer.getUniqueId())));
        backSlot = placeButton(buttons, "back");
        applyFiller(cfg);
    }

    private int placeToggle(ConfigurationSection buttons, String key, boolean enabled) {
        ConfigurationSection section = buttons.getConfigurationSection(key);
        if (section == null) return -1;
        int slot = section.getInt("slot", -1);
        ItemStack item = createButton(section, "{status}", plugin.getLangManager().getRaw(
                enabled ? "notifications.enabled" : "notifications.disabled"));
        String material = section.getString(enabled ? "enabled-material" : "disabled-material");
        if (material != null) item = item.withType(material(material, item.getType()));
        place(slot, item);

        int statusSlot = section.getInt("status-slot", -1);
        if (statusSlot >= 0) {
            place(statusSlot, item.withType(enabled ? Material.LIME_DYE : Material.GRAY_DYE));
            statusSlots.put(statusSlot, slot);
        }
        return slot;
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || !checkCooldown(viewer)) return;

        slot = statusSlots.getOrDefault(slot, slot);

        String toggleKey = null;
        if (slot == saleSlot) toggleKey = "sale";
        else if (slot == bidSlot) toggleKey = "bid";
        else if (slot == soundSlot) toggleKey = "sound";
        else if (slot == loginSlot) toggleKey = "login";
        else if (slot == favoriteSlot) toggleKey = "favorite";
        else if (slot == allSlot) toggleKey = "all";

        if (toggleKey != null) {
            NotificationManager manager = plugin.getNotificationManager();
            NotificationSettings settings = manager.getSettings(viewer.getUniqueId());
            boolean enabled = settings.toggle(toggleKey);
            manager.saveSettings(settings);

            if (manager.hasSoundEnabled(viewer.getUniqueId())) {
                viewer.playSound(viewer.getLocation(),
                        enabled ? org.bukkit.Sound.UI_BUTTON_CLICK : org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS,
                        0.5f, enabled ? 1.2f : 0.8f);
            }

            viewer.sendMessage(plugin.getLangManager().prefixedParsed("notifications.toggled",
                    "{setting}", plugin.getLangManager().getRaw("notifications." + toggleKey),
                    "{status}", plugin.getLangManager().getRaw(
                            enabled ? "notifications.enabled" : "notifications.disabled")));
            open();
            return;
        }

        if (slot == themeSlot) {
            new ThemeSelectGui(plugin, viewer, () ->
                    new NotificationSettingsGui(plugin, viewer, backAction).open()).open();
        } else if (slot == backSlot) {
            if (backAction != null) backAction.run();
            else viewer.closeInventory();
        }
    }
}
