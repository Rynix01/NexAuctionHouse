package net.nexuby.nexauctionhouse.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.util.MiniText;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class LangManager {

    private final NexAuctionHouse plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private FileConfiguration langConfig;
    private final Map<String, String> messageCache = new HashMap<>();

    public LangManager(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    public void load() {
        messageCache.clear();

        String language = plugin.getConfigManager().getDefaultLanguage();
        File langFolder = new File(plugin.getDataFolder(), "lang");

        if (!langFolder.exists()) {
            langFolder.mkdirs();
        }

        // Save default language files from resources
        saveDefaultLang("en");
        saveDefaultLang("tr");

        File langFile = new File(langFolder, language + ".yml");
        if (!langFile.exists()) {
            plugin.getLogger().warning("Language file '" + language + ".yml' not found, falling back to 'en.yml'");
            langFile = new File(langFolder, "en.yml");
        }

        langConfig = YamlConfiguration.loadConfiguration(langFile);

        // Seed missing keys from bundled files so upgrades do not display
        // "Missing message" merely because an older lang file is preserved.
        cacheStrings(loadBundledLanguage("en"));
        if (!language.equalsIgnoreCase("en")) {
            cacheStrings(loadBundledLanguage(language));
        }
        cacheStrings(langConfig); // User file wins over bundled defaults.

        plugin.getLogger().info("Loaded language: " + language + " (" + messageCache.size() + " messages)");
    }

    private void saveDefaultLang(String lang) {
        File langFile = new File(plugin.getDataFolder(), "lang/" + lang + ".yml");
        if (!langFile.exists()) {
            plugin.saveResource("lang/" + lang + ".yml", false);
        }
    }

    /**
     * Gets a raw message string from the language file.
     */
    public String getRaw(String key) {
        return messageCache.getOrDefault(key, "<red>Missing message: " + key);
    }

    /**
     * Gets a raw message string with placeholder replacements.
     */
    public String getRaw(String key, String... replacements) {
        String message = getRaw(key);
        for (int i = 0; i < replacements.length - 1; i += 2) {
            message = message.replace(replacements[i], replacements[i + 1]);
        }
        return message;
    }

    /**
     * Parses the message through MiniMessage and returns a Component.
     */
    public Component get(String key) {
        return parse(getRaw(key), TagResolver.empty());
    }

    /**
     * Parses the message through MiniMessage with placeholder replacements.
     */
    public Component get(String key, String... replacements) {
        String template = getRaw(key);
        TagResolver.Builder resolvers = TagResolver.builder();

        for (int i = 0; i < replacements.length - 1; i += 2) {
            String tagName = "nah" + (i / 2);
            template = template.replace(replacements[i], "<" + tagName + ">");
            String value = replacements[i + 1] == null ? "" : replacements[i + 1];
            // An item without a name of its own arrives as a translation tag (AuctionManager.getItemLabel)
            resolvers.resolver(MiniText.isTranslation(value)
                    ? Placeholder.parsed(tagName, value) : Placeholder.unparsed(tagName, value));
        }

        return parse(template, resolvers.build());
    }

    /** A mistake in a language file must not stop the action the message belongs to. */
    private Component parse(String template, TagResolver resolver) {
        try {
            return miniMessage.deserialize(MiniText.legacyToTags(template), resolver);
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("Message cannot be read as MiniMessage: " + template);
            return Component.text(template);
        }
    }

    /** Like prefixed, for values that come from the language file and carry their own colours. */
    public Component prefixedParsed(String key, String... replacements) {
        return getPrefix().append(parse(getRaw(key, replacements), TagResolver.empty()));
    }

    private FileConfiguration loadBundledLanguage(String language) {
        InputStream stream = plugin.getResource("lang/" + language + ".yml");
        if (stream == null) return new YamlConfiguration();
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (Exception exception) {
            plugin.getLogger().warning("Could not load bundled language defaults for " + language);
            return new YamlConfiguration();
        }
    }

    private void cacheStrings(FileConfiguration source) {
        for (String key : source.getKeys(true)) {
            if (source.isString(key)) messageCache.put(key, source.getString(key));
        }
    }

    /**
     * Gets the prefix component used in chat messages.
     */
    public Component getPrefix() {
        return get("prefix");
    }

    /**
     * Builds a prefixed message component.
     */
    public Component prefixed(String key, String... replacements) {
        return getPrefix().append(get(key, replacements));
    }
}
