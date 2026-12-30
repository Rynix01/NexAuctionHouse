package net.nexuby.nexauctionhouse.listener;

import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.nexuby.nexauctionhouse.NexAuctionHouse;
import net.nexuby.nexauctionhouse.util.MiniText;
import net.nexuby.nexauctionhouse.util.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Sign;
import org.bukkit.block.TileState;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.view.AnvilView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Lets a player type a short text on a sign, in an anvil or in chat (general.search-input).
 *
 * Neither the sign nor the anvil is real. The sign is shown to this one player and never
 * placed, and nothing can be put into or taken out of the anvil.
 */
public class TextInput implements Listener {

    private record SignRequest(Location place, Consumer<String> answer) {
    }

    private static final Map<UUID, SignRequest> SIGNS = new ConcurrentHashMap<>();
    private static final Map<UUID, Consumer<String>> ANVILS = new ConcurrentHashMap<>();
    // Signs that exist only for the player came with Minecraft 1.21.5; older servers show the anvil
    private static Method openVirtualSign;

    private final NexAuctionHouse plugin;

    public TextInput(NexAuctionHouse plugin) {
        this.plugin = plugin;
        openVirtualSign = listenForSigns();
    }

    @SuppressWarnings("unchecked")
    private Method listenForSigns() {
        try {
            Class<?> event = Class.forName("io.papermc.paper.event.packet.UncheckedSignChangeEvent");
            Method player = event.getMethod("getPlayer");
            Method lines = event.getMethod("lines");
            Method open = Player.class.getMethod("openVirtualSign", Position.class, Side.class);
            Bukkit.getPluginManager().registerEvent((Class<? extends Event>) event, this, EventPriority.LOWEST,
                    (listener, fired) -> {
                        if (!event.isInstance(fired)) return;
                        try {
                            Player writer = (Player) player.invoke(fired);
                            SignRequest request = SIGNS.remove(writer.getUniqueId());
                            if (request == null) return;
                            ((Cancellable) fired).setCancelled(true);
                            onSign(writer, request, (List<Component>) lines.invoke(fired));
                        } catch (ReflectiveOperationException exception) {
                            plugin.getLogger().log(Level.WARNING, "Could not read a search from a sign", exception);
                        }
                    }, plugin);
            return open;
        } catch (ReflectiveOperationException exception) {
            return null;
        }
    }

    /**
     * Asks for a text. The answer is null when the player closed the sign or the anvil without
     * writing anything, or cancelled in chat.
     *
     * @param topic section of the language file with the texts: enter-query for the chat and
     *              short-question for the sign and the anvil
     */
    public static void ask(NexAuctionHouse plugin, Player player, String topic, Consumer<String> answer) {
        String mode = plugin.getConfigManager().getSearchInput();
        String question = plugin.getLangManager().getRaw(topic + ".short-question");
        player.closeInventory();
        if (mode.equals("sign") && openVirtualSign != null) {
            Tasks.onPlayer(plugin, player, () -> openSign(plugin, player, topic, question, answer));
        } else if (mode.equals("sign") || mode.equals("anvil")) {
            Tasks.onPlayer(plugin, player, () -> openAnvil(plugin, player, topic, question, answer));
        } else {
            ChatInputListener.ask(plugin, player, topic + ".enter-query", answer);
        }
    }

    // -- Sign --

    private static void openSign(NexAuctionHouse plugin, Player player, String topic, String question,
                                 Consumer<String> answer) {
        // Behind and below the player, where the block that turns into a sign is not seen
        Location place = player.getLocation().subtract(player.getLocation().getDirection().setY(0).multiply(2)).toBlockLocation();
        place.setY(Math.clamp(place.getY() - 3, player.getWorld().getMinHeight(), player.getWorld().getMaxHeight() - 1));
        try {
            Sign sign = (Sign) Material.OAK_SIGN.createBlockData().createBlockState();
            List<Component> lines = new ArrayList<>(List.of(Component.empty(),
                    MiniText.parse(plugin.getLangManager().getRaw("input.sign-arrows"))));
            for (String line : wrap(question)) lines.add(MiniText.parse(line));
            for (int i = 0; i < 4 && i < lines.size(); i++) sign.getSide(Side.FRONT).line(i, lines.get(i));

            player.sendBlockChange(place, sign.getBlockData());
            player.sendBlockUpdate(place, sign);
            SIGNS.put(player.getUniqueId(), new SignRequest(place, answer));
            openVirtualSign.invoke(player, Position.block(place), Side.FRONT);
        } catch (ReflectiveOperationException | RuntimeException exception) {
            SIGNS.remove(player.getUniqueId());
            plugin.getLogger().log(Level.WARNING, "Could not open a sign, asking in chat instead", exception);
            ChatInputListener.ask(plugin, player, topic + ".enter-query", answer);
        }
    }

