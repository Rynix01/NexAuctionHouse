package net.nexuby.nexauctionhouse.command;

import net.nexuby.nexauctionhouse.util.Tasks;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.config.LangManager;
import net.nexuby.nexauctionhouse.economy.EconomyManager;
import net.nexuby.nexauctionhouse.gui.AdminGui;
import net.nexuby.nexauctionhouse.gui.AdminStatsGui;
import net.nexuby.nexauctionhouse.gui.BlacklistGui;
import net.nexuby.nexauctionhouse.gui.BulkSellGui;
import net.nexuby.nexauctionhouse.gui.BundleCreateGui;
import net.nexuby.nexauctionhouse.gui.CategoryMenu;
import net.nexuby.nexauctionhouse.gui.ExpiredGui;
import net.nexuby.nexauctionhouse.gui.FavoritesGui;
import net.nexuby.nexauctionhouse.gui.HistoryGui;
import net.nexuby.nexauctionhouse.gui.LogsGui;
import net.nexuby.nexauctionhouse.gui.MainMenu;
import net.nexuby.nexauctionhouse.gui.NotificationSettingsGui;
import net.nexuby.nexauctionhouse.gui.SellConfirmGui;
import net.nexuby.nexauctionhouse.gui.ThemeSelectGui;
import net.nexuby.nexauctionhouse.listener.ChatInputListener;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.migration.AbstractMigrator;
import net.nexuby.nexauctionhouse.migration.MigrationManager;
import net.nexuby.nexauctionhouse.migration.MigrationReport;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.util.AmountParser;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.function.Consumer;

public class AuctionCommand implements CommandExecutor, TabCompleter {

    private final NexAuctionHouse plugin;

