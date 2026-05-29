package io.nightbeam.donutauction.hook;

import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

public interface DonutCoreHook {

    boolean isAvailable();

    default String resolveDisplayName(Player player) {
        return resolveDisplayName(player.getUniqueId(), player.getName());
    }

    String resolveDisplayName(UUID playerId, String fallbackName);

    default Component menuPrefix() {
        return Component.empty();
    }
}
