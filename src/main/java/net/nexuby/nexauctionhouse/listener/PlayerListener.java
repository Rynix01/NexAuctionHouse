package net.nexuby.nexauctionhouse.listener;

import net.nexuby.nexauctionhouse.util.Tasks;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.database.AuctionDAO;
import net.nexuby.nexauctionhouse.manager.CursorProtectionManager;
import net.nexuby.nexauctionhouse.model.ExpiredItem;
import net.nexuby.nexauctionhouse.model.PendingRevenue;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public class PlayerListener implements Listener {

    private final NexAuctionHouse plugin;

    public PlayerListener(NexAuctionHouse plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        Tasks.asyncLater(plugin, () -> {
            AuctionDAO dao = plugin.getAuctionManager().getDao();
            CursorProtectionManager cpm = plugin.getCursorProtectionManager();

            // Known before the player lists anything, so that no menu has to wait for it
            plugin.getAuctionManager().getExtraListings(player.getUniqueId());

            // Load player theme preference
            plugin.getThemeManager().loadPlayerTheme(player.getUniqueId());

            boolean canReceiveLogin = plugin.getNotificationManager().canReceiveLoginNotification(player.getUniqueId());
            boolean hasSounds = plugin.getNotificationManager().hasSoundEnabled(player.getUniqueId());

            // Process rescued items (crash/disconnect protection)
            List<CursorProtectionManager.RescuedItem> loadedRescuedItems = cpm.getRescuedItems(player.getUniqueId());
            long rescuedClaimTime = System.currentTimeMillis();
            String rescuedClaimToken = UUID.randomUUID().toString();
            List<CursorProtectionManager.RescuedItem> rescuedItems = loadedRescuedItems.stream()
                    .filter(rescued -> cpm.claimRescuedItem(rescued.id(), player.getUniqueId(),
                            rescuedClaimToken, rescuedClaimTime, rescuedClaimTime - 300_000L))
                    .toList();
            if (!rescuedItems.isEmpty()) {
                Tasks.onPlayer(plugin, player, () -> {
                    int returned = 0;
                    int stored = 0;
                    List<Integer> deliveredIds = new ArrayList<>();
                    for (CursorProtectionManager.RescuedItem rescued : rescuedItems) {
                        var remaining = player.getInventory().addItem(rescued.itemStack().clone());
                        if (remaining.isEmpty()) {
                            returned++;
                            deliveredIds.add(rescued.id());
                        } else {
                            // Still can't fit - move to expired items for /ah expired
                            boolean allStored = true;
                            for (ItemStack leftover : remaining.values()) {
                                if (dao.insertExpiredItem(player.getUniqueId(), player.getName(), leftover, "RESCUED")) {
                                    stored++;
                                } else {
                                    allStored = false;
                                }
                            }
                            if (allStored) {
                                deliveredIds.add(rescued.id());
                            }
                        }
                    }

                    Tasks.save(player);
                    Tasks.async(plugin, () -> {
                        for (CursorProtectionManager.RescuedItem rescued : rescuedItems) {
                            if (deliveredIds.contains(rescued.id())) {
                                cpm.acknowledgeRescuedItem(rescued.id(), rescuedClaimToken);
                            } else {
                                cpm.releaseRescuedItem(rescued.id(), rescuedClaimToken);
                            }
                        }
                    });

                    if (canReceiveLogin) {
                        if (returned > 0) {
                            player.sendMessage(plugin.getLangManager().prefixed("auction.rescued-items",
                                    "{amount}", String.valueOf(returned)));
                        }
                        if (stored > 0) {
                            player.sendMessage(plugin.getLangManager().prefixed("auction.rescued-items-stored",
                                    "{amount}", String.valueOf(stored)));
                        }
                        if (returned > 0 && hasSounds) {
                            plugin.getNotificationManager().playRescuedSound(player);
                        }
                    }
                }, () -> Tasks.async(plugin, () -> rescuedItems.forEach(rescued ->
                        cpm.releaseRescuedItem(rescued.id(), rescuedClaimToken))));
            }

            payPendingRevenue(plugin, player, canReceiveLogin, hasSounds);

            // Notify about uncollected expired items
            List<ExpiredItem> expiredItems = dao.getExpiredItems(player.getUniqueId());
            if (!expiredItems.isEmpty() && canReceiveLogin) {
                player.sendMessage(plugin.getLangManager().prefixed("auction.offline-items-waiting",
                        "{amount}", String.valueOf(expiredItems.size())));
            }
        }, 40L); // 2 second delay after join
    }

    /**
     * Pays what was earned while the player was away, or on another server of the network. Reads
     * the database, so not on the server's own thread.
     */
    public static void payPendingRevenue(NexAuctionHouse plugin, Player player, boolean announce, boolean hasSounds) {
        AuctionDAO dao = plugin.getAuctionManager().getDao();
        List<PendingRevenue> loadedRevenues = dao.getPendingRevenue(player.getUniqueId());
        long claimTime = System.currentTimeMillis();
        String revenueClaimToken = UUID.randomUUID().toString();
        List<PendingRevenue> pendingRevenues = loadedRevenues.stream()
                .filter(revenue -> dao.claimPendingRevenue(revenue.getId(), player.getUniqueId(),
                        revenueClaimToken, claimTime, claimTime - 300_000L))
                .toList();
        if (!pendingRevenues.isEmpty()) {
            // Group totals by currency for deposit
            Map<String, List<PendingRevenue>> revenuesByCurrency = new HashMap<>();
            for (PendingRevenue revenue : pendingRevenues) {
                revenuesByCurrency.computeIfAbsent(revenue.getCurrency(), ignored -> new ArrayList<>())
                        .add(revenue);
            }

            // Deposit all pending money on the main thread
            Tasks.onPlayer(plugin, player, () -> {
                List<PendingRevenue> depositedRevenues = new ArrayList<>();
                for (Map.Entry<String, List<PendingRevenue>> entry : revenuesByCurrency.entrySet()) {
                    double total = entry.getValue().stream().mapToDouble(PendingRevenue::getAmount).sum();
                    if (plugin.getEconomyManager().deposit(player, total, entry.getKey())) {
                        depositedRevenues.addAll(entry.getValue());
                    }
                }

                Tasks.async(plugin, () -> {
                    for (PendingRevenue revenue : pendingRevenues) {
                        if (depositedRevenues.contains(revenue)) {
                            dao.acknowledgePendingRevenue(revenue.getId(), revenueClaimToken);
                        } else {
                            dao.releasePendingRevenue(revenue.getId(), revenueClaimToken);
                        }
                    }
                });

                // Send notifications
                if (announce && !depositedRevenues.isEmpty()) {
                    List<PendingRevenue> refunds = depositedRevenues.stream()
                            .filter(revenue -> revenue.getBuyerName() != null
                                    && revenue.getBuyerName().endsWith("REFUND")).toList();
                    List<PendingRevenue> sales = depositedRevenues.stream()
                            .filter(revenue -> !refunds.contains(revenue)).toList();
                    announceRevenue(plugin, player, sales, "auction.offline-revenue-single", "auction.offline-revenue-summary");
                    announceRevenue(plugin, player, refunds, "bid.refund", "auction.offline-refund-summary");
                    if (hasSounds) {
                        plugin.getNotificationManager().playSaleSound(player);
                    }
                }
            }, () -> Tasks.async(plugin, () -> pendingRevenues.forEach(revenue ->
                    dao.releasePendingRevenue(revenue.getId(), revenueClaimToken))));
        }
    }

    /** One message for a single payment, one summary for several. */
    private static void announceRevenue(NexAuctionHouse plugin, Player player, List<PendingRevenue> payments, String singleKey, String summaryKey) {
        if (payments.isEmpty()) return;
        if (payments.size() == 1) {
            PendingRevenue payment = payments.getFirst();
            player.sendMessage(plugin.getLangManager().prefixed(singleKey,
                    "{item}", payment.getItemName(),
                    "{buyer}", payment.getBuyerName(),
                    "{amount}", plugin.getEconomyManager().format(payment.getAmount(), payment.getCurrency())));
            return;
        }

        Map<String, Double> totals = new LinkedHashMap<>();
        payments.forEach(payment -> totals.merge(payment.getCurrency(), payment.getAmount(), Double::sum));
        String total = totals.entrySet().stream()
                .map(entry -> plugin.getEconomyManager().format(entry.getValue(), entry.getKey()))
                .collect(Collectors.joining(", "));
        player.sendMessage(plugin.getLangManager().prefixed(summaryKey,
                "{count}", String.valueOf(payments.size()), "{total}", total));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        plugin.getNotificationManager().unloadSettings(event.getPlayer().getUniqueId());
        plugin.getThemeManager().unloadPlayerTheme(event.getPlayer().getUniqueId());
        plugin.getAuctionManager().unloadExtraListings(event.getPlayer().getUniqueId());
    }
}
