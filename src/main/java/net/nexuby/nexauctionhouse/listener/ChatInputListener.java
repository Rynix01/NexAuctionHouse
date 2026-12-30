package net.nexuby.nexauctionhouse.listener;

import net.nexuby.nexauctionhouse.NexAuctionHouse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Captures chat input from players who are currently in an input mode
 * (e.g. typing a new price for an auction).
 */
public class ChatInputListener implements Listener {

    private static final Map<UUID, Consumer<String>> pendingInputs = new ConcurrentHashMap<>();

    public ChatInputListener(NexAuctionHouse plugin) {
        // No-op, just needs the plugin reference for registration
    }

    /**
     * Asks the player a question and waits for the answer in chat. The answer is handled on
     * the main thread and is null when the player cancelled. A question nobody answers ends
     * by itself; it used to wait forever and swallow the player's next normal message.
     */
    public static void ask(NexAuctionHouse plugin, Player player, String questionKey,
                           Consumer<String> answer, String... replacements) {
        String cancelWord = plugin.getLangManager().getRaw("input.cancel-word");
        player.closeInventory();
        player.sendMessage(plugin.getLangManager().prefixed(questionKey, replacements));
        player.sendMessage(plugin.getLangManager().prefixed("auction.type-cancel", "{cancel}", cancelWord));

        Consumer<String> pending = input -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            String text = input.trim();
            boolean cancelled = text.equalsIgnoreCase("cancel") || text.equalsIgnoreCase(cancelWord);
            answer.accept(cancelled ? null : text);
        });
        pendingInputs.put(player.getUniqueId(), pending);

        long timeout = plugin.getConfigManager().getChatInputTimeoutSeconds();
        if (timeout <= 0) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pendingInputs.remove(player.getUniqueId(), pending) && player.isOnline()) {
                player.sendMessage(plugin.getLangManager().prefixed("input.timed-out"));
            }
        }, timeout * 20L);
    }

    /**
     * Registers a callback for the next chat message from a player.
     * The callback receives the raw message string on the chat thread.
     */
    public static void awaitInput(Player player, Consumer<String> callback) {
        pendingInputs.put(player.getUniqueId(), callback);
    }

    /**
     * Checks if a player is currently awaiting chat input.
     */
    public static boolean isAwaitingInput(UUID uuid) {
        return pendingInputs.containsKey(uuid);
    }

    /**
     * Cancels any pending input for a player.
     */
    public static void cancelInput(UUID uuid) {
        pendingInputs.remove(uuid);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Consumer<String> callback = pendingInputs.remove(uuid);

        if (callback != null) {
            event.setCancelled(true);
            callback.accept(event.getMessage());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pendingInputs.remove(event.getPlayer().getUniqueId());
    }
}
