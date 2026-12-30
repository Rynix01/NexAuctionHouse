package net.nexuby.nexauctionhouse.model;

import java.util.List;
import java.util.Locale;

/** The kinds of entries /ah admin logs can show. */
public enum LogFilter {

    ALL,
    LISTED("LIST", "LIST_AUCTION", "LIST_BUNDLE", "AUTO_RELIST", "PRICE_UPDATE", "EXTEND"),
    SOLD("SALE", "AUCTION_COMPLETE", "BID"),
    REMOVED("CANCEL", "ADMIN_CANCEL", "EXPIRE", "DELETE"),
    TAKEN("COLLECT", "TAKE");

    private final List<String> actions;

    LogFilter(String... actions) {
        this.actions = List.of(actions);
    }

    /** The logged actions this shows; empty means every action. */
    public List<String> actions() {
        return actions;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public LogFilter next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public LogFilter previous() {
        return values()[(ordinal() + values().length - 1) % values().length];
    }
}