    /** A sign fits about 15 letters on a line, so the question takes the two lines at the bottom. */
    private static List<String> wrap(String question) {
        if (question.length() <= 15) return List.of(question);
        int split = question.lastIndexOf(' ', 15);
        return split <= 0 ? List.of(question)
                : List.of(question.substring(0, split), question.substring(split + 1));
    }

    private void onSign(Player player, SignRequest request, List<Component> lines) {
        String text = PlainTextComponentSerializer.plainText().serialize(lines.getFirst()).trim();
        Tasks.onPlayer(plugin, player, () -> {
            if (request.place().getWorld().equals(player.getWorld())) {
                var block = request.place().getBlock();
                player.sendBlockChange(request.place(), block.getBlockData());
                if (block.getState() instanceof TileState state) player.sendBlockUpdate(request.place(), state);
            }
            request.answer().accept(text.isEmpty() ? null : text);
        });
    }

    // -- Anvil --

    private static void openAnvil(NexAuctionHouse plugin, Player player, String topic, String question,
                                  Consumer<String> answer) {
        InventoryView view = player.openAnvil(null, true);
        if (view == null) { // another plugin does not allow it
            ChatInputListener.ask(plugin, player, topic + ".enter-query", answer);
            return;
        }
        ANVILS.put(player.getUniqueId(), answer);
        view.setTitle(LegacyComponentSerializer.legacySection().serialize(MiniText.parse(question)));
        // Its name is what the text field starts with, so it has an empty one
        ItemStack paper = new ItemStack(Material.PAPER);
        paper.editMeta(meta -> meta.displayName(Component.empty()));
        view.getTopInventory().setItem(0, paper);
    }

    private static boolean isInput(InventoryView view) {
        return view.getTopInventory().getType() == InventoryType.ANVIL
                && ANVILS.containsKey(view.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepare(PrepareAnvilEvent event) {
        if (!isInput(event.getView())) return;
        String text = event.getView().getRenameText();
        if (text == null || text.isBlank()) {
            event.setResult(null);
            return;
        }
        ItemStack result = new ItemStack(Material.LIME_DYE);
        result.editMeta(meta -> meta.displayName(MiniText.parse(
                plugin.getLangManager().getRaw("input.anvil-button", "{text}", MiniText.escape(text)))));
        event.setResult(result);
        event.getView().setRepairCost(0);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        if (!isInput(event.getView())) return;
        event.setCancelled(true);
        if (event.getRawSlot() != 2 || !(event.getView() instanceof AnvilView anvil)) return;
        String text = anvil.getRenameText();
        if (text == null || text.isBlank()) return;

        Player player = (Player) event.getWhoClicked();
        Consumer<String> answer = ANVILS.remove(player.getUniqueId());
        event.getView().getTopInventory().clear();
        Tasks.onPlayer(plugin, player, () -> {
            player.closeInventory();
            answer.accept(text.trim());
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (isInput(event.getView())) event.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!isInput(event.getView())) return;
        // The server hands back what is left in an anvil; this paper belongs to nobody
        event.getView().getTopInventory().clear();
        Player player = (Player) event.getPlayer();
        Consumer<String> answer = ANVILS.remove(player.getUniqueId());
        Tasks.onPlayer(plugin, player, () -> answer.accept(null));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        SIGNS.remove(event.getPlayer().getUniqueId());
        ANVILS.remove(event.getPlayer().getUniqueId());
    }
}
