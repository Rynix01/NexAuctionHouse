package net.nexuby.nexauctionhouse;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.nexuby.nexauctionhouse.config.GuiConfig;
import net.nexuby.nexauctionhouse.gui.AbstractGui;
import net.nexuby.nexauctionhouse.gui.AdminGui;
import net.nexuby.nexauctionhouse.gui.AdminStatsGui;
import net.nexuby.nexauctionhouse.gui.AuctionEditGui;
import net.nexuby.nexauctionhouse.gui.BlacklistGui;
import net.nexuby.nexauctionhouse.gui.BulkSellGui;
import net.nexuby.nexauctionhouse.gui.ConfirmGui;
import net.nexuby.nexauctionhouse.gui.ExpiredGui;
import net.nexuby.nexauctionhouse.gui.MainMenu;
import net.nexuby.nexauctionhouse.gui.NotificationSettingsGui;
import net.nexuby.nexauctionhouse.gui.PreviewGui;
import net.nexuby.nexauctionhouse.gui.ThemeSelectGui;
import net.nexuby.nexauctionhouse.manager.AuctionManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.io.IOException;
import java.nio.file.Path;
import net.nexuby.nexauctionhouse.util.MiniText;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import java.util.regex.Pattern;
import java.util.regex.MatchResult;
import java.util.Set;
import java.util.Locale;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Things a server owner can change, and mistakes that used to break the plugin. */
class CustomizationIntegrationTest extends MockPluginTestSupport {

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Inventory top(PlayerMock player) {
        return player.getOpenInventory().getTopInventory();
    }

