package io.nightbeam.donutauction.hook;

import static io.nightbeam.donutauction.AuctionHousePlugin.msg;

import java.util.UUID;
import org.bukkit.entity.Player;

public final class NoopDonutCoreHook implements DonutCoreHook {

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public String resolveDisplayName(Player player) {
        return DonutCoreHook.super.resolveDisplayName(player);
    }

    @Override
    public String resolveDisplayName(UUID playerId, String fallbackName) {
        return fallbackName == null || fallbackName.isBlank() ? msg("fallback.unknown-player") : fallbackName;
    }
}
