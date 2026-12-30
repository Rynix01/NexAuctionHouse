package net.nexuby.nexauctionhouse.config;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class GuiConfig {

    /** Every menu of the plugin. Each has a file in gui/, and a Turkish one in gui/tr/ of the jar. */
    public static final List<String> MENUS = List.of(
            "main-menu", "my-auctions", "auction-edit", "confirm", "sell-confirm", "expired", "categories",
            "bid", "bulk-sell", "bundle-create", "bundle-preview", "favorites", "history", "notifications",
            "theme-select", "preview", "admin", "admin-stats", "blacklist");

    private final NexAuctionHouse plugin;
    private final Map<String, FileConfiguration> guiConfigs = new HashMap<>();

    public GuiConfig(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    public void load() {
        guiConfigs.clear();

        File guiFolder = new File(plugin.getDataFolder(), "gui");
        if (!guiFolder.exists()) {
            guiFolder.mkdirs();
        }

        // Save default GUI configs
        for (String menu : MENUS) {
            saveDefault(menu);
        }

        // Load all GUI configs from the folder
        File[] files = guiFolder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                String name = file.getName().replace(".yml", "");
                FileConfiguration config = read(name, file);
                if (config != null) guiConfigs.put(name, config);
            }
        }

        plugin.getLogger().info("Loaded " + guiConfigs.size() + " GUI configurations.");
    }

    /**
     * Reads one menu. A file with a YAML mistake used to load as an empty menu; now the menu
     * keeps working with the bundled layout and the console names the file and the line.
     */
    private FileConfiguration read(String name, File file) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.load(file);
            return config;
        } catch (IOException | InvalidConfigurationException exception) {
            plugin.getLogger().severe("gui/" + file.getName() + " could not be read, the bundled menu is used until it is fixed: "
                    + exception.getMessage());
        }
        try (InputStream stream = bundled(name)) {
            return stream == null ? null
                    : YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (IOException exception) {
            return null;
        }
    }

    /** The menu in the configured language, or the English one. */
    private InputStream bundled(String name) {
        InputStream translated = plugin.getResource("gui/" + plugin.getConfigManager().getDefaultLanguage() + "/" + name + ".yml");
        return translated != null ? translated : plugin.getResource("gui/" + name + ".yml");
    }

    private void saveDefault(String name) {
        File file = new File(plugin.getDataFolder(), "gui/" + name + ".yml");
        if (file.exists()) return;
        try (InputStream stream = bundled(name)) {
            if (stream != null) Files.copy(stream, file.toPath());
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not create gui/" + name + ".yml: " + exception.getMessage());
        }
    }

    /**
     * Gets a specific GUI config by name (without .yml extension).
     */
    public FileConfiguration getGui(String name) {
        return guiConfigs.get(name);
    }

    public String getTitle(String guiName) {
        FileConfiguration cfg = guiConfigs.get(guiName);
        if (cfg == null) return guiName;
        return cfg.getString("title", guiName);
    }

    public int getSize(String guiName) {
        FileConfiguration cfg = guiConfigs.get(guiName);
        if (cfg == null) return 54;
        return cfg.getInt("size", 54);
    }
}
