package net.nexuby.nexauctionhouse.economy;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.util.Numbers;
import net.nexuby.nexauctionhouse.economy.provider.*;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.*;

/**
 * Multi-economy registry that manages multiple economy providers simultaneously.
 * Providers are loaded from config and any available ones are registered.
 */
public class EconomyManager {

    private final NexAuctionHouse plugin;

    // Registered providers keyed by their currency name (e.g. "money", "points", "tokens")
    private final Map<String, EconomyProvider> providersByCurrency = new LinkedHashMap<>();

    // Also keyed by provider id (e.g. "vault", "playerpoints", "tokenmanager")
    private final Map<String, EconomyProvider> providersById = new LinkedHashMap<>();

    // How prices are written, per currency (economy.providers.<id>.format), e.g. "{amount} coins"
    private final Map<String, String> formats = new HashMap<>();

    // The default provider (first enabled one)
    private EconomyProvider defaultProvider;

    public EconomyManager(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    /**
     * Sets up all economy providers defined in config.
     * Returns true if at least one provider was successfully loaded.
     */
    public boolean setup() {
        providersByCurrency.clear();
        providersById.clear();
        formats.clear();
        defaultProvider = null;

        FileConfiguration config = plugin.getConfigManager().getConfig();
        ConfigurationSection economySection = config.getConfigurationSection("economy.providers");

        if (economySection == null) {
            // Fallback: try to load Vault with default settings
            VaultProvider vault = new VaultProvider("Money", "money");
            if (vault.isAvailable()) {
                registerProvider(vault);
                return true;
            }
            return false;
        }

        for (String key : economySection.getKeys(false)) {
            ConfigurationSection providerSection = economySection.getConfigurationSection(key);
            if (providerSection == null) continue;

            boolean enabled = providerSection.getBoolean("enabled", false);
            if (!enabled) continue;

            String displayName = providerSection.getString("display-name", key);
            String currencyName = providerSection.getString("currency-name", key).toLowerCase(Locale.ROOT);
            String pluginCurrency = providerSection.getString("plugin-currency", "");

            // The name of the section says which plugin it is, unless it has a "type" of its own
            String type = providerSection.getString("type", key).toLowerCase(Locale.ROOT);
            EconomyProvider provider = switch (type) {
                case "experience" -> new ExperienceProvider(plugin, displayName, currencyName);
                case "custom" -> new CustomProvider(plugin, key, displayName, currencyName, providerSection);
                default -> createProvider(type, displayName, currencyName, pluginCurrency);
            };
            if (provider == null) {
                plugin.getLogger().warning("Unknown economy provider type: " + type);
                continue;
            }

            if (provider.isAvailable()) {
                registerProvider(provider);
                String format = providerSection.getString("format", "");
                if (format.contains("{amount}")) formats.put(currencyName, format);
                plugin.getLogger().info("Economy provider registered: " + provider.getDisplayName()
                        + " (currency: " + provider.getCurrencyName() + ")");
            } else {
                plugin.getLogger().warning("Economy provider '" + key + "' is enabled but the plugin is not available.");
            }
        }

        return defaultProvider != null;
    }

    /** Applies changed economy settings. If they name no working economy, the old ones stay. */
    public void reload() {
        Map<String, EconomyProvider> currencies = new LinkedHashMap<>(providersByCurrency);
        Map<String, EconomyProvider> ids = new LinkedHashMap<>(providersById);
        Map<String, String> oldFormats = new HashMap<>(formats);
        EconomyProvider oldDefault = defaultProvider;
        if (setup()) return;

        providersByCurrency.putAll(currencies);
        providersById.putAll(ids);
        formats.putAll(oldFormats);
        defaultProvider = oldDefault;
        plugin.getLogger().warning("No economy in config.yml is available, the previous one stays in use.");
    }

    private EconomyProvider createProvider(String type, String displayName, String currencyName, String pluginCurrency) {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "vault" -> new VaultProvider(displayName, currencyName);
            case "playerpoints" -> new PlayerPointsProvider(displayName, currencyName);
            case "tokenmanager" -> new TokenManagerProvider(displayName, currencyName);
            case "coinsengine" -> new CoinsEngineProvider(displayName, currencyName, pluginCurrency);
            case "gemseconomy" -> new GemsEconomyProvider(displayName, currencyName, pluginCurrency);
            case "ecobits" -> new EcoBitsProvider(displayName, currencyName, pluginCurrency);
            case "ultraeconomy" -> new UltraEconomyProvider(displayName, currencyName, pluginCurrency);
            default -> null;
        };
    }

