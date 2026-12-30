package net.nexuby.nexauctionhouse.util;

import net.nexuby.nexauctionhouse.NexAuctionHouse;

/**
 * Formats time durations into human readable strings using the language config.
 */
public final class TimeUtil {

    private TimeUtil() {
    }

    /**
     * Formats milliseconds into a short readable string like "23h 15m".
     * Three days and more are written in days, less than a minute in seconds.
     */
    public static String formatDuration(long millis) {
        if (millis <= 0) return raw("time.expired", 0);

        long seconds = Math.max(1, millis / 1000);
        long minutes = seconds / 60;
        long hours = minutes / 60;

        if (hours >= 72) return join(raw("time.days", hours / 24), hours % 24 == 0 ? "" : raw("time.hours", hours % 24));
        if (hours > 0) return join(raw("time.hours", hours), minutes % 60 == 0 ? "" : raw("time.minutes", minutes % 60));
        if (minutes > 0) return raw("time.minutes", minutes);
        return raw("time.seconds", seconds);
    }

    private static String join(String first, String second) {
        return second.isEmpty() ? first : first + " " + second;
    }

    private static String raw(String key, long value) {
        return NexAuctionHouse.getInstance().getLangManager().getRaw(key, "{value}", String.valueOf(value));
    }
}