    public AuctionCommand(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {

        // No args -> open main menu
        if (args.length == 0) {
            Player player = requirePlayer(sender, "nexauctions.use", true);
            if (player == null) return true;
            if (plugin.getConfigManager().opensCategoriesFirst()) new CategoryMenu(plugin, player).open();
            else new MainMenu(plugin, player).open();
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "sell" -> handleSell(sender, args);
            case "sell-all" -> handleSellAll(sender, args);
            case "bundle" -> handleBundle(sender, args);
            case "search" -> handleSearch(sender, args);
            case "view" -> handleView(sender, args);
            case "favorites" -> openMenu(sender, player -> new FavoritesGui(plugin, player).open());
            case "history" -> handleHistory(sender, args);
            case "notifications" -> handleNotifications(sender, args);
            case "theme" -> handleTheme(sender, args);
            case "expired" -> openMenu(sender, player -> new ExpiredGui(plugin, player).open());
            case "admin" -> handleAdmin(sender, args);
            case "reload" -> handleReload(sender);
            case "help" -> handleHelp(sender, label);
            default -> send(sender, "general.invalid-usage");
        }
        return true;
    }

    private void send(CommandSender receiver, String key, String... replacements) {
        receiver.sendMessage(plugin.getLangManager().prefixed(key, replacements));
    }

    /**
     * Returns the player who may use the command, or null after telling the sender why not.
     * Every command that opens the auction house passes the world check here; it used to be
     * skipped by search, favorites, history and expired.
     */
    private @Nullable Player requirePlayer(CommandSender sender, String permission, boolean inAuctionWorld) {
        if (!(sender instanceof Player player)) {
            send(sender, "general.player-only");
            return null;
        }
        if (!player.hasPermission(permission)) {
            send(player, "general.no-permission");
            return null;
        }
        if (inAuctionWorld && !player.hasPermission("nexauctions.bypass.world")
                && plugin.getAuctionManager().isWorldDisabled(player)) {
            send(player, "blacklist.world-disabled");
            return null;
        }
        return player;
    }

    private void openMenu(CommandSender sender, Consumer<Player> menu) {
        Player player = requirePlayer(sender, "nexauctions.use", true);
        if (player != null) menu.accept(player);
    }

    /** Reads "[price] [currency]"; null after telling the player what is wrong with it. */
    private @Nullable Offer readOffer(Player player, List<String> args, String usageKey) {
        EconomyManager economy = plugin.getEconomyManager();
        if (args.isEmpty()) {
            send(player, usageKey);
            return null;
        }
        OptionalDouble price = AmountParser.parse(args.getFirst());
        if (price.isEmpty()) {
            send(player, "auction.invalid-price");
            return null;
        }

        String currency = economy.getDefaultProvider().getCurrencyName();
        if (args.size() >= 2) {
            currency = args.get(1).toLowerCase(Locale.ROOT);
            if (!economy.isValidCurrency(currency)) {
                send(player, "auction.invalid-currency", "{currencies}", String.join(", ", economy.getCurrencyNames()));
                return null;
            }
        }

        double min = plugin.getConfigManager().getMinPrice();
        double max = plugin.getConfigManager().getMaxPrice();
        if (price.getAsDouble() < min) {
            send(player, "auction.price-too-low", "{min}", economy.format(min, currency));
            return null;
        }
        if (price.getAsDouble() > max) {
            send(player, "auction.price-too-high", "{max}", economy.format(max, currency));
            return null;
        }
        if (!economy.supportsAmount(price.getAsDouble(), currency)) {
            send(player, "auction.whole-numbers");
            return null;
        }
        return new Offer(price.getAsDouble(), currency);
    }

    private record Offer(double price, String currency) {
    }

    private void handleSell(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.sell", true);
        if (player == null) return;

        // The flags may stand anywhere after "sell"
        List<String> values = new ArrayList<>(Arrays.asList(args).subList(1, args.length));
        boolean bidAuction = values.removeIf(value -> value.equalsIgnoreCase("--bid"));
        boolean autoRelist = values.removeIf(value -> value.equalsIgnoreCase("--autorelist"));

        if (bidAuction && !plugin.getConfigManager().isBidEnabled()) {
            send(player, "bid.bid-disabled");
            return;
        }
        if (autoRelist && !plugin.getConfigManager().isAutoRelistEnabled()) {
            send(player, "auto-relist.feature-disabled");
            return;
        }
        if (autoRelist && !player.hasPermission("nexauctions.autorelist")) {
            send(player, "general.no-permission");
            return;
        }

        Offer offer = readOffer(player, values, "auction.sell-usage");
        if (offer == null) return;

        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getType().isAir()) {
            send(player, "auction.no-item-in-hand");
            return;
        }

        AuctionManager manager = plugin.getAuctionManager();
        String refusal = manager.whyNotListable(player, item);
        if (refusal != null) {
            send(player, refusal);
            return;
        }

        double[] limits = manager.getMaterialPriceLimits(item.getType().name());
        if (limits != null && (offer.price() < limits[0] || offer.price() > limits[1])) {
            boolean tooLow = offer.price() < limits[0];
            send(player, tooLow ? "blacklist.material-price-too-low" : "blacklist.material-price-too-high",
                    "{material}", "<lang:" + item.getType().translationKey() + ">",
                    "{min}", plugin.getEconomyManager().format(limits[0], offer.currency()),
                    "{max}", plugin.getEconomyManager().format(limits[1], offer.currency()));
            return;
        }

        int limit = manager.getPlayerListingLimit(player);
        if (manager.getPlayerActiveListings(player.getUniqueId()) >= limit) {
            send(player, "auction.listing-limit-reached", "{limit}", String.valueOf(limit));
            return;
        }

        if (plugin.getConfigManager().isConfirmSellGui()) {
            new SellConfirmGui(plugin, player, offer.price(), offer.currency(), bidAuction, autoRelist).open();
        } else {
            manager.sellFromSlot(player, player.getInventory().getHeldItemSlot(),
                    offer.price(), offer.currency(), bidAuction, autoRelist);
        }
    }

