package io.nightbeam.donutauction.command;

import static io.nightbeam.donutauction.AuctionHousePlugin.msg;

import io.nightbeam.donutauction.AuctionHousePlugin;
import io.nightbeam.donutauction.gui.GuiManager;
import io.nightbeam.donutauction.service.AuctionService;
import java.util.List;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public final class AuctionCommand implements CommandExecutor, TabCompleter {

    private final AuctionHousePlugin plugin;
    private final AuctionService auctionService;
    private final GuiManager guiManager;

    public AuctionCommand(AuctionHousePlugin plugin, AuctionService auctionService, GuiManager guiManager) {
        this.plugin = plugin;
        this.auctionService = auctionService;
        this.guiManager = guiManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(msg("command.player-only"));
            return true;
        }

        if (!player.hasPermission("donutcore.auction.use")) {
            plugin.messages().send(player, msg("command.no-permission"));
            return true;
        }

        if (args.length == 0) {
            guiManager.openAuctionHouse(player);
            return true;
        }

        if (args[0].equalsIgnoreCase("sell")) {
            if (!player.hasPermission("donutcore.auction.sell")) {
                plugin.messages().send(player, msg("command.no-permission-sell"));
                return true;
            }
            if (args.length < 2) {
                plugin.messages().send(player, msg("command.usage-sell"));
                return true;
            }
            double price;
            try {
                price = Double.parseDouble(args[1]);
            } catch (NumberFormatException exception) {
                plugin.messages().send(player, msg("command.invalid-price"));
                return true;
            }

            ItemStack itemInHand = player.getInventory().getItemInMainHand();
            auctionService.createAuction(player, itemInHand, price).thenAccept(result -> plugin.schedulerAdapter().runEntity(player, () -> {
                plugin.messages().send(player, result.message());
                if (result.success()) {
                    guiManager.openPlayerItems(player);
                }
            }));
            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            if (!player.hasPermission("donutcore.auction.admin")) {
                plugin.messages().send(player, msg("command.no-permission-reload"));
                return true;
            }

            plugin.reloadConfig();
            plugin.applyConfigDefaults();
            plugin.messages().send(player, msg("command.config-reloaded"));
            return true;
        }

        if (args[0].equalsIgnoreCase("cancel")) {
            guiManager.openPlayerItems(player);
            return true;
        }

        guiManager.openAuctionHouse(player);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("sell", "cancel", "reload").stream().filter(value -> value.startsWith(args[0].toLowerCase())).toList();
        }
        return List.of();
    }
}
