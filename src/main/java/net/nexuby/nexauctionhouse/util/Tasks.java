package net.nexuby.nexauctionhouse.util;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.concurrent.TimeUnit;

/**
 * Runs work on the right thread, on Paper and on Folia.
 *
 * Paper has one thread for the whole server. Folia has one for every busy area of the world:
 * a player's inventory and menus may only be touched by the thread of the area the player is
 * in, so work for a player always goes through {@link #onPlayer}.
 */
public final class Tasks {

    private static final boolean FOLIA = isFolia();

    /** A repeating task that can be stopped. */
    @FunctionalInterface
    public interface Handle {
        void cancel();
    }

    private Tasks() {
    }

    private static boolean isFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException exception) {
            return false;
        }
    }

    public static boolean usesRegions() {
        return FOLIA;
    }

    /** Work that belongs to no player or place, such as checking for expired listings. */
    public static void global(Plugin plugin, Runnable work) {
        if (FOLIA) Bukkit.getGlobalRegionScheduler().execute(plugin, work);
        else Bukkit.getScheduler().runTask(plugin, work);
    }

    public static void globalLater(Plugin plugin, Runnable work, long ticks) {
        if (FOLIA) Bukkit.getGlobalRegionScheduler().runDelayed(plugin, task -> work.run(), Math.max(1, ticks));
        else Bukkit.getScheduler().runTaskLater(plugin, work, ticks);
    }

    public static Handle globalTimer(Plugin plugin, Runnable work, long delay, long period) {
        if (FOLIA) {
            ScheduledTask task = Bukkit.getGlobalRegionScheduler()
                    .runAtFixedRate(plugin, ignored -> work.run(), Math.max(1, delay), Math.max(1, period));
            return task::cancel;
        }
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, work, delay, period);
        return task::cancel;
    }

    /** Slow work such as the database or the network. */
    public static void async(Plugin plugin, Runnable work) {
        if (FOLIA) Bukkit.getAsyncScheduler().runNow(plugin, task -> work.run());
        else Bukkit.getScheduler().runTaskAsynchronously(plugin, work);
    }

    public static void asyncLater(Plugin plugin, Runnable work, long ticks) {
        if (FOLIA) Bukkit.getAsyncScheduler().runDelayed(plugin, task -> work.run(), ticks * 50, TimeUnit.MILLISECONDS);
        else Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, work, ticks);
    }

    public static Handle asyncTimer(Plugin plugin, Runnable work, long delay, long period) {
        if (FOLIA) {
            ScheduledTask task = Bukkit.getAsyncScheduler()
                    .runAtFixedRate(plugin, ignored -> work.run(), delay * 50, period * 50, TimeUnit.MILLISECONDS);
            return task::cancel;
        }
        BukkitTask task = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, work, delay, period);
        return task::cancel;
    }

    /** Runs the work where the player may be changed, or the other work when the player has left. */
    public static void onPlayer(Plugin plugin, Player player, Runnable work, Runnable gone) {
        onPlayerLater(plugin, player, work, gone, 1);
    }

    public static void onPlayer(Plugin plugin, Player player, Runnable work) {
        onPlayer(plugin, player, work, () -> { });
    }

    public static void onPlayerLater(Plugin plugin, Player player, Runnable work, Runnable gone, long ticks) {
        Runnable checked = () -> {
            if (player.isOnline()) work.run();
            else gone.run();
        };
        if (!FOLIA) {
            if (ticks <= 1) Bukkit.getScheduler().runTask(plugin, checked);
            else Bukkit.getScheduler().runTaskLater(plugin, checked, ticks);
        } else if (player.getScheduler().runDelayed(plugin, task -> checked.run(), gone, Math.max(1, ticks)) == null) {
            gone.run();
        }
    }

    /** Like onPlayer, but at once when this thread may already change the player. */
    public static void nowOnPlayer(Plugin plugin, Player player, Runnable work, Runnable gone) {
        if (!ownsPlayer(player)) onPlayer(plugin, player, work, gone);
        else if (player.isOnline()) work.run();
        else gone.run();
    }

    /**
     * Writes the player's inventory and experience to disk now. The server does that only every
     * few minutes, but a listing is in the database at once: after a crash in between, a sold
     * item would be back with the seller and still for sale.
     */
    public static void save(Player player) {
        if (!ownsPlayer(player) || !player.isOnline()) return; // leaving saves as well
        try {
            player.saveData();
        } catch (RuntimeException exception) {
            Bukkit.getLogger().fine("Could not save " + player.getName() + ": " + exception);
        }
    }

    public static boolean ownsPlayer(Player player) {
        return FOLIA ? Bukkit.isOwnedByCurrentRegion(player) : Bukkit.isPrimaryThread();
    }
}
