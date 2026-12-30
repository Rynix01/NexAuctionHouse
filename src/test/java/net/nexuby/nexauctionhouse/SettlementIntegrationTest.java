package net.nexuby.nexauctionhouse;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.nexuby.nexauctionhouse.economy.EconomyManager;
import net.nexuby.nexauctionhouse.economy.EconomyProvider;
import net.nexuby.nexauctionhouse.gui.AuctionEditGui;
import net.nexuby.nexauctionhouse.gui.MainMenu;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.AuctionItem;
import net.nexuby.nexauctionhouse.model.AuctionStatus;
import net.nexuby.nexauctionhouse.util.Sounds;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** What happens to the item, the money and the players when a listing comes to its end. */
class SettlementIntegrationTest extends MockPluginTestSupport {

    private static boolean heard(PlayerMock player, String text) {
        for (Component message = player.nextComponentMessage(); message != null; message = player.nextComponentMessage()) {
            if (PlainTextComponentSerializer.plainText().serialize(message).contains(text)) return true;
        }
        return false;
    }

    /** Lets a listing run out and runs the check that is made every minute. */
    private void runOut(int id) {
        AuctionManager manager = plugin.getAuctionManager();
        manager.getDao().updateAuctionExpiry(id, System.currentTimeMillis() - 1);
        AuctionItem item = manager.getDao().getAuctionById(id);
        manager.addToCache(item);
        server.getScheduler().performTicks(20L * 60 + 1);
    }

    private static void fill(PlayerMock player) {
        IntStream.range(0, player.getInventory().getSize()).forEach(slot -> player.getInventory().setItem(slot, new ItemStack(Material.STONE, 64)));
    }

    @Test
    void theSellerHearsThatNobodyBoughtTheItem() {
        PlayerMock seller = server.addPlayer("Seller");
        int id = plugin.getAuctionManager().listItem(seller, new ItemStack(Material.DIAMOND), 100, "money");
        runOut(id);
        assertTrue(heard(seller, "was not sold in time"));
        assertEquals(1, plugin.getAuctionManager().getDao().getExpiredItems(seller.getUniqueId()).size());
    }

    @Test
    void aWinnerWithAFullInventoryIsToldWhereTheItemIs() {
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock winner = server.addPlayer("Winner");
        setBalance(winner, 500);
        AuctionManager manager = plugin.getAuctionManager();
        int id = manager.listBidItem(seller, new ItemStack(Material.DIAMOND), 100, "money");
        assertTrue(manager.placeBid(winner, id, 200));
        fill(winner);
        runOut(id);
        assertEquals("AUCTION_WON", manager.getDao().getExpiredItems(winner.getUniqueId()).getFirst().getReason());
        assertEquals(180, balanceOf(seller), 0.001);
        assertTrue(heard(winner, "Congratulations"));
        assertTrue(heard(winner, "Your inventory is full"));
    }

    @Test
    void cancellingWithAFullInventoryTellsWhereTheItemIs() {
        PlayerMock seller = server.addPlayer("Seller");
        int id = plugin.getAuctionManager().listItem(seller, new ItemStack(Material.DIAMOND), 100, "money");
        fill(seller);
        assertTrue(plugin.getAuctionManager().cancelAuction(seller, id, false));
        assertTrue(heard(seller, "Your inventory is full"));
    }