    private void registerProvider(EconomyProvider provider) {
        providersByCurrency.put(provider.getCurrencyName(), provider);
        providersById.put(provider.getId(), provider);
        if (defaultProvider == null) {
            defaultProvider = provider;
        }
    }

    // -- Provider lookup --

    public EconomyProvider getProvider(String currency) {
        if (currency == null || currency.isEmpty()) {
            return defaultProvider;
        }
        EconomyProvider provider = providersByCurrency.get(currency.toLowerCase(Locale.ROOT));
        return provider != null ? provider : defaultProvider;
    }

    public EconomyProvider getProviderById(String id) {
        return providersById.get(id);
    }

    public EconomyProvider getDefaultProvider() {
        return defaultProvider;
    }

    public Collection<EconomyProvider> getProviders() {
        return Collections.unmodifiableCollection(providersById.values());
    }

    public List<String> getCurrencyNames() {
        return new ArrayList<>(providersByCurrency.keySet());
    }

    public boolean isValidCurrency(String currency) {
        return currency != null && providersByCurrency.containsKey(currency.toLowerCase(Locale.ROOT));
    }

    public boolean supportsAmount(double amount, String currency) {
        if (!isValidCurrency(currency)) return false;
        EconomyProvider provider = getProvider(currency);
        return provider != null && isValidAmount(amount) && provider.supportsAmount(amount);
    }

    /**
     * What the seller gets from a sale. Points and tokens have no fractions, so there the
     * share is rounded; before, 15 points with 10% tax could not be listed at all.
     */
    public double sellerShare(double gross, double taxRate, String currency) {
        double share = gross - gross * Math.clamp(taxRate, 0, 100) / 100.0;
        return supportsAmount(share, currency) ? share : Math.round(share);
    }

    /** The lowest amount the currency can express that is not below the given one. */
    public double roundUp(double amount, String currency) {
        return supportsAmount(amount, currency) ? amount : Math.ceil(amount);
    }

    // -- Convenience methods that use currency parameter --

    public double getBalance(OfflinePlayer player, String currency) {
        return getProvider(currency).getBalance(player);
    }

    public boolean has(OfflinePlayer player, double amount, String currency) {
        EconomyProvider provider = getProvider(currency);
        return provider != null && supportsAmount(amount, currency) && provider.has(player, amount);
    }

    public boolean withdraw(OfflinePlayer player, double amount, String currency) {
        EconomyProvider provider = getProvider(currency);
        return provider != null && supportsAmount(amount, currency) && provider.withdraw(player, amount);
    }

    public boolean deposit(OfflinePlayer player, double amount, String currency) {
        EconomyProvider provider = getProvider(currency);
        return provider != null && supportsAmount(amount, currency) && provider.deposit(player, amount);
    }

    public String format(double amount, String currency) {
        EconomyProvider provider = getProvider(currency);
        String format = formats.get(provider.getCurrencyName());
        return format == null
                ? provider.format(amount) : format.replace("{amount}", Numbers.money(amount));
    }

    // -- Legacy convenience methods using default provider --

    public double getBalance(OfflinePlayer player) {
        return defaultProvider.getBalance(player);
    }

    public boolean has(OfflinePlayer player, double amount) {
        return defaultProvider != null && supportsAmount(amount, defaultProvider.getCurrencyName())
                && defaultProvider.has(player, amount);
    }

    public boolean withdraw(OfflinePlayer player, double amount) {
        return defaultProvider != null && supportsAmount(amount, defaultProvider.getCurrencyName())
                && defaultProvider.withdraw(player, amount);
    }

    public boolean deposit(OfflinePlayer player, double amount) {
        return defaultProvider != null && supportsAmount(amount, defaultProvider.getCurrencyName())
                && defaultProvider.deposit(player, amount);
    }

    public String format(double amount) {
        return format(amount, defaultProvider.getCurrencyName());
    }

    private boolean isValidAmount(double amount) {
        return AmountRules.isNonNegativeFinite(amount);
    }
}