    private void handleSellAll(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.sell", true);
        if (player == null) return;
        Offer offer = readOffer(player, Arrays.asList(args).subList(1, args.length), "bulk.sell-all-usage");
        if (offer != null) new BulkSellGui(plugin, player, offer.price(), offer.currency()).open();
    }

    private void handleBundle(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.bundle", true);
        if (player == null) return;
        if (!plugin.getConfigManager().isBundleEnabled()) {
            send(player, "bundle.disabled");
            return;
        }
        Offer offer = readOffer(player, Arrays.asList(args).subList(1, args.length), "bundle.usage");
        if (offer != null) new BundleCreateGui(plugin, player, offer.price(), offer.currency()).open();
    }

    private void handleHistory(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.use", true);
        if (player == null) return;

        // /ah history <player> - admin view
        if (args.length < 2 || !player.hasPermission("nexauctions.admin")) {
            new HistoryGui(plugin, player).open();
            return;
        }

        OfflinePlayer target = LogsGui.knownPlayer(args[1]);
        if (target == null) {
            send(player, "history.player-not-found");
            return;
        }
        new HistoryGui(plugin, player, target.getUniqueId(),
                target.getName() != null ? target.getName() : args[1]).open();
    }

    private void handleNotifications(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.use", false);
        if (player == null) return;
        if (!plugin.getNotificationManager().isEnabled()) {
            send(player, "notifications.system-disabled");
            return;
        }
        if (args.length < 2) {
            new NotificationSettingsGui(plugin, player, () -> new MainMenu(plugin, player).open()).open();
            return;
        }

        var settings = plugin.getNotificationManager().getSettings(player.getUniqueId());
        boolean enabled;
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "on" -> enabled = true;
            case "off" -> enabled = false;
            case "toggle" -> enabled = !settings.areAllEnabled();
            default -> {
                send(player, "notifications.usage");
                return;
            }
        }
        settings.setAll(enabled);
        plugin.getNotificationManager().saveSettings(settings);
        player.sendMessage(plugin.getLangManager().prefixedParsed("notifications.all-toggled",
                "{status}", plugin.getLangManager().getRaw(enabled ? "notifications.enabled" : "notifications.disabled")));
    }

    private void handleTheme(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.use", false);
        if (player == null) return;
        if (args.length < 2) {
            new ThemeSelectGui(plugin, player, () -> new MainMenu(plugin, player).open()).open();
            return;
        }

        String theme = args[1].toLowerCase(Locale.ROOT);
        if (!plugin.getThemeManager().isValidTheme(theme)) {
            send(player, "theme.not-found", "{theme}", args[1]);
            return;
        }
        Tasks.async(plugin, () ->
                plugin.getThemeManager().savePlayerTheme(player.getUniqueId(), theme));
        send(player, "theme.selected", "{theme}", plugin.getThemeManager().getThemeName(theme));
    }

    private void handleSearch(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.use", true);
        if (player == null) return;
        if (args.length < 2) {
            send(player, "search.search-usage");
            return;
        }
        new MainMenu(plugin, player, String.join(" ", Arrays.copyOfRange(args, 1, args.length))).open();
    }

    /** /ah view <player>: everything one player sells. */
    private void handleView(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender, "nexauctions.use", true);
        if (player == null) return;
        if (args.length < 2) {
            send(player, "search.view-usage");
            return;
        }
        String seller = sellers().stream().filter(args[1]::equalsIgnoreCase).findFirst().orElse(null);
        if (seller == null) {
            send(player, "search.nothing-for-sale", "{player}", args[1]);
            return;
        }
        MainMenu.ofSeller(plugin, player, seller).open();
    }

    /** Everybody who sells something at the moment. */
    private List<String> sellers() {
        return plugin.getAuctionManager().getActiveAuctionsList().stream().filter(auction -> !auction.isExpired())
                .map(AuctionItem::getSellerName).distinct().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /** /ah help: only the commands the reader may use, one line each from the language file. */
    private void handleHelp(CommandSender sender, String label) {
        Map<String, String> lines = new LinkedHashMap<>();
        lines.put("open", "nexauctions.use");
        lines.put("sell", "nexauctions.sell");
        lines.put("sell-all", "nexauctions.sell");
        lines.put("bundle", "nexauctions.bundle");
        for (String line : List.of("search", "view", "expired", "favorites", "history", "notifications", "theme")) {
            lines.put(line, "nexauctions.use");
        }
        lines.put("admin", "nexauctions.admin");
        lines.put("reload", "nexauctions.reload");

        sender.sendMessage(plugin.getLangManager().get("help.header"));
        lines.forEach((line, permission) -> {
            if (sender.hasPermission(permission)) {
                sender.sendMessage(plugin.getLangManager().get("help." + line, "/ah", "/" + label));
            }
        });
    }

    private void handleAdmin(CommandSender sender, String[] args) {
        LangManager lang = plugin.getLangManager();

        if (!sender.hasPermission("nexauctions.admin")) {
            sender.sendMessage(lang.prefixed("general.no-permission"));
            return;
        }

        // /ah admin - open admin GUI (player only)
        if (args.length == 1) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(lang.prefixed("general.player-only"));
                return;
            }
            new AdminGui(plugin, player).open();
            return;
        }

        String adminSub = args[1].toLowerCase(Locale.ROOT);

        switch (adminSub) {
            case "search" -> {
                // /ah admin search <player> - opens admin GUI filtered to a player
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(lang.prefixed("general.player-only"));
                    return;
                }
                if (args.length < 3) {
                    sender.sendMessage(lang.prefixed("admin.search-usage"));
                    return;
                }
                new AdminGui(plugin, player, args[2]).open();
            }
            case "remove" -> {
                // /ah admin remove <id> - remove an auction by ID
                if (args.length < 3) {
                    sender.sendMessage(lang.prefixed("admin.remove-usage"));
                    return;
                }
                int auctionId;
                try {
                    auctionId = Integer.parseInt(args[2]);
                } catch (NumberFormatException e) {
                    sender.sendMessage(lang.prefixed("admin.invalid-id"));
                    return;
                }
                AuctionItem auction = plugin.getAuctionManager().getAuction(auctionId);
                if (auction == null) {
                    sender.sendMessage(lang.prefixed("auction.auction-not-found"));
                    return;
                }
                Player requester = sender instanceof Player p ? p : null;
                boolean removed = plugin.getAuctionManager().cancelAuction(requester, auctionId, true);
                if (removed) {
                    sender.sendMessage(lang.prefixed("admin.removed",
                            "{player}", auction.getSellerName()));
                    Player seller = Bukkit.getPlayer(auction.getSellerUuid());
                    if (seller != null && seller.isOnline()) {
                        seller.sendMessage(lang.prefixed("admin.force-removed",
                                "{item}", AuctionManager.getItemLabel(auction.getItemStack())));
                    }
                } else {
                    sender.sendMessage(lang.prefixed("auction.auction-not-found"));
                }
            }
            case "clear" -> {
                // Parse flags: --player=<name> or --all
                String targetPlayer = null;
                boolean clearAll = false;
                for (int i = 2; i < args.length; i++) {
                    if (args[i].toLowerCase(Locale.ROOT).startsWith("--player=")) {
                        targetPlayer = args[i].substring("--player=".length());
                    } else if (args[i].equalsIgnoreCase("--all")) {
                        clearAll = true;
                    }
                }

                if (targetPlayer != null) {
                    // Clear specific player's auctions
                    String playerName = targetPlayer;
                    int count = 0;
                    for (AuctionItem auction : new ArrayList<>(plugin.getAuctionManager().getActiveAuctionsList())) {
                        if (auction.getSellerName().equalsIgnoreCase(playerName)) {
                            Player requester = sender instanceof Player p ? p : null;
                            if (plugin.getAuctionManager().cancelAuction(requester, auction.getId(), true)) {
                                count++;
                            }
                        }
                    }
                    sender.sendMessage(lang.prefixed("admin.cleared-player",
                            "{player}", playerName,
                            "{count}", String.valueOf(count)));
                } else if (clearAll) {
                    // Clear all auctions
                    int count = 0;
                    for (AuctionItem auction : new ArrayList<>(plugin.getAuctionManager().getActiveAuctionsList())) {
                        Player requester = sender instanceof Player p ? p : null;
                        if (plugin.getAuctionManager().cancelAuction(requester, auction.getId(), true)) {
                            count++;
                        }
                    }
                    sender.sendMessage(lang.prefixed("admin.cleared", "{count}", String.valueOf(count)));
                } else {
                    // No flag specified - show usage
                    sender.sendMessage(lang.prefixed("admin.clear-usage"));
                }
            }
            case "stats" -> {
                // /ah admin stats - open statistics GUI (player only)
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(lang.prefixed("general.player-only"));
                    return;
                }
                new AdminStatsGui(plugin, player).open();
            }
            case "blacklist" -> {
                // /ah admin blacklist - open blacklist management GUI (player only)
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(lang.prefixed("general.player-only"));
                    return;
                }
                new BlacklistGui(plugin, player).open();
            }
            case "logs" -> handleLogs(sender, args);
            case "limit" -> handleLimit(sender, args);
            case "migrate" -> handleMigrate(sender, args);
            default -> {
                for (String line : List.of("help", "help-search", "help-remove", "help-clear", "help-clear-player",
                        "help-stats", "help-logs", "help-limit", "help-blacklist", "help-migrate")) {
                    sender.sendMessage(lang.get("admin." + line));
                }
            }
        }
    }

    /** /ah admin logs [player] */
    private void handleLogs(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            send(sender, "general.player-only");
            return;
        }
        OfflinePlayer target = args.length < 3 ? null : LogsGui.knownPlayer(args[2]);
        if (args.length >= 3 && target == null) {
            send(player, "history.player-not-found");
            return;
        }
        new LogsGui(plugin, player, target == null ? null : target.getUniqueId(),
                target == null ? null : target.getName() == null ? args[2] : target.getName(),
                () -> new AdminGui(plugin, player).open()).open();
    }

    /** /ah admin limit <player> [give|take <number> | reset]; also for shops and crates, from the console. */
    private void handleLimit(CommandSender sender, String[] args) {
        if (args.length < 3) {
            send(sender, "admin.limit-usage");
            return;
        }
        OfflinePlayer target = LogsGui.knownPlayer(args[2]);
        if (target == null) {
            send(sender, "history.player-not-found");
            return;
        }

        AuctionManager manager = plugin.getAuctionManager();
        int extra = manager.getDao().getExtraListings(target.getUniqueId());
        if (args.length > 3) {
            String change = args[3].toLowerCase(Locale.ROOT);
            int number = 0;
            if (args.length > 4 && args[4].matches("\\d{1,6}")) number = Integer.parseInt(args[4]);
            boolean valid = change.equals("reset") || number > 0 && (change.equals("give") || change.equals("take"));
            if (!valid) {
                send(sender, "admin.limit-usage");
                return;
            }
            extra = switch (change) {
                case "give" -> Math.min(1_000_000, extra + number);
                case "take" -> Math.max(-1_000_000, extra - number);
                default -> 0;
            };
            if (!manager.setExtraListings(target.getUniqueId(), extra)) {
                send(sender, "admin.limit-failed");
                return;
            }
        }

        String name = target.getName() == null ? args[2] : target.getName();
        String signed = extra > 0 ? "+" + extra : String.valueOf(extra);
        // The permissions of a player are only known while they are here
        if (target.getPlayer() != null) {
            send(sender, "admin.limit", "{player}", name, "{extra}", signed,
                    "{limit}", String.valueOf(manager.getPlayerListingLimit(target.getPlayer())));
        } else {
            send(sender, "admin.limit-offline", "{player}", name, "{extra}", signed);
        }
    }

    private void handleMigrate(CommandSender sender, String[] args) {
        LangManager lang = plugin.getLangManager();

        MigrationManager migrationManager = plugin.getMigrationManager();

        if (args.length < 3) {
            sender.sendMessage(lang.prefixed("migration.usage",
                    "{plugins}", migrationManager.getSupportedPluginsList()));
            return;
        }

        String pluginName = args[2];
        AbstractMigrator migrator = migrationManager.getMigrator(pluginName);

        if (migrator == null) {
            sender.sendMessage(lang.prefixed("migration.unsupported-plugin",
                    "{plugin}", pluginName,
                    "{plugins}", migrationManager.getSupportedPluginsList()));
            return;
        }

        // Validate source data exists
        String validationError = migrator.validate();
        if (validationError != null) {
            sender.sendMessage(lang.prefixed("migration.validation-failed",
                    "{error}", validationError));
            return;
        }

        if (migrationManager.isMigrationInProgress()) {
            sender.sendMessage(lang.prefixed("migration.already-running"));
            return;
        }

        // Require confirmation
        sender.sendMessage(lang.prefixed("migration.confirm-warning",
                "{plugin}", migrator.getSourceName()));
        if (sender instanceof Player player) {
            sender.sendMessage(lang.prefixed("migration.confirm-prompt"));
            ChatInputListener.awaitInput(player, input -> {
                Tasks.onPlayer(plugin, player, () -> {
                    if (!input.equalsIgnoreCase("confirm")) {
                        player.sendMessage(lang.prefixed("migration.cancelled"));
                        return;
                    }
                    startMigration(player, migrator, migrationManager);
                });
            });
        } else {
            // Console: run immediately (no chat input needed)
            startMigration(sender, migrator, migrationManager);
        }
    }

    private void startMigration(CommandSender sender, AbstractMigrator migrator, MigrationManager migrationManager) {
        LangManager lang = plugin.getLangManager();

        sender.sendMessage(lang.prefixed("migration.starting",
                "{plugin}", migrator.getSourceName()));

        // Run migration async to avoid blocking the main thread
        Tasks.async(plugin, () -> {
            MigrationReport report = migrationManager.executeMigration(migrator);

            Tasks.global(plugin, () -> {
                if (report == null) {
                    sender.sendMessage(lang.prefixed("migration.failed",
                            "{plugin}", migrator.getSourceName()));
                    return;
                }

                sender.sendMessage(lang.prefixed("migration.completed",
                        "{plugin}", report.getSourcePlugin(),
                        "{auctions}", String.valueOf(report.getAuctionsMigrated()),
                        "{expired}", String.valueOf(report.getExpiredMigrated()),
                        "{logs}", String.valueOf(report.getLogsMigrated()),
                        "{errors}", String.valueOf(report.getErrors()),
                        "{time}", String.valueOf(report.getDurationMillis() / 1000)));
            });
        });
    }

    private void handleReload(CommandSender sender) {
        LangManager lang = plugin.getLangManager();

        if (!sender.hasPermission("nexauctions.reload")) {
            sender.sendMessage(lang.prefixed("general.no-permission"));
            return;
        }

        plugin.reload();
        sender.sendMessage(lang.prefixed("general.reload"));
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                                 @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            List<String> completions = new ArrayList<>();
            completions.add("sell");
            completions.add("sell-all");
            completions.add("bundle");
            completions.add("search");
            completions.add("view");
            completions.add("favorites");
            completions.add("history");
            completions.add("notifications");
            completions.add("theme");
            completions.add("expired");
            completions.add("help");

            if (sender.hasPermission("nexauctions.admin")) {
                completions.add("admin");
            }
            if (sender.hasPermission("nexauctions.reload")) {
                completions.add("reload");
            }

            String input = args[0].toLowerCase(Locale.ROOT);
            completions.removeIf(s -> !s.startsWith(input));
            return completions;
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("sell")) {
            return Arrays.asList("<price>");
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("sell-all")) {
            return Arrays.asList("<price>");
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("bundle")) {
            return Arrays.asList("<price>");
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("sell-all")) {
            return new ArrayList<>(plugin.getEconomyManager().getCurrencyNames());
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("bundle")) {
            return new ArrayList<>(plugin.getEconomyManager().getCurrencyNames());
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("search")) {
            return Arrays.asList("<keyword>");
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("view")) {
            return startingWith(sellers(), args[1]);
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("notifications")) {
            List<String> options = new ArrayList<>(List.of("on", "off", "toggle"));
            String input = args[1].toLowerCase(Locale.ROOT);
            options.removeIf(s -> !s.startsWith(input));
            return options;
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("theme")) {
            List<String> themeNames = new ArrayList<>(plugin.getThemeManager().getThemeIds());
            String input = args[1].toLowerCase(Locale.ROOT);
            themeNames.removeIf(s -> !s.startsWith(input));
            return themeNames;
        }

        // /ah history <player> tab completion for admins
        if (args.length == 2 && args[0].equalsIgnoreCase("history") && sender.hasPermission("nexauctions.admin")) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                names.add(p.getName());
            }
            String input = args[1].toLowerCase(Locale.ROOT);
            names.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(input));
            return names;
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("sell")) {
            List<String> currencies = new ArrayList<>(plugin.getEconomyManager().getCurrencyNames());
            currencies.add("--bid");
            currencies.add("--autorelist");
            String input = args[2].toLowerCase(Locale.ROOT);
            currencies.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(input));
            return currencies;
        }

        if (args.length == 4 && args[0].equalsIgnoreCase("sell")) {
            List<String> options = new ArrayList<>();
            options.add("--bid");
            options.add("--autorelist");
            String input = args[3].toLowerCase(Locale.ROOT);
            options.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(input));
            return options;
        }

        if (args.length == 5 && args[0].equalsIgnoreCase("sell")) {
            List<String> options = new ArrayList<>();
            options.add("--bid");
            options.add("--autorelist");
            String input = args[4].toLowerCase(Locale.ROOT);
            options.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(input));
            return options;
        }

        // Admin sub-tab completion
        if (args[0].equalsIgnoreCase("admin") && sender.hasPermission("nexauctions.admin")) {
            if (args.length == 2) {
                List<String> subs = new ArrayList<>(List.of(
                        "search", "remove", "clear", "stats", "logs", "limit", "blacklist", "migrate"));
                String input = args[1].toLowerCase(Locale.ROOT);
                subs.removeIf(s -> !s.startsWith(input));
                return subs;
            }
            if (args.length == 3) {
                if (List.of("search", "logs", "limit").contains(args[1].toLowerCase(Locale.ROOT))) {
                    return startingWith(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[2]);
                }
                if (args[1].equalsIgnoreCase("remove")) {
                    return List.of("<id>");
                }
                if (args[1].equalsIgnoreCase("clear")) {
                    List<String> clearOptions = new ArrayList<>();
                    clearOptions.add("--all");
                    // Build --player= with online player names
                    for (Player p : Bukkit.getOnlinePlayers()) {
                        clearOptions.add("--player=" + p.getName());
                    }
                    String input = args[2].toLowerCase(Locale.ROOT);
                    clearOptions.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(input));
                    return clearOptions;
                }
                if (args[1].equalsIgnoreCase("migrate")) {
                    List<String> plugins = new ArrayList<>(plugin.getMigrationManager().getSupportedPlugins());
                    String input = args[2].toLowerCase(Locale.ROOT);
                    plugins.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(input));
                    return plugins;
                }
            }
            if (args[1].equalsIgnoreCase("limit")) {
                if (args.length == 4) return startingWith(List.of("give", "take", "reset"), args[3]);
                if (args.length == 5 && !args[3].equalsIgnoreCase("reset")) return List.of("<number>");
            }
        }

        return List.of();
    }

    private static List<String> startingWith(List<String> options, String input) {
        return options.stream().filter(option -> option.regionMatches(true, 0, input, 0, input.length())).toList();
    }
}
