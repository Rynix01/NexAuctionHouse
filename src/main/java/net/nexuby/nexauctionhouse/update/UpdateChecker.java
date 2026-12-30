package net.nexuby.nexauctionhouse.update;

import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.Component;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Asks SpigotMC now and then which version is published there, and tells the console and
 * players with nexauctions.update when it is newer than this one. Only the version number is
 * read; nothing is downloaded and nothing about the server is sent.
 */
public final class UpdateChecker implements Listener {

    public static final String PERMISSION = "nexauctions.update";
    public static final String DOWNLOAD_PAGE = "https://www.spigotmc.org/resources/137655/";
    private static final URI VERSION_ADDRESS = URI.create("https://api.spigotmc.org/legacy/update.php?resource=137655");
    private static final long TICKS_PER_HOUR = 72_000L;

    /** Where the published version comes from; replaced in tests. */
    @FunctionalInterface
    public interface Source {
        String latestVersion() throws Exception;
    }

    private final NexAuctionHouse plugin;
    private final Source source;
    private final String current;
    private volatile String available;
    private BukkitTask task;

    public UpdateChecker(NexAuctionHouse plugin) {
        this(plugin, null, null);
    }

    public UpdateChecker(NexAuctionHouse plugin, String current, Source source) {
        this.plugin = plugin;
        this.current = current != null ? current : plugin.getDescription().getVersion();
        this.source = source != null ? source : this::askSpigot;
    }

    /** Starts the checks, or restarts them with the settings after a reload. */
    public void start() {
        stop();
        if (!plugin.getConfigManager().isUpdateCheckEnabled()) {
            available = null;
            return;
        }
        long period = plugin.getConfigManager().getUpdateCheckHours() * TICKS_PER_HOUR;
        task = plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, this::check, 60L, period);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    /** The newer version published on SpigotMC, or null. */
    public String getAvailableVersion() {
        return available;
    }

    void check() {
        String answer;
        try {
            answer = source.latestVersion();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception exception) {
            // A server without internet access should not get a warning twice a day.
            plugin.getLogger().fine("Could not look for updates: " + exception);
            return;
        }

        Optional<PluginVersion> published = PluginVersion.parse(answer);
        Optional<PluginVersion> own = PluginVersion.parse(current);
        if (published.isEmpty() || own.isEmpty()) return;

        String latest = published.get().isNewerThan(own.get()) ? published.get().toString() : null;
        boolean news = latest != null && !latest.equals(available);
        available = latest;
        if (!news) return;

        plugin.getLogger().warning("NexAuctionHouse " + latest + " is available, you are running " + current
                + ". Download: " + DOWNLOAD_PAGE);
        if (!plugin.isEnabled()) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getServer().getOnlinePlayers().forEach(this::tell));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (available == null) return;
        Player player = event.getPlayer();
        // After the messages of the other plugins, so it is not scrolled away.
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) tell(player);
        }, 60L);
    }

    private void tell(Player player) {
        String latest = available;
        if (latest == null || !plugin.getConfigManager().isUpdateNoticeOnJoin() || !player.hasPermission(PERMISSION)) return;
        Component link = plugin.getLangManager().get("update.download")
                .clickEvent(ClickEvent.openUrl(DOWNLOAD_PAGE))
                .hoverEvent(HoverEvent.showText(Component.text(DOWNLOAD_PAGE)));
        player.sendMessage(plugin.getLangManager().prefixed("update.available",
                "{latest}", latest, "{current}", current).append(Component.space()).append(link));
    }

    private String askSpigot() throws Exception {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            HttpRequest request = HttpRequest.newBuilder(VERSION_ADDRESS)
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "NexAuctionHouse/" + current)
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
            return response.body();
        }
    }
}