    @Test
    void aRelistedItemKeepsItsDurationAndCanBeExtendedAgain() {
        PlayerMock seller = server.addPlayer("Seller");
        AuctionManager manager = plugin.getAuctionManager();
        plugin.getConfig().set("general.default-auction-duration", 72);
        int id = manager.listItem(seller, new ItemStack(Material.DIAMOND), 100, "money", true);
        plugin.getConfig().set("general.default-auction-duration", 10);

        AuctionItem old = manager.getDao().getAuctionById(id);
        old.setCreatedAt(System.currentTimeMillis() - 30 * 3_600_000L);
        old.setExpiresAt(System.currentTimeMillis() - 1);
        manager.addToCache(old);
        server.getScheduler().performTicks(20L * 60 + 1);

        AuctionItem relisted = manager.getAuction(id);
        assertEquals(1, relisted.getRelistCount());
        assertEquals(30, (relisted.getExpiresAt() - relisted.getCreatedAt()) / 3_600_000.0, 0.01);
        assertEquals(relisted.getCreatedAt(), manager.getDao().getAuctionById(id).getCreatedAt());
        assertTrue(manager.extendDuration(seller, id, 12));
    }

    @Test
    void aSoldListingIsNotRelisted() {
        PlayerMock seller = server.addPlayer("Seller");
        AuctionManager manager = plugin.getAuctionManager();
        int id = manager.listItem(seller, new ItemStack(Material.DIAMOND), 100, "money", true);
        assertTrue(manager.getDao().transitionAuctionStatus(id, AuctionStatus.ACTIVE, AuctionStatus.SOLD));
        assertFalse(manager.getDao().updateAutoRelistData(id, 1, 0, Long.MAX_VALUE));
        runOut(id);
        assertNull(manager.getAuction(id));
        assertTrue(manager.getDao().getExpiredItems(seller.getUniqueId()).isEmpty());
    }

    @Test
    void aPurchaseCutOffByACrashPutsTheItemBackOnSale() {
        PlayerMock seller = server.addPlayer("Seller");
        AuctionManager manager = plugin.getAuctionManager();
        int id = manager.listItem(seller, new ItemStack(Material.DIAMOND), 100, "money");
        manager.getDao().transitionAuctionStatus(id, AuctionStatus.ACTIVE, AuctionStatus.PROCESSING);
        manager.loadActiveAuctions();
        assertNotNull(manager.getAuction(id));
    }

    @Test
    void taxStaysBetweenNothingAndEverything() {
        PlayerMock seller = server.addPlayer("Seller");
        seller.addAttachment(plugin, "nexauctions.tax.-50", true);
        assertEquals(0, plugin.getAuctionManager().getPlayerTaxRate(seller), 0.001);
        plugin.getConfig().set("tax.default-rate", 250);
        PlayerMock other = server.addPlayer("Other");
        assertEquals(100, plugin.getAuctionManager().getPlayerTaxRate(other), 0.001);
    }

    @Test
    void aBundleHasANameAndDoesNotCountAsAChest() {
        PlayerMock seller = server.addPlayer("Seller");
        AuctionManager manager = plugin.getAuctionManager();
        int id = manager.listBundle(seller, List.of(new ItemStack(Material.DIAMOND), new ItemStack(Material.STONE)), 5_000, "money");
        ItemStack icon = manager.getAuction(id).getItemStack();
        assertEquals("Bundle (2 items)", AuctionManager.getItemLabel(icon));
        manager.getDao().logTransaction(id, seller.getUniqueId(), UUID.randomUUID(), icon, 5_000, 0, "SALE", "money");
        assertEquals(0, manager.getDao().getAveragePrice("CHEST", 7), 0.001);
        assertEquals(1, manager.getDao().getPlayerTotalSales(seller.getUniqueId()));
    }

    @Test
    void namesWithOldColourCodesAreReadable() {
        ItemStack item = new ItemStack(Material.DIAMOND_SWORD);
        item.editMeta(meta -> meta.displayName(Component.text("§cHot §x§1§2§3§4§5§6Blade")));
        assertEquals("Hot Blade", AuctionManager.getItemLabel(item));
    }

    @Test
    void soundsAreFoundByKeyAndByConstantName() {
        for (String name : List.of("ENTITY_EXPERIENCE_ORB_PICKUP", "ENTITY_ARROW_HIT_PLAYER", "BLOCK_NOTE_BLOCK_CHIME",
                "ENTITY_ITEM_PICKUP", "entity.arrow.hit_player", "minecraft:block.note_block.chime")) {
            assertTrue(Sounds.find(name).isPresent(), name);
        }
        assertTrue(Sounds.find("NOT_A_SOUND").isEmpty());
    }

