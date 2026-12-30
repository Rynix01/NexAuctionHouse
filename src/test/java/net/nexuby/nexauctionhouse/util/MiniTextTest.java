package net.nexuby.nexauctionhouse.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MiniTextTest {

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void oldColourCodesDoNotBreakAMenu() {
        Component price = MiniText.parse("<gray>Price: §a$10");
        assertEquals("Price: $10", plain(price));
        assertEquals(NamedTextColor.GREEN, price.children().getFirst().color());
        assertEquals("Hex", plain(MiniText.parse("§x§a§b§c§d§e§fHex")));
    }

    @Test
    void namesGivenByPlayersStayText() {
        assertEquals("<red>Sword", plain(MiniText.parse("<gold>" + MiniText.escape("<red>Sword"))));
        assertEquals("Sword", plain(MiniText.parse(MiniText.escape("§cSword"))));
    }

    @Test
    void translationTagsAreKept() {
        assertEquals("<lang:item.minecraft.diamond>", MiniText.escapeLabel("<lang:item.minecraft.diamond>"));
        assertEquals("\\<red>x", MiniText.escapeLabel("<red>x"));
    }
}
