package net.nexuby.nexauctionhouse.gui;

import me.clip.placeholderapi.PlaceholderAPI;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.util.MiniText;
import net.nexuby.nexauctionhouse.util.Sounds;
import net.nexuby.nexauctionhouse.util.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a button does when its "actions" in the gui file say so, for example
 * "[player] warp shop" or "[menu] favorites".
 */
final class ButtonActions {

    private static final Pattern ACTION = Pattern.compile("\\[([a-zA-Z]+)]\\s*(.*)");

    /** The menus "[menu] name" can open; the names are those of the gui files. */
    private static final Map<String, BiFunction<NexAuctionHouse, Player, AbstractGui>> MENUS = Map.ofEntries(
            Map.entry("main-menu", MainMenu::new),
            Map.entry("categories", CategoryMenu::new),
            Map.entry("my-auctions", MyAuctionsGui::new),
            Map.entry("favorites", FavoritesGui::new),
            Map.entry("history", HistoryGui::new),
            Map.entry("expired", ExpiredGui::new),
            Map.entry("notifications", (plugin, player) ->
                    new NotificationSettingsGui(plugin, player, () -> new MainMenu(plugin, player).open())),
            Map.entry("theme-select", (plugin, player) ->
                    new ThemeSelectGui(plugin, player, () -> new MainMenu(plugin, player).open())),
            Map.entry("admin", AdminGui::new),
            Map.entry("admin-stats", AdminStatsGui::new),
            Map.entry("blacklist", BlacklistGui::new));

    private ButtonActions() {
    }

    /** Runs the actions in order. "[default]" is the button's normal function. */
    static void run(NexAuctionHouse plugin, AbstractGui gui, List<String> actions, Runnable normal) {
        Player player = gui.getViewer();
        for (String line : actions) {
            Matcher matcher = ACTION.matcher(line.trim());
            if (!matcher.matches()) {
                gui.report("'" + line + "' in the actions of a button does not start with an action such as [player].");
                continue;
            }
            String value = fill(player, matcher.group(2).trim());
            switch (matcher.group(1).toLowerCase(Locale.ROOT)) {
                case "default" -> normal.run();
                case "console" -> Tasks.global(plugin, () ->
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), withoutSlash(value)));
                case "player" -> player.performCommand(withoutSlash(value));
                case "message" -> player.sendMessage(MiniText.parse(value));
                case "sound" -> playSound(gui, player, value);
                case "menu" -> openMenu(plugin, gui, player, value);
                case "refresh" -> {
                    if (gui instanceof PaginatedGui list) list.refresh();
                    else gui.open();
                }
                case "close" -> player.closeInventory();
                default -> gui.report("Unknown action [" + matcher.group(1) + "] on a button.");
            }
        }
    }

    private static String fill(Player player, String text) {
        String filled = text.replace("{player}", player.getName());
        return Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")
                ? PlaceholderAPI.setPlaceholders(player, filled) : filled;
    }

    private static String withoutSlash(String command) {
        return command.startsWith("/") ? command.substring(1) : command;
    }

    /** "name", "name volume" or "name volume pitch". */
    private static void playSound(AbstractGui gui, Player player, String value) {
        String[] parts = value.split("\\s+");
        try {
            float volume = parts.length > 1 ? Float.parseFloat(parts[1]) : 1;
            float pitch = parts.length > 2 ? Float.parseFloat(parts[2]) : 1;
            Sounds.find(parts[0]).ifPresentOrElse(
                    sound -> player.playSound(player.getLocation(), sound, volume, pitch),
                    () -> gui.report("Unknown sound '" + parts[0] + "' in the actions of a button."));
        } catch (NumberFormatException exception) {
            gui.report("'" + value + "' is not a sound, use [sound] name volume pitch.");
        }
    }

    private static void openMenu(NexAuctionHouse plugin, AbstractGui gui, Player player, String name) {
        var menu = MENUS.get(name.toLowerCase(Locale.ROOT));
        if (menu == null) {
            gui.report("[menu] " + name + " does not exist. Available: "
                    + String.join(", ", MENUS.keySet().stream().sorted().toList()));
            return;
        }
        boolean forStaff = List.of("admin", "admin-stats", "blacklist").contains(name.toLowerCase(Locale.ROOT));
        if (forStaff && !player.hasPermission("nexauctions.admin")) {
            player.sendMessage(plugin.getLangManager().prefixed("general.no-permission"));
            return;
        }
        menu.apply(plugin, player).open();
    }
}
