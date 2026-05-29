package io.nightbeam.donutauction.hook;

import static io.nightbeam.donutauction.AuctionHousePlugin.msg;

import java.lang.reflect.Method;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public final class ReflectiveDonutCoreHook implements DonutCoreHook {

    private final Plugin plugin;
    private Method playerServiceAccessor;
    private Method playerDisplayMethod;

    public ReflectiveDonutCoreHook(Plugin plugin) {
        this.plugin = plugin;
        resolveMethods();
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public String resolveDisplayName(Player player) {
        return resolveDisplayName(player.getUniqueId(), player.getName());
    }

    @Override
    public String resolveDisplayName(UUID playerId, String fallbackName) {
        String fallback = fallbackName == null || fallbackName.isBlank() ? msg("fallback.unknown-player") : fallbackName;
        if (playerServiceAccessor == null || playerDisplayMethod == null) {
            return fallback;
        }

        try {
            Object service = playerServiceAccessor.invoke(plugin);
            Object result = playerDisplayMethod.invoke(service, playerId);
            return result == null ? fallback : String.valueOf(result);
        } catch (ReflectiveOperationException exception) {
            return fallback;
        }
    }

    private void resolveMethods() {
        try {
            Class<?> pluginClass = plugin.getClass();
            playerServiceAccessor = pluginClass.getMethod("getPlayerService");
            Class<?> serviceType = playerServiceAccessor.getReturnType();
            playerDisplayMethod = serviceType.getMethod("getDisplayName", java.util.UUID.class);
        } catch (ReflectiveOperationException ignored) {
            playerServiceAccessor = null;
            playerDisplayMethod = null;
        }
    }
}
