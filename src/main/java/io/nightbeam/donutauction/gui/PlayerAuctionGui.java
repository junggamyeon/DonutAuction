package io.nightbeam.donutauction.gui;

import static io.nightbeam.donutauction.AuctionHousePlugin.msg;

import io.nightbeam.donutauction.model.AuctionListing;
import io.nightbeam.donutauction.model.AuctionStatus;
import io.nightbeam.donutauction.service.ActionResult;
import io.nightbeam.donutauction.service.AuctionService;
import io.nightbeam.donutauction.util.ItemBuilder;
import io.nightbeam.donutauction.util.TimeUtil;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

public final class PlayerAuctionGui extends BaseGui {

    private final GuiManager guiManager;
    private final AuctionService auctionService;
    private final Map<Integer, UUID> slotMappings = new HashMap<>();
    private int page;

    public PlayerAuctionGui(GuiManager guiManager, AuctionService auctionService, int page) {
        this.guiManager = guiManager;
        this.auctionService = auctionService;
        this.page = Math.max(1, page);
    }

    @Override
    public Inventory render(Player player) {
        Inventory inventory = attach(Bukkit.createInventory(this, 54, Component.text(msg("gui.player-items-title"))));
        slotMappings.clear();

        List<AuctionListing> listings = auctionService.getPlayerAuctions(player.getUniqueId());
        int totalPages = Math.max(1, (int) Math.ceil(listings.size() / 45.0D));
        page = Math.min(page, totalPages);
        guiManager.setPlayerItemsPage(player.getUniqueId(), page);
        int from = (page - 1) * 45;
        int to = Math.min(listings.size(), from + 45);
        long now = System.currentTimeMillis();

        for (int slot = 0; slot < to - from; slot++) {
            AuctionListing listing = listings.get(from + slot);
            inventory.setItem(slot, buildItem(listing, now));
            slotMappings.put(slot, listing.auctionId());
        }

        inventory.setItem(45, ItemBuilder.of(Material.ARROW)
                .name(Component.text(msg("buttons.previous-page"), NamedTextColor.WHITE))
                .lore(Component.text(page > 1 ? msg("buttons.previous-page-lore") : msg("buttons.previous-page-none"), NamedTextColor.GRAY))
                .build());
        inventory.setItem(49, ItemBuilder.of(Material.CHEST)
                .name(Component.text(msg("buttons.back-to-auction"), NamedTextColor.WHITE))
                .lore(Component.text(msg("buttons.back-to-auction-lore"), NamedTextColor.GRAY))
                .build());
        inventory.setItem(53, ItemBuilder.of(Material.ARROW)
                .name(Component.text(msg("buttons.next-page"), NamedTextColor.WHITE))
                .lore(Component.text(page < totalPages ? msg("buttons.next-page-lore") : msg("buttons.next-page-none"), NamedTextColor.GRAY))
                .build());
        return inventory;
    }

    @Override
    public void handleClick(Player player, InventoryClickEvent event) {
        if (event.getClickedInventory() == null || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }

        int slot = event.getSlot();
        if (slotMappings.containsKey(slot)) {
            UUID auctionId = slotMappings.get(slot);
            auctionService.findListing(auctionId).ifPresent(listing -> {
                if (listing.status() == AuctionStatus.ACTIVE) {
                    auctionService.cancelAuction(player, auctionId).thenAccept(result -> sendAndRefresh(player, result));
                } else {
                    auctionService.collectSellerProceeds(player, auctionId).thenAccept(result -> sendAndRefresh(player, result));
                }
            });
            return;
        }

        if (slot == 45 && page > 1) {
            page--;
            guiManager.setPlayerItemsPage(player.getUniqueId(), page);
            guiManager.openPlayerItems(player);
            return;
        }
        if (slot == 49) {
            guiManager.openAuctionHouse(player);
            return;
        }
        if (slot == 53) {
            page++;
            guiManager.setPlayerItemsPage(player.getUniqueId(), page);
            guiManager.openPlayerItems(player);
        }
    }

    private ItemStack buildItem(AuctionListing listing, long now) {
        ItemStack display = listing.item().clone();
        display.editMeta(meta -> meta.lore(List.of(
            Component.text(msg("player-listing-lore.price", "{0}", auctionService.formatPrice(listing.price())), NamedTextColor.GRAY),
                Component.text(msg("player-listing-lore.time-remaining", "{0}", TimeUtil.formatDuration(listing.expirationTime() - now)), NamedTextColor.GRAY),
                Component.text(msg("player-listing-lore.status", "{0}", humanStatus(listing.status())), colorForStatus(listing.status())),
                Component.text(actionLine(listing), NamedTextColor.GREEN)
        )));
        return display;
    }

    private NamedTextColor colorForStatus(AuctionStatus status) {
        return switch (status) {
            case ACTIVE -> NamedTextColor.WHITE;
            case SOLD -> NamedTextColor.GREEN;
            case EXPIRED, CANCELLED -> NamedTextColor.RED;
        };
    }

    private String humanStatus(AuctionStatus status) {
        return switch (status) {
            case ACTIVE -> msg("status.active");
            case SOLD -> msg("status.sold");
            case EXPIRED -> msg("status.expired");
            case CANCELLED -> msg("status.cancelled");
        };
    }

    private String actionLine(AuctionListing listing) {
        return switch (listing.status()) {
            case ACTIVE -> msg("actions.click-cancel");
            case SOLD -> listing.sellerClaimed() ? msg("actions.already-collected") : msg("actions.click-collect-proceeds");
            case EXPIRED, CANCELLED -> listing.sellerClaimed() ? msg("actions.already-collected") : msg("actions.click-reclaim");
        };
    }

    private void sendAndRefresh(Player player, ActionResult result) {
        guiManager.plugin().schedulerAdapter().runEntity(player, () -> {
            guiManager.plugin().messages().send(player, result.message());
            guiManager.openPlayerItems(player);
        });
    }
}
