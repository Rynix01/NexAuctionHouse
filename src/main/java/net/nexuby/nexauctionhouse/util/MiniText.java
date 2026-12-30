package net.nexuby.nexauctionhouse.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns configured text into components.
 *
 * MiniMessage refuses any text that contains the old section sign and throws, which used to
 * keep a whole menu from opening because one item name or one economy plugin's price
 * ("§a$10") carried an old colour code. Those codes are translated to tags first.
 */
public final class MiniText {

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final Pattern LEGACY_HEX = Pattern.compile("§x((?:§[0-9a-fA-F]){6})");
    private static final Pattern LEGACY_CODE = Pattern.compile("§([0-9a-fk-orA-FK-OR])");
    private static final Pattern TRANSLATION = Pattern.compile("<lang:[a-z0-9_./-]+>");
    private static final Map<Character, String> TAGS = Map.ofEntries(
            Map.entry('0', "black"), Map.entry('1', "dark_blue"), Map.entry('2', "dark_green"),
            Map.entry('3', "dark_aqua"), Map.entry('4', "dark_red"), Map.entry('5', "dark_purple"),
            Map.entry('6', "gold"), Map.entry('7', "gray"), Map.entry('8', "dark_gray"),
            Map.entry('9', "blue"), Map.entry('a', "green"), Map.entry('b', "aqua"),
            Map.entry('c', "red"), Map.entry('d', "light_purple"), Map.entry('e', "yellow"),
            Map.entry('f', "white"), Map.entry('k', "obfuscated"), Map.entry('l', "bold"),
            Map.entry('m', "strikethrough"), Map.entry('n', "underlined"), Map.entry('o', "italic"),
            Map.entry('r', "reset"));

    private MiniText() {
    }

    /** Parses text for a menu title, item name or lore line, without the default italics. */
    public static Component parse(String text) {
        Component component;
        try {
            component = MINI.deserialize(legacyToTags(text));
        } catch (RuntimeException exception) {
            component = Component.text(text);
        }
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Makes text that comes from players safe to place inside a MiniMessage template. */
    public static String escape(String text) {
        return MINI.escapeTags(stripLegacy(text));
    }

    /** True for "<lang:item.minecraft.diamond>", the form in which unnamed items are passed on. */
    public static boolean isTranslation(String text) {
        return TRANSLATION.matcher(text).matches();
    }

    /** Item names for menus: names given by players are escaped, translation tags are kept. */
    public static String escapeLabel(String label) {
        return isTranslation(label) ? label : escape(label);
    }

    public static String legacyToTags(String text) {
        if (text == null) return "";
        if (text.indexOf('§') < 0) return text;

        String result = LEGACY_HEX.matcher(text)
                .replaceAll(match -> "<#" + match.group(1).replace("§", "") + ">");
        Matcher codes = LEGACY_CODE.matcher(result);
        result = codes.replaceAll(match ->
                "<" + TAGS.get(match.group(1).toLowerCase(Locale.ROOT).charAt(0)) + ">");
        return result.replace("§", "");
    }

    public static String stripLegacy(String text) {
        if (text == null) return "";
        if (text.indexOf('§') < 0) return text;
        return LEGACY_CODE.matcher(text.replaceAll("§[xX]", "")).replaceAll("").replace("§", "");
    }
}
