package net.nexuby.nexauctionhouse;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.nexuby.nexauctionhouse.gui.AbstractGui;
import net.nexuby.nexauctionhouse.gui.AdminGui;
import net.nexuby.nexauctionhouse.gui.CategoryMenu;
import net.nexuby.nexauctionhouse.gui.LogsGui;
import net.nexuby.nexauctionhouse.gui.MainMenu;
import net.nexuby.nexauctionhouse.gui.PreviewGui;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import net.nexuby.nexauctionhouse.model.LogFilter;
import net.nexuby.nexauctionhouse.model.TransactionLog;
import net.nexuby.nexauctionhouse.util.ItemSerializer;
import org.bukkit.Material;
import org.bukkit.block.Container;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BookMeta;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** The staff logs, limits, /ah view and what a server owner can add to the menus. */
class StaffAndCustomizationToolsTest extends MockPluginTestSupport {

    private static Inventory top(PlayerMock player) {
        return player.getOpenInventory().getTopInventory();
    }

    private static void click(PlayerMock player, ClickType type, int slot) {
        try {
            Thread.sleep(210); // the menus ignore a second click within 200 ms
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
        player.simulateInventoryClick(player.getOpenInventory(), type, slot);
    }

    private static String text(ItemStack item) {
        var plain = PlainTextComponentSerializer.plainText();
        StringBuilder text = new StringBuilder(plain.serialize(item.getItemMeta().displayName() == null
                ? net.kyori.adventure.text.Component.empty() : item.getItemMeta().displayName()));
        if (item.getItemMeta().lore() != null) {
            item.getItemMeta().lore().forEach(line -> text.append('\n').append(plain.serialize(line)));
        }
        return text.toString();
    }

    private static String messages(PlayerMock player) {
        StringBuilder all = new StringBuilder();
        for (var message = player.nextComponentMessage(); message != null; message = player.nextComponentMessage()) {
            all.append(PlainTextComponentSerializer.plainText().serialize(message)).append('\n');
        }
        return all.toString();
    }

    private AuctionManager manager() {
        return plugin.getAuctionManager();
    }

    private PlayerMock staff() {
        PlayerMock staff = server.addPlayer("Boss");
        staff.setOp(true);
        return staff;
    }

    private static List<String> actions(List<TransactionLog> logs) {
        return logs.stream().map(TransactionLog::getAction).toList();
    }

    @Test
    void theLogsShowWhoDidWhatAndCanBeFiltered() {
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock buyer = server.addPlayer("Buyer");
        PlayerMock staff = staff();
        setBalance(buyer, 1000);
        int sold = manager().listItem(seller, new ItemStack(Material.DIAMOND), 100, "money");
        assertTrue(manager().purchaseItem(buyer, sold));
        int removed = manager().listItem(seller, new ItemStack(Material.DIRT), 5, "money");
        assertTrue(manager().cancelAuction(staff, removed, true));

        var dao = manager().getDao();
        assertEquals(List.of("ADMIN_CANCEL", "LIST", "SALE", "LIST"), actions(dao.getLogs(null, List.of(), 0, 10)));
        assertEquals(List.of("LIST", "SALE"), actions(dao.getLogs(null, List.of(), 1, 2)), "A page in the middle");
        assertEquals(List.of("SALE"), actions(dao.getLogs(buyer.getUniqueId(), List.of(), 0, 10)));
        assertEquals(1, dao.countLogs(seller.getUniqueId(), LogFilter.SOLD.actions()));

        new LogsGui(plugin, staff, null, null, () -> { }).open();
        String entry = text(top(staff).getItem(9));
        assertTrue(entry.contains("Removed by staff") && entry.contains("Staff: Boss") && entry.contains("Seller: Seller"), entry);
        assertFalse(entry.contains("Buyer") || entry.contains("{"), entry);
        click(staff, ClickType.LEFT, 2); // listings
        click(staff, ClickType.LEFT, 2); // sales
        assertEquals(Material.DIAMOND, top(staff).getItem(9).getType());
        assertNull(top(staff).getItem(10));
        entry = text(top(staff).getItem(9));
        assertTrue(entry.contains("Sold") && entry.contains("Buyer: Buyer"), entry);
    }

    @Test
    void staffCanTakeACopyAndThatIsLoggedToo() {
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock staff = staff();
        manager().listItem(seller, new ItemStack(Material.EMERALD, 7), 100, "money");
        manager().listBundle(seller, List.of(new ItemStack(Material.STICK, 3), new ItemStack(Material.COAL, 2)), 50, "money");

        new LogsGui(plugin, staff, null, null, () -> { }).open();
        click(staff, ClickType.SHIFT_LEFT, 9); // the bundle: its items, not the chest that stands for it
        assertTrue(staff.getInventory().contains(Material.STICK, 3) && staff.getInventory().contains(Material.COAL, 2));
        assertFalse(staff.getInventory().contains(Material.CHEST));
        click(staff, ClickType.SHIFT_LEFT, 11); // the copy itself is the newest entry now
        assertTrue(staff.getInventory().contains(Material.EMERALD, 7));

        var logs = manager().getDao().getLogs(staff.getUniqueId(), LogFilter.TAKEN.actions(), 0, 10);
        assertEquals(List.of("TAKE", "TAKE"), actions(logs));
        assertEquals(seller.getUniqueId(), logs.getFirst().getSellerUuid());

        PlayerMock helper = server.addPlayer("Helper");
        helper.addAttachment(plugin, "nexauctions.admin", true);
        new LogsGui(plugin, helper, null, null, () -> { }).open();
        assertFalse(text(top(helper).getItem(11)).contains("copy"));
        click(helper, ClickType.SHIFT_LEFT, 11);
        assertTrue(helper.getInventory().isEmpty(), "Looking is allowed, taking is not");
    }

    @Test
    void theLogsAreReadPageByPage() {
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock staff = staff();
        for (int i = 1; i <= 40; i++) {
            manager().getDao().logTransaction(i, seller.getUniqueId(), null, new ItemStack(Material.STONE), i, 0, "LIST", "money");
        }
        new LogsGui(plugin, staff, seller.getUniqueId(), "Seller", () -> { }).open();
        assertTrue(text(top(staff).getItem(4)).contains("40"));
        assertTrue(text(top(staff).getItem(9)).contains("#40"));
        click(staff, ClickType.LEFT, 50);
        assertTrue(text(top(staff).getItem(9)).contains("#4\n"), text(top(staff).getItem(9)));
        assertNotNull(top(staff).getItem(12));
        assertNull(top(staff).getItem(13), "Four entries are left for the second page");
        click(staff, ClickType.LEFT, 48);
        assertTrue(text(top(staff).getItem(9)).contains("#40"));
    }

    @Test
    void theAdminMenuAndTheCommandOpenTheLogs() {
        PlayerMock staff = staff();
        new AdminGui(plugin, staff).open();
        click(staff, ClickType.LEFT, 5);
        assertInstanceOf(LogsGui.class, top(staff).getHolder());
        click(staff, ClickType.LEFT, 45);
        assertInstanceOf(AdminGui.class, top(staff).getHolder());
        server.dispatchCommand(staff, "ah admin logs Boss");
        assertInstanceOf(LogsGui.class, top(staff).getHolder());
        messages(staff);
        server.dispatchCommand(staff, "ah admin logs Nobody");
        assertTrue(messages(staff).contains("No player with this name"));
    }

    @Test
    void anOversizedItemCannotBeListedInAnyWay() {
        // Random letters, because text that repeats itself is packed to almost nothing
        Random random = new Random(1);
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        book.editMeta(BookMeta.class, meta -> {
            meta.setTitle("Big");
            meta.setAuthor("Seller");
            List<String> pages = new ArrayList<>();
            for (int page = 0; page < 90; page++) {
                pages.add(random.ints(1000, 'a', 'z').collect(StringBuilder::new, StringBuilder::appendCodePoint,
                        StringBuilder::append).toString());
            }
            meta.setPages(pages);
        });
        assertTrue(ItemSerializer.sizeOf(book, Long.MAX_VALUE) > 50 * 1024, "The book has to be over the limit");
        assertTrue(ItemSerializer.sizeOf(new ItemStack(Material.DIAMOND_SWORD), Long.MAX_VALUE) < 5 * 1024);

        PlayerMock seller = server.addPlayer("Seller");
        seller.setOp(true); // not even with the permission to bypass the blacklist
        seller.getInventory().setItem(0, book);
        server.dispatchCommand(seller, "ah sell 10");
        assertTrue(messages(seller).contains("too much data"));
        server.dispatchCommand(seller, "ah bundle 10");
        click(seller, ClickType.LEFT, top(seller).first(Material.WRITTEN_BOOK));
        assertTrue(messages(seller).contains("too much data"));
        server.dispatchCommand(seller, "ah sell-all 10");
        click(seller, ClickType.LEFT, top(seller).first(Material.WRITTEN_BOOK));
        assertTrue(messages(seller).contains("too much data"));

        plugin.getConfigManager().getConfig().set("general.max-item-size-kb", 0);
        assertNull(manager().whyNotListable(seller, book));
    }

    @Test
    void viewShowsEverythingOnePlayerSells() {
        PlayerMock first = server.addPlayer("Seller");
        PlayerMock second = server.addPlayer("Other");
        PlayerMock viewer = server.addPlayer("Viewer");
        manager().listItem(first, new ItemStack(Material.DIAMOND), 10, "money");
        manager().listItem(second, new ItemStack(Material.DIRT), 10, "money");

        server.dispatchCommand(viewer, "ah view seller");
        assertEquals(Material.DIAMOND, top(viewer).getItem(9).getType());
        assertNull(top(viewer).getItem(10));
        assertEquals("Listings of Seller",
                PlainTextComponentSerializer.plainText().serialize(viewer.getOpenInventory().title()));
        click(viewer, ClickType.LEFT, 3); // the search button shows all listings again
        assertNotNull(top(viewer).getItem(10));

        messages(viewer);
        server.dispatchCommand(viewer, "ah view Viewer");
        assertTrue(messages(viewer).contains("not selling anything"));
        assertEquals(List.of("Seller"), server.getCommandTabComplete(viewer, "ah view s"));
    }

    @Test
    void anAdminCanGiveAndTakeListings() {
        PlayerMock player = server.addPlayer("Player");
        assertEquals(5, manager().getPlayerListingLimit(player));
        server.dispatchCommand(server.getConsoleSender(), "ah admin limit Player give 10");
        assertEquals(15, manager().getPlayerListingLimit(player));
        server.dispatchCommand(server.getConsoleSender(), "ah admin limit Player take 30");
        assertEquals(0, manager().getPlayerListingLimit(player), "Never below zero");
        assertEquals(-20, manager().getDao().getExtraListings(player.getUniqueId()));
        server.dispatchCommand(server.getConsoleSender(), "ah admin limit Player give -5");
        server.dispatchCommand(server.getConsoleSender(), "ah admin limit Player give many");
        assertEquals(-20, manager().getDao().getExtraListings(player.getUniqueId()), "Only whole numbers count");
        server.dispatchCommand(server.getConsoleSender(), "ah admin limit Player reset");
        assertEquals(5, manager().getPlayerListingLimit(player));
    }

    @Test
    void aCategoryCanFindItemsByTheirName() {
        PlayerMock player = server.addPlayer("Viewer");
        ItemStack named = new ItemStack(Material.PAPER);
        named.editMeta(meta -> meta.setDisplayName("§6The EXCALIBUR of Rumi"));
        manager().listItem(player, named, 10, "money");
        manager().listItem(player, new ItemStack(Material.PAPER), 10, "money");

        var menu = plugin.getGuiConfig().getGui("categories");
        menu.set("categories.swords.filter", null);
        menu.set("categories.swords.item-names", List.of("*excalibur*"));
        new CategoryMenu(plugin, player).open();
        click(player, ClickType.LEFT, 10);
        assertInstanceOf(MainMenu.class, top(player).getHolder());
        assertEquals(1, manager().getActiveAuctionsList().stream().filter(auction ->
                AuctionManager.getItemName(auction.getItemStack()).contains("EXCALIBUR")).count());
        assertTrue(text(top(player).getItem(9)).contains("EXCALIBUR"));
        assertNull(top(player).getItem(10));
    }

    @Test
    void theContentsOfABarrelAndADropperAreShown() {
        PlayerMock player = server.addPlayer("Viewer");
        ItemStack barrel = filled(Material.BARREL, 0, 26);
        new PreviewGui(plugin, player, barrel, null).open();
        assertEquals(Material.DIAMOND, top(player).getItem(18).getType());
        assertEquals(Material.DIAMOND, top(player).getItem(44).getType());
        assertTrue(text(top(player).getItem(49)).contains("What Is Inside"));

        new PreviewGui(plugin, player, filled(Material.HOPPER, 0, 4), null).open();
        assertEquals(Material.DIAMOND, top(player).getItem(29).getType(), "Five places stand in the middle");
        assertEquals(Material.DIAMOND, top(player).getItem(33).getType());

        new PreviewGui(plugin, player, new ItemStack(Material.BARREL), null).open();
        assertEquals(Material.ENCHANTED_BOOK, top(player).getItem(29).getType(), "An empty one is a normal item");
    }

    private static ItemStack filled(Material container, int... slots) {
        ItemStack item = new ItemStack(container);
        item.editMeta(BlockStateMeta.class, meta -> {
            Container state = (Container) meta.getBlockState();
            for (int slot : slots) state.getInventory().setItem(slot, new ItemStack(Material.DIAMOND));
            meta.setBlockState(state);
        });
        return item;
    }

    @Test
    void buttonsCanRunActions() {
        PlayerMock player = server.addPlayer("Viewer");
        manager().listItem(server.addPlayer("Seller"), new ItemStack(Material.DIRT), 10, "money");
        var menu = plugin.getGuiConfig().getGui("main-menu");
        menu.set("buttons.my-shop.slot", 8);
        menu.set("buttons.my-shop.material", "CAKE");
        menu.set("buttons.my-shop.name", "<gold>Hello {player}");
        menu.set("buttons.my-shop.actions", List.of("[message] <green>Hi {player}", "[console] ah admin limit {player} give 3", "[menu] favorites"));
        menu.set("buttons.close.actions", List.of("[message] Bye", "[default]"));
        menu.set("buttons.unfinished.slot", 9);
        menu.set("buttons.unfinished.actions", List.of("[close]"));

        new MainMenu(plugin, player).open();
        assertEquals("Hello Viewer", text(top(player).getItem(8)));
        assertEquals(Material.DIRT, top(player).getItem(9).getType(), "A button never covers a listing");
        messages(player);
        click(player, ClickType.LEFT, 8);
        server.getScheduler().performOneTick();
        assertTrue(messages(player).contains("Hi Viewer"));
        assertEquals(8, manager().getPlayerListingLimit(player));
        assertEquals("Favorites", ((AbstractGui) top(player).getHolder()).getClass().getSimpleName().replace("Gui", ""));

        new MainMenu(plugin, player).open();
        click(player, ClickType.LEFT, 53);
        assertTrue(messages(player).contains("Bye"));
        assertFalse(AbstractGui.hasOpenGui(player.getUniqueId()), "[default] closed the menu");
    }

    @Test
    void anActionNeverOpensAStaffMenuForAPlayer() {
        PlayerMock player = server.addPlayer("Viewer");
        plugin.getGuiConfig().getGui("main-menu").set("buttons.refresh.actions", List.of("[menu] admin"));
        new MainMenu(plugin, player).open();
        click(player, ClickType.LEFT, 49);
        assertInstanceOf(MainMenu.class, top(player).getHolder());
    }

    @Test
    void forgottenItemsStayInTheLogs() {
        PlayerMock player = server.addPlayer("Viewer");
        manager().getDao().insertExpiredItem(player.getUniqueId(), "Viewer", new ItemStack(Material.EMERALD, 4), "EXPIRED");
        plugin.getConfigManager().getConfig().set("general.expired-item-keep-days", 1);
        try {
            var state = new org.bukkit.configuration.file.YamlConfiguration();
            state.set("active-since", 1L);
            state.save(new java.io.File(plugin.getDataFolder(), "retention.yml"));
            var expired = manager().getDao().getForgottenItems(System.currentTimeMillis() + 1000);
            assertEquals(1, expired.size());
            try (var update = plugin.getDatabaseManager().getConnection().prepareStatement("UPDATE expired_items SET created_at = 1")) {
                update.executeUpdate();
            }
            var method = AuctionManager.class.getDeclaredMethod("deleteForgottenItems");
            method.setAccessible(true);
            method.invoke(manager());
        } catch (Exception exception) {
            fail(exception);
        }
        assertTrue(manager().getDao().getExpiredItems(player.getUniqueId()).isEmpty());
        var logs = manager().getDao().getLogs(player.getUniqueId(), LogFilter.REMOVED.actions(), 0, 5);
        assertEquals("DELETE", logs.getFirst().getAction());
        assertEquals(4, logs.getFirst().getItemStack().getAmount());
    }
}
