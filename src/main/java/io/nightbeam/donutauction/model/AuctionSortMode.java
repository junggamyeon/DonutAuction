package io.nightbeam.donutauction.model;

import static io.nightbeam.donutauction.AuctionHousePlugin.msg;

import java.util.Comparator;

public enum AuctionSortMode {
    HIGHEST_PRICE("sort-mode.highest-price", Comparator.comparingDouble(AuctionListing::price).reversed()),
    LOWEST_PRICE("sort-mode.lowest-price", Comparator.comparingDouble(AuctionListing::price)),
    LATEST("sort-mode.latest", Comparator.comparingLong(AuctionListing::expirationTime)),
    RECENTLY_LISTED("sort-mode.recently-listed", Comparator.comparingLong(AuctionListing::listingTime).reversed());

    private final String messageKey;
    private final Comparator<AuctionListing> comparator;

    AuctionSortMode(String messageKey, Comparator<AuctionListing> comparator) {
        this.messageKey = messageKey;
        this.comparator = comparator;
    }

    public String displayName() {
        return msg(messageKey);
    }

    public Comparator<AuctionListing> comparator() {
        return comparator;
    }

    public AuctionSortMode next() {
        AuctionSortMode[] values = values();
        return values[(ordinal() + 1) % values.length];
    }
}
