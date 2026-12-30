package net.nexuby.nexauctionhouse.util;

import java.util.Locale;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the prices players type.
 *
 * Double.parseDouble turned "1.000" into 1, so a player who writes a thousand the way half
 * the world does listed the item for a thousandth of the price. It also accepted "NaN".
 */
public final class AmountParser {

    private static final Pattern AMOUNT = Pattern.compile("(\\d[\\d.,]*)([kmb]?)");

    private AmountParser() {
    }

    /** Accepts 1500, 1.500, 1,500, 1500.50, 1.500,50, 1,5k and 2m. */
    public static OptionalDouble parse(String input) {
        if (input == null) return OptionalDouble.empty();
        Matcher matcher = AMOUNT.matcher(input.trim().toLowerCase(Locale.ROOT).replace(" ", ""));
        if (!matcher.matches()) return OptionalDouble.empty();

        String number = normalize(matcher.group(1), !matcher.group(2).isEmpty());
        if (number == null) return OptionalDouble.empty();

        double multiplier = switch (matcher.group(2)) {
            case "k" -> 1_000d;
            case "m" -> 1_000_000d;
            case "b" -> 1_000_000_000d;
            default -> 1d;
        };
        double value = Double.parseDouble(number) * multiplier;
        if (!Double.isFinite(value)) return OptionalDouble.empty();
        return OptionalDouble.of(Math.round(value * 100.0) / 100.0);
    }

    private static String normalize(String number, boolean hasSuffix) {
        int dot = number.lastIndexOf('.');
        int comma = number.lastIndexOf(',');

        if (dot >= 0 && comma >= 0) {
            char decimal = dot > comma ? '.' : ',';
            char group = decimal == '.' ? ',' : '.';
            int split = Math.max(dot, comma);
            String whole = number.substring(0, split);
            if (whole.indexOf(decimal) >= 0 || !isGrouped(whole, group)) return null;
            String fraction = number.substring(split + 1);
            return whole.replace(String.valueOf(group), "") + "." + (fraction.isEmpty() ? "0" : fraction);
        }
        if (dot < 0 && comma < 0) return number;

        char separator = dot >= 0 ? '.' : ',';
        // "1.000" is a thousand, "0.125" and "1.250k" are not.
        if (!hasSuffix && !number.startsWith("0") && isGrouped(number, separator)) {
            return number.replace(String.valueOf(separator), "");
        }
        if (number.indexOf(separator) != number.lastIndexOf(separator)) return null;
        String decimal = number.replace(separator, '.');
        return decimal.endsWith(".") ? decimal + "0" : decimal;
    }

    private static boolean isGrouped(String number, char separator) {
        String quoted = Pattern.quote(String.valueOf(separator));
        return number.matches("\\d{1,3}(" + quoted + "\\d{3})+") || number.matches("\\d+") ;
    }
}