    private static void click(PlayerMock player, int slot) {
        player.simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, slot);
    }

    private PlayerMock sellerWith(ItemStack item) {
        PlayerMock player = server.addPlayer("Seller");
        player.getInventory().setItemInMainHand(item);
        return player;
    }

    @Test
    void bundledMainMenuShowsTheBulkSellButton() {
        PlayerMock player = server.addPlayer("Viewer");
        new MainMenu(plugin, player).open();
        assertEquals(Material.CHEST, top(player).getItem(52).getType());
    }

    @Test
    void theMainMenuLeadsToTheItemsToCollect() {
        PlayerMock player = server.addPlayer("Viewer");
        new MainMenu(plugin, player).open();
        click(player, 46);
        assertInstanceOf(ExpiredGui.class, top(player).getHolder());
    }

    @Test
    void mistakesInAMenuFileDoNotKeepItClosed() {
        PlayerMock player = server.addPlayer("Viewer");
        var config = plugin.getGuiConfig().getGui("main-menu");
        config.set("size", 50);
        config.set("buttons.close.slot", 99);
        config.set("buttons.refresh.material", "NOT_A_THING");
        config.set("item-slots", List.of(0, 1, 200));
        config.set("title", "§cOld <bold>Title");

        new MainMenu(plugin, player).open();

        assertEquals(54, top(player).getSize());
        assertEquals(Material.STONE, top(player).getItem(49).getType());
        assertEquals("Old Title", plain(player.getOpenInventory().title()));
    }

    @Test
    void buttonsSupportGlowAmountAndModels() {
        PlayerMock player = server.addPlayer("Viewer");
        var config = plugin.getGuiConfig().getGui("main-menu");
        config.set("buttons.refresh.glow", true);
        config.set("buttons.refresh.amount", 5);
        config.set("buttons.refresh.custom-model-data", 1001);

        new MainMenu(plugin, player).open();

        ItemStack refresh = top(player).getItem(49);
        assertEquals(5, refresh.getAmount());
        assertTrue(refresh.getItemMeta().getEnchantmentGlintOverride());
        assertEquals(1001, refresh.getItemMeta().getCustomModelData());
    }

    @Test
    void menusThatUsedToBeFixedFollowTheirFiles() {
        PlayerMock player = server.addPlayer("Admin");
        player.getInventory().setItem(3, new ItemStack(Material.EMERALD));
        player.getInventory().setItem(9, new ItemStack(Material.GOLD_INGOT));
        int id = plugin.getAuctionManager().listItem(player, new ItemStack(Material.DIAMOND), 100, "money");

        plugin.getGuiConfig().getGui("auction-edit").set("extend.slots", null);
        plugin.getGuiConfig().getGui("auction-edit").set("extend.slots.24", 17);
        new AuctionEditGui(plugin, player, plugin.getAuctionManager().getAuction(id)).open();
        assertEquals(Material.CLOCK, top(player).getItem(17).getType());
        assertEquals("Extend by 24h", plain(top(player).getItem(17).getItemMeta().displayName()));

        plugin.getGuiConfig().getGui("bulk-sell").set("title", "Sell {selected}");
        player.getInventory().setItem(4, new ItemStack(Material.BEDROCK));
        new BulkSellGui(plugin, player, 50, "money").open();
        click(player, 31);
        assertEquals("Selected: 0", plain(top(player).getItem(47).getItemMeta().lore().getFirst()));
        assertEquals("Sell 0", plain(player.getOpenInventory().title()));
        // Like the inventory itself: the hotbar below, the other rows above it
        assertEquals(Material.EMERALD, top(player).getItem(30).getType());
        assertEquals(Material.GOLD_INGOT, top(player).getItem(0).getType());

        plugin.getGuiConfig().getGui("theme-select").set("buttons.back.slot", 36);
        new ThemeSelectGui(plugin, player, null).open();
        assertEquals(Material.DARK_OAK_DOOR, top(player).getItem(36).getType());

        plugin.getGuiConfig().getGui("admin").set("item-slots", List.of(20));
        new AdminGui(plugin, player).open();
        assertEquals(Material.DIAMOND, top(player).getItem(20).getType());

        plugin.getGuiConfig().getGui("admin-stats").set("buttons.overview.material", "EMERALD_BLOCK");
        new AdminStatsGui(plugin, player).open();
        server.getScheduler().waitAsyncTasksFinished();
        server.getScheduler().performOneTick();
        assertEquals(Material.EMERALD_BLOCK, top(player).getItem(11).getType());

        plugin.getGuiConfig().getGui("blacklist").set("lists.materials.slot", 10);
        new BlacklistGui(plugin, player).open();
        assertEquals(Material.IRON_PICKAXE, top(player).getItem(10).getType());
    }

    /** Every row of every bundled menu mirrors around its middle, and no button hides another. */
    @Test
    void bundledMenusAreLaidOutSymmetrically() throws Exception {
        // Two versions of one button; only one of them is shown
        Set<String> alternatives = Set.of("edit-price-locked", "cancel-locked", "mode-whitelist", "close@admin-stats");
        for (String folder : List.of("gui/", "gui/tr/")) {
            for (String name : List.of("admin", "admin-stats", "auction-edit", "bid", "blacklist", "bulk-sell",
                    "bundle-create", "bundle-preview", "categories", "confirm", "expired", "favorites", "history",
                    "logs", "main-menu", "my-auctions", "notifications", "preview", "sell-confirm", "theme-select")) {
                var config = new YamlConfiguration();
                config.load(new InputStreamReader(plugin.getResource(folder + name + ".yml"), StandardCharsets.UTF_8));
                int size = config.getInt("size");
                Set<Integer> used = new HashSet<>();
                for (String key : config.getKeys(true)) {
                    if (key.startsWith("filler")) continue;
                    String last = key.substring(key.lastIndexOf('.') + 1);
                    String parent = key.contains(".") ? key.substring(0, key.lastIndexOf('.')) : "";
                    String button = parent.substring(parent.lastIndexOf('.') + 1);
                    List<Integer> slots = last.endsWith("slots") && config.isList(key) ? config.getIntegerList(key)
                            : config.isInt(key) && (last.endsWith("slot") || button.equals("slots"))
                            ? List.of(config.getInt(key)) : List.of();
                    if (alternatives.contains(button) || alternatives.contains(button + "@" + name)) continue;
                    for (int slot : slots) {
                        assertTrue(slot >= 0 && slot < size, folder + name + " " + key + " is outside the menu");
                        // The preview shows different things for a book, a piece of armour and a shulker box
                        assertTrue(used.add(slot) || name.equals("preview"), folder + name + " " + key + " covers another slot");
                    }
                }
                for (int slot : used) {
                    int mirrored = slot / 9 * 9 + 8 - slot % 9;
                    assertTrue(used.contains(mirrored), folder + name + ": slot " + slot + " has no counterpart at " + mirrored);
                }
            }
        }
    }

    @Test
    void aShulkerPreviewShowsAllOfItsItemsInTheirPlaces() {
        PlayerMock player = server.addPlayer("Viewer");
        ItemStack box = new ItemStack(Material.SHULKER_BOX);
        box.editMeta(BlockStateMeta.class, meta -> {
            ShulkerBox state = (ShulkerBox) meta.getBlockState();
            state.getInventory().setItem(0, new ItemStack(Material.DIAMOND));
            state.getInventory().setItem(26, new ItemStack(Material.DIRT));
            meta.setBlockState(state);
        });
        new PreviewGui(plugin, player, box, null).open();
        assertEquals(Material.DIAMOND, top(player).getItem(18).getType());
        assertNull(top(player).getItem(19), "An empty place stays empty");
        assertEquals(Material.DIRT, top(player).getItem(44).getType());
        assertEquals(Material.CHEST, top(player).getItem(49).getType());
    }

    @Test
    void clickingTheDyeBelowASettingChangesIt() {
        PlayerMock player = server.addPlayer("Viewer");
        new NotificationSettingsGui(plugin, player, null).open();
        assertEquals(Material.LIME_DYE, top(player).getItem(21).getType());
        click(player, 21);
        assertEquals(Material.GRAY_DYE, top(player).getItem(21).getType());
        assertFalse(plugin.getNotificationManager().getSettings(player.getUniqueId()).isBidNotifications());
    }

    @Test
    void themeTitleColourAppliesToTitlesWithoutTheirOwn() {
        PlayerMock player = server.addPlayer("Viewer");
        plugin.getThemeManager().setPlayerTheme(player.getUniqueId(), "nether");
        new MainMenu(plugin, player).open();
        assertEquals(net.kyori.adventure.text.format.NamedTextColor.DARK_RED,
                player.getOpenInventory().title().color());
    }

    @Test
    void bothLanguagesContainTheSameKeysInEveryFile() throws Exception {
        assertEquals(bundled("lang/en.yml").getKeys(true), bundled("lang/tr.yml").getKeys(true));
        for (String menu : GuiConfig.MENUS) {
            assertEquals(bundled("gui/" + menu + ".yml").getKeys(true),
                    bundled("gui/tr/" + menu + ".yml").getKeys(true), menu);
        }
    }

    private YamlConfiguration bundled(String path) throws Exception {
        try (var stream = plugin.getResource(path)) {
            assertNotNull(stream, path);
            return YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
    }

    @Test
    void turkishServersGetTurkishMenusAndABrokenFileFallsBack() throws Exception {
        File guiFolder = new File(plugin.getDataFolder(), "gui");
        Files.delete(new File(guiFolder, "main-menu.yml").toPath());
        Files.writeString(new File(guiFolder, "bid.yml").toPath(), "title: \"unclosed\nsize: [");
        plugin.getConfig().set("general.language", "tr");

        plugin.getGuiConfig().load();

        assertEquals("Müzayede", plugin.getGuiConfig().getGui("main-menu").getString("title"));
        assertTrue(plugin.getGuiConfig().getGui("bid").contains("buttons.bid"));
    }

    @Test
    void currencyFormatAndNumberStyleAreConfigurable() {
        plugin.getConfig().set("general.number-locale", "tr-TR");
        plugin.getConfig().set("economy.providers.vault.format", "{amount} TL");
        plugin.getEconomyManager().reload();
        assertEquals("1.500,50 TL", plugin.getEconomyManager().format(1500.5, "money"));
    }

    @Test
    void confirmingASaleTakesTheItemAndCancellingLeavesIt() {
        PlayerMock player = sellerWith(new ItemStack(Material.DIAMOND_SWORD));

        server.dispatchCommand(player, "ah sell 1.000");
        click(player, 15);
        assertEquals(Material.DIAMOND_SWORD, player.getInventory().getItemInMainHand().getType());
        assertTrue(plugin.getAuctionManager().getActiveAuctionsList().isEmpty());

        waitForCooldown();
        server.dispatchCommand(player, "ah sell 1.000");
        click(player, 11);
        assertTrue(player.getInventory().getItemInMainHand().getType().isAir());
        assertEquals(1000, plugin.getAuctionManager().getActiveAuctionsList().iterator().next().getPrice(), 0.001);
    }

    @Test
    void aSwappedItemIsNotSoldAndNothingIsLost() {
        PlayerMock player = sellerWith(new ItemStack(Material.DIAMOND_SWORD));
        server.dispatchCommand(player, "ah sell 100");
        player.getInventory().setItemInMainHand(new ItemStack(Material.NETHERITE_BLOCK));
        click(player, 11);
        assertEquals(Material.NETHERITE_BLOCK, player.getInventory().getItemInMainHand().getType());
        assertTrue(plugin.getAuctionManager().getActiveAuctionsList().isEmpty());
    }

    @Test
    void aPriceRaisedDuringConfirmationMustBeConfirmedAgain() {
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock buyer = server.addPlayer("Buyer");
        setBalance(buyer, 10_000);
        AuctionManager manager = plugin.getAuctionManager();
        int id = manager.listItem(seller, new ItemStack(Material.DIAMOND), 100, "money");

        new ConfirmGui(plugin, buyer, manager.getAuction(id)).open();
        assertTrue(manager.updatePrice(seller, id, 9_000));
        click(buyer, 11);
        assertEquals(10_000, balanceOf(buyer), 0.001);
        assertNotNull(manager.getAuction(id));

        waitForCooldown();
        click(buyer, 11);
        assertEquals(1_000, balanceOf(buyer), 0.001);
        assertTrue(buyer.getInventory().contains(Material.DIAMOND));
    }

    @Test
    void blockedItemsCannotHideInContainersBooksOrWhitelistMode() {
        AuctionManager manager = plugin.getAuctionManager();
        var config = plugin.getConfig();
        config.set("blacklist.nbt-tags", List.of("not a tag", "prison:pickaxe"));
        config.set("blacklist.enchantments", List.of("mending"));
        config.set("blacklist.materials", List.of("bedrock"));

        ItemStack pickaxe = new ItemStack(Material.DIAMOND_PICKAXE);
        pickaxe.editMeta(meta -> meta.getPersistentDataContainer()
                .set(new NamespacedKey("prison", "pickaxe"), PersistentDataType.BYTE, (byte) 1));
        assertTrue(manager.isBlacklisted(pickaxe));
        assertTrue(manager.isBlacklisted(new ItemStack(Material.BEDROCK)));

        ItemStack box = new ItemStack(Material.SHULKER_BOX);
        box.editMeta(BlockStateMeta.class, meta -> {
            ShulkerBox state = (ShulkerBox) meta.getBlockState();
            state.getInventory().setItem(0, pickaxe);
            meta.setBlockState(state);
        });
        assertTrue(manager.isBlacklisted(box));
        assertFalse(manager.isBlacklisted(new ItemStack(Material.SHULKER_BOX)));

        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        book.editMeta(EnchantmentStorageMeta.class, meta -> meta.addStoredEnchant(Enchantment.MENDING, 1, true));
        assertTrue(manager.isBlacklisted(book));

        config.set("blacklist.mode", "whitelist");
        config.set("blacklist.whitelist-materials", List.of("diamond_pickaxe"));
        assertTrue(manager.isBlacklisted(pickaxe), "The other rules still apply in whitelist mode");
        assertFalse(manager.isBlacklisted(new ItemStack(Material.DIAMOND_PICKAXE)));
    }

    @Test
    void searchAndCollectionAreClosedInDisabledWorlds() {
        PlayerMock player = server.addPlayer("Viewer");
        server.dispatchCommand(player, "ah expired");
        assertTrue(AbstractGui.hasOpenGui(player.getUniqueId()));
        player.closeInventory();
        plugin.getConfig().set("blacklist.disabled-worlds", List.of(player.getWorld().getName()));
        for (String command : List.of("ah", "ah search diamond", "ah expired", "ah favorites", "ah history")) {
            server.dispatchCommand(player, command);
            assertFalse(AbstractGui.hasOpenGui(player.getUniqueId()), command);
        }
    }

    @Test
    void collectingNeedsRoomAndOffersEveryItemOnce() {
        PlayerMock player = server.addPlayer("Viewer");
        var dao = plugin.getAuctionManager().getDao();
        dao.insertExpiredItem(player.getUniqueId(), "Viewer", new ItemStack(Material.DIAMOND, 3), "EXPIRED");
        IntStream.range(0, 36).forEach(slot -> player.getInventory().setItem(slot, new ItemStack(Material.STONE, 64)));

        new ExpiredGui(plugin, player).open();
        long before = dao.getExpiredItems(player.getUniqueId()).getFirst().getCreatedAt();
        click(player, 49);
        assertEquals(1, dao.getExpiredItems(player.getUniqueId()).size());
        assertEquals(before, dao.getExpiredItems(player.getUniqueId()).getFirst().getCreatedAt());

        player.getInventory().setItem(0, null);
        waitForCooldown();
        click(player, 49);
        assertTrue(dao.getExpiredItems(player.getUniqueId()).isEmpty());
        assertTrue(player.getInventory().contains(Material.DIAMOND, 3));
    }

    @Test
    void onlyReturnedItemsAreDeletedAfterTheKeepTime() {
        PlayerMock player = server.addPlayer("Viewer");
        var dao = plugin.getAuctionManager().getDao();
        dao.insertExpiredItem(player.getUniqueId(), "Viewer", new ItemStack(Material.DIRT), "EXPIRED");
        dao.insertExpiredItem(player.getUniqueId(), "Viewer", new ItemStack(Material.DIAMOND), "PURCHASED");
        var forgotten = dao.getForgottenItems(System.currentTimeMillis() + 1_000);
        assertEquals(1, forgotten.size());
        assertEquals("EXPIRED", forgotten.getFirst().getReason());
    }

    @Test
    void averagePriceIsPerItemAndIgnoresOtherCurrencies() {
        var dao = plugin.getAuctionManager().getDao();
        PlayerMock seller = server.addPlayer("Seller");
        PlayerMock buyer = server.addPlayer("Buyer");
        dao.logTransaction(1, seller.getUniqueId(), buyer.getUniqueId(), new ItemStack(Material.DIAMOND, 64), 640, 0, "SALE", "money");
        dao.logTransaction(2, seller.getUniqueId(), buyer.getUniqueId(), new ItemStack(Material.DIAMOND), 9_999, 0, "SALE", "gems");
        assertEquals(10, dao.getAveragePrice("diamond", 7), 0.001);
        assertEquals(640, dao.getPlayerTotalRevenue(seller.getUniqueId()), 0.001);
        assertEquals("gems", dao.getPlayerHistory(seller.getUniqueId(), 10).stream()
                .filter(log -> log.getPrice() == 9_999).findFirst().orElseThrow().getCurrency());
    }

    @Test
    void namesWorkOnATurkishSystem() {
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        assertEquals("Diamond Pickaxe", AuctionManager.getItemName(new ItemStack(Material.DIAMOND_PICKAXE)));
        PlayerMock player = sellerWith(new ItemStack(Material.DIAMOND));
        plugin.getConfig().set("general.confirm-sell-gui", false);
        assertTrue(server.dispatchCommand(player, "AH SELL 10 MONEY"));
        assertEquals(1, plugin.getAuctionManager().getActiveAuctionsList().size());
    }

    /** The menus ignore a second click within 200 ms. */
    private static void waitForCooldown() {
        try {
            Thread.sleep(210);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void menusFollowAChangedLanguageUnlessTheyWereEdited() throws IOException {
        Path menus = plugin.getDataFolder().toPath().resolve("gui");
        Files.writeString(menus.resolve("bid.yml"), "title: \"My own title\"\n");
        plugin.getConfigManager().getConfig().set("general.language", "tr");
        plugin.getGuiConfig().load();
        plugin.getThemeManager().load();

        assertEquals("Kategoriler", plain(MiniText.parse(plugin.getGuiConfig().getTitle("categories"))));
        assertEquals("My own title", plugin.getGuiConfig().getTitle("bid"));
        assertTrue(Files.readString(plugin.getDataFolder().toPath().resolve("themes/dark.yml")).contains("Koyu"));

        plugin.getConfigManager().getConfig().set("general.language", "en");
        plugin.getGuiConfig().load();
        assertEquals("Categories", plugin.getGuiConfig().getTitle("categories"));
    }

    @Test
    void bothLanguagesHaveTheSameTextsWithTheSamePlaceholders() {
        YamlConfiguration english = bundledLanguage("en");
        YamlConfiguration turkish = bundledLanguage("tr");
        assertEquals(english.getKeys(true), turkish.getKeys(true));
        for (String key : english.getKeys(true)) {
            // These are put into a question as they are, tags would be visible
            if (key.startsWith("blacklist.type-")) {
                assertFalse((english.getString(key) + turkish.getString(key)).contains("<"), key);
            }
            assertTrue(turkish.isConfigurationSection(key) || !turkish.getString(key).isBlank(), key);
            assertEquals(placeholders(english.getString(key)), placeholders(turkish.getString(key)), key);
        }
    }

    private static Set<String> placeholders(String text) {
        return Pattern.compile("\\{\\w+}").matcher(text).results().map(MatchResult::group).collect(Collectors.toSet());
    }

    private YamlConfiguration bundledLanguage(String language) {
        return YamlConfiguration.loadConfiguration(
                new InputStreamReader(plugin.getResource("lang/" + language + ".yml"), StandardCharsets.UTF_8));
    }
}
