package net.nexuby.nexauctionhouse.util;

import net.nexuby.nexauctionhouse.NexAuctionHouse;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Writes numbers the way general.number-locale asks for, in every menu and message. */
public final class Numbers {

    private Numbers() {
    }

    public static Locale locale() {
        NexAuctionHouse plugin = NexAuctionHouse.getInstance();
        String tag = plugin == null || plugin.getConfigManager() == null
                ? "" : plugin.getConfigManager().getNumberLocale();
        Locale locale = Locale.forLanguageTag(tag.replace('_', '-'));
        return locale.getLanguage().isEmpty() ? Locale.US : locale;
    }

    /** An amount of money: 1000 -> "1,000", 1234.5 -> "1,234.50". */
    public static String money(double value) {
        return format(value, Math.rint(value * 100) % 100 == 0 ? "#,##0" : "#,##0.00");
    }

    /** 10 -> "10", 7.5 -> "7.5" (or "7,5"). */
    public static String format(double value) {
        return format(value, "#,##0.##");
    }

    public static String format(double value, String pattern) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(locale());
        try {
            return new DecimalFormat(pattern, symbols).format(value);
        } catch (IllegalArgumentException exception) {
            return new DecimalFormat("#,##0.##", symbols).format(value);
        }
    }

    /** "10%", or "%10" in Turkish. */
    public static String percent(double value) {
        return locale().getLanguage().equals("tr") ? "%" + format(value) : format(value) + "%";
    }
}
