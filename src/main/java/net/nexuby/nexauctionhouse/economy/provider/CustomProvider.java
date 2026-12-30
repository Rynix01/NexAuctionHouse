package net.nexuby.nexauctionhouse.economy.provider;

import me.clip.placeholderapi.PlaceholderAPI;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.economy.AmountRules;
import net.nexuby.nexauctionhouse.economy.EconomyProvider;
import net.nexuby.nexauctionhouse.util.AmountParser;
import net.nexuby.nexauctionhouse.util.Numbers;
import net.nexuby.nexauctionhouse.util.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;

import java.math.BigDecimal;

/**
 * Any currency of any plugin that shows the balance in a placeholder and has commands to give
 * and take it. Set up in config.yml with "type: custom"; there can be as many as needed.
 */
public class CustomProvider implements EconomyProvider {

    private final NexAuctionHouse plugin;
    private final String id;
    private final String displayName;
    private final String currencyName;
    private final String balancePlaceholder;
    private final String giveCommand;
    private final String takeCommand;
    private final boolean decimals;
    private final boolean worksOffline;
    private boolean reported;

    public CustomProvider(NexAuctionHouse plugin, String id, String displayName, String currencyName,
                          ConfigurationSection section) {
        this.plugin = plugin;
        this.id = id;
        this.displayName = displayName;
        this.currencyName = currencyName;
        this.balancePlaceholder = section.getString("balance-placeholder", "");
        this.giveCommand = section.getString("give-command", "");
        this.takeCommand = section.getString("take-command", "");
        this.decimals = section.getBoolean("decimals", false);
        this.worksOffline = section.getBoolean("works-offline", false);
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String getCurrencyName() {
        return currencyName;
    }

    @Override
    public boolean isAvailable() {
        if (!Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            plugin.getLogger().warning("The currency '" + id + "' reads balances from a placeholder and needs PlaceholderAPI.");
            return false;
        }
        for (String command : new String[]{giveCommand, takeCommand}) {
            if (!command.contains("{player}") || !command.contains("{amount}")) {
                plugin.getLogger().warning("The currency '" + id + "' needs a give-command and a take-command"
                        + " that contain {player} and {amount}.");
                return false;
            }
        }
        if (balancePlaceholder.isBlank()) {
            plugin.getLogger().warning("The currency '" + id + "' needs a balance-placeholder.");
            return false;
        }
        return true;
    }

    @Override
    public boolean supportsAmount(double amount) {
        return decimals ? AmountRules.isNonNegativeFinite(amount) : AmountRules.isWholeNumber(amount, Long.MAX_VALUE);
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        if (player == null || !worksOffline && !player.isOnline()) return 0;
        String text = PlaceholderAPI.setPlaceholders(player, balancePlaceholder).trim();
        Double balance = readBalance(text);
        if (balance != null) return balance;
        if (!reported) {
            reported = true;
            plugin.getLogger().warning("The balance of the currency '" + id + "' is not a number: " + balancePlaceholder
                    + " returned '" + text + "'.");
        }
        return 0;
    }

    /**
     * A plain number is read as it is: in "123.456" the dot is a decimal point, and taking it
     * for a thousands separator would let the player spend a thousand times what they have.
     */
    static Double readBalance(String text) {
        try {
            double value = Double.parseDouble(text);
            return AmountRules.isNonNegativeFinite(value) ? value : null;
        } catch (NumberFormatException exception) {
            var parsed = AmountParser.parse(text);
            return parsed.isPresent() ? parsed.getAsDouble() : null;
        }
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        return getBalance(player) >= amount;
    }

    @Override
    public boolean withdraw(OfflinePlayer player, double amount) {
        return has(player, amount) && run(takeCommand, player, amount);
    }

    @Override
    public boolean deposit(OfflinePlayer player, double amount) {
        return player != null && (worksOffline || player.isOnline()) && run(giveCommand, player, amount);
    }

    private boolean run(String command, OfflinePlayer player, double amount) {
        if (player.getName() == null) return false;
        String line = (command.startsWith("/") ? command.substring(1) : command)
                .replace("{player}", player.getName())
                .replace("{uuid}", player.getUniqueId().toString())
                .replace("{amount}", BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString());
        if (Tasks.usesRegions()) {
            // Commands of the console have a thread of their own there, so the result comes too late
            Tasks.global(plugin, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line));
            return true;
        }
        return Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line);
    }

    @Override
    public String format(double amount) {
        return Numbers.format(amount) + " " + displayName;
    }
}