    @Test
    void anEmptyWhitelistAllowsNothing() {
        plugin.getConfigManager().getConfig().set("blacklist.mode", "whitelist");
        assertTrue(plugin.getAuctionManager().isBlacklisted(new ItemStack(Material.DIAMOND)));
    }

    @Test
    void clickingOnesOwnListingManagesIt() {
        PlayerMock seller = server.addPlayer("Seller");
        plugin.getAuctionManager().listItem(seller, new ItemStack(Material.DIAMOND), 100, "money");
        new MainMenu(plugin, seller).open();
        seller.simulateInventoryClick(seller.getOpenInventory(), ClickType.LEFT, 10);
        assertInstanceOf(AuctionEditGui.class, seller.getOpenInventory().getTopInventory().getHolder());
    }

    /** Points have no fractions; the tax on 15 points leaves 13.5 for the seller. */
    private static final class Points implements EconomyProvider {
        private final Map<UUID, Double> balances = new HashMap<>();

        @Override public String getId() { return "points"; }
        @Override public String getDisplayName() { return "Points"; }
        @Override public String getCurrencyName() { return "points"; }
        @Override public boolean isAvailable() { return true; }
        @Override public boolean supportsAmount(double amount) { return amount >= 0 && amount == Math.rint(amount); }
        @Override public double getBalance(OfflinePlayer player) { return balances.getOrDefault(player.getUniqueId(), 0.0); }
        @Override public boolean has(OfflinePlayer player, double amount) { return getBalance(player) >= amount; }
        @Override public String format(double amount) { return amount + " points"; }

        @Override public boolean withdraw(OfflinePlayer player, double amount) {
            return supportsAmount(amount) && has(player, amount) && balances.merge(player.getUniqueId(), -amount, Double::sum) >= 0;
        }

        @Override public boolean deposit(OfflinePlayer player, double amount) {
            return supportsAmount(amount) && balances.merge(player.getUniqueId(), amount, Double::sum) >= 0;
        }
    }

    private Points usePoints() throws ReflectiveOperationException {
        Points points = new Points();
        Field field = EconomyManager.class.getDeclaredField("providersByCurrency");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, EconomyProvider> providers = (Map<String, EconomyProvider>) field.get(plugin.getEconomyManager());
        providers.put("points", points);
        return points;
    }

    @Test
    void currenciesWithoutFractionsCanBeUsedWithTax() throws ReflectiveOperationException {
        Points points = usePoints();
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock buyer = server.addPlayer("Buyer");
        points.deposit(buyer, 100);
        AuctionManager manager = plugin.getAuctionManager();

        int id = manager.listItem(seller, new ItemStack(Material.DIAMOND), 15, "points");
        assertTrue(id > 0);
        assertTrue(manager.purchaseItem(buyer, id));
        assertEquals(85, points.getBalance(buyer));
        assertEquals(14, points.getBalance(seller));
    }

    @Test
    void theNextBidIsAlwaysAnAmountTheCurrencyKnows() throws ReflectiveOperationException {
        Points points = usePoints();
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock first = server.addPlayer("First");
        PlayerMock second = server.addPlayer("Second");
        points.deposit(first, 100);
        points.deposit(second, 100);
        AuctionManager manager = plugin.getAuctionManager();

        int id = manager.listBidItem(seller, new ItemStack(Material.DIAMOND), 10, "points");
        assertTrue(manager.placeBid(first, id, 15));
        double next = manager.getMinBid(manager.getAuction(id));
        assertEquals(16, next);
        assertTrue(manager.placeBid(second, id, next));
        assertEquals(100, points.getBalance(first));
        assertEquals(84, points.getBalance(second));
    }
}
