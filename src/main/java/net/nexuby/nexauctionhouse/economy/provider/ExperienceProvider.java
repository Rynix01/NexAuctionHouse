package net.nexuby.nexauctionhouse.economy.provider;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.economy.AmountRules;
import net.nexuby.nexauctionhouse.economy.EconomyProvider;
import net.nexuby.nexauctionhouse.util.Numbers;
import net.nexuby.nexauctionhouse.util.Tasks;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Pays with the experience of the players, counted in points: 1,395 points are 30 levels.
 * Levels themselves would be unfair, because the first ones cost next to nothing.
 */
public class ExperienceProvider implements EconomyProvider {

    private final NexAuctionHouse plugin;
    private final String displayName;
    private final String currencyName;

    public ExperienceProvider(NexAuctionHouse plugin, String displayName, String currencyName) {
        this.plugin = plugin;
        this.displayName = displayName;
        this.currencyName = currencyName;
    }

    @Override
    public String getId() {
        return "experience";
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
        return true;
    }

    @Override
    public boolean supportsAmount(double amount) {
        return AmountRules.isWholeNumber(amount, Integer.MAX_VALUE);
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        Player online = player == null ? null : player.getPlayer();
        return online == null ? 0 : online.calculateTotalExperiencePoints();
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        return getBalance(player) >= amount;
    }

    @Override
    public boolean withdraw(OfflinePlayer player, double amount) {
        Player online = player == null ? null : player.getPlayer();
        if (online == null || !Tasks.ownsPlayer(online) || !has(online, amount)) return false;
        online.setExperienceLevelAndProgress(online.calculateTotalExperiencePoints() - (int) amount);
        return true;
    }

    /** Experience can only be given to a player who is here; everybody else gets it on joining. */
    @Override
    public boolean deposit(OfflinePlayer player, double amount) {
        Player online = player == null ? null : player.getPlayer();
        if (online == null) return false;
        Tasks.nowOnPlayer(plugin, online, () -> {
            long total = online.calculateTotalExperiencePoints() + (long) amount;
            online.setExperienceLevelAndProgress((int) Math.min(Integer.MAX_VALUE, total));
            Tasks.save(online);
        }, () -> plugin.getAuctionManager().getDao().insertPendingRevenue(online.getUniqueId(), online.getName(),
                amount, currencyName, 0, displayName, "-"));
        return true;
    }

    @Override
    public String format(double amount) {
        return Numbers.format(amount) + " " + displayName;
    }
}
