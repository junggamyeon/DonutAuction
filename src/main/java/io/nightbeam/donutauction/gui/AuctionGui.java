package io.nightbeam.donutauction.gui;

import static io.nightbeam.donutauction.AuctionHousePlugin.msg;

import io.nightbeam.donutauction.hook.DonutCoreHook;
import io.nightbeam.donutauction.model.AuctionBrowseRequest;
import io.nightbeam.donutauction.model.AuctionListing;
import io.nightbeam.donutauction.model.AuctionPage;
import io.nightbeam.donutauction.model.PlayerAuctionSession;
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
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

public final class AuctionGui extends BaseGui {

    private final GuiManager guiManager;
    private final AuctionService auctionService;
    private final DonutCoreHook donutCoreHook;
    private final PlayerAuctionSession session;
    private final Map<Integer, UUID> slotMappings = new HashMap<>();

    public AuctionGui(GuiManager guiManager, AuctionService auctionService, DonutCoreHook donutCoreHook, PlayerAuctionSession session) {
        this.guiManager = guiManager;
        this.auctionService = auctionService;
        this.donutCoreHook = donutCoreHook;
        this.session = session;
    }

    @Override
    public Inventory render(Player player) {
        Inventory inventory = attach(Bukkit.createInventory(this, 54, Component.text(msg("gui.auction-title"))));
        slotMappings.clear();

        AuctionBrowseRequest request = session.request();
        AuctionPage page = auctionService.browse(request);
        List<AuctionListing> listings = page.listings();
        long now = System.currentTimeMillis();

        for (int slot = 0; slot < Math.min(45, listings.size()); slot++) {
            AuctionListing listing = listings.get(slot);
            inventory.setItem(slot, buildListingItem(listing, now));
            slotMappings.put(slot, listing.auctionId());
        }

        // bottom row controls repositioned per user request
        inventory.setItem(47, ItemBuilder.of(Material.CAULDRON)
                .name(Component.text(msg("buttons.price-sort"), NamedTextColor.WHITE))
                .lore(
                        Component.text(msg("buttons.price-sort-current", "{0}", request.sortMode().displayName()), NamedTextColor.GRAY),
                        Component.text(msg("buttons.price-sort-click"), NamedTextColor.DARK_GRAY)
                )
                .build());

        inventory.setItem(48, ItemBuilder.of(Material.HOPPER)
                .name(Component.text(msg("buttons.filter"), NamedTextColor.WHITE))
                .lore(
                        Component.text(msg("buttons.filter-current", "{0}", request.filterCategory().displayName()), NamedTextColor.GRAY),
                        Component.text(msg("buttons.filter-click"), NamedTextColor.DARK_GRAY)
                )
                .build());

        inventory.setItem(49, ItemBuilder.of(Material.ANVIL)
                .name(Component.text(msg("buttons.refresh"), NamedTextColor.WHITE))
                .lore(Component.text(msg("buttons.refresh-lore"), NamedTextColor.GRAY))
                .build());

        inventory.setItem(50, ItemBuilder.of(Material.OAK_SIGN)
                .name(Component.text(msg("buttons.search"), NamedTextColor.WHITE))
                .lore(
                        Component.text(request.searchTerm().isBlank() ? msg("buttons.search-current-none") : msg("buttons.search-current", "{0}", request.searchTerm()), NamedTextColor.GRAY),
                        Component.text(msg("buttons.search-click"), NamedTextColor.DARK_GRAY)
                )
                .build());

        inventory.setItem(51, ItemBuilder.of(Material.CHEST)
                .name(Component.text(msg("buttons.your-items"), NamedTextColor.WHITE))
                .lore(Component.text(msg("buttons.your-items-lore"), NamedTextColor.GRAY))
                .build());

        // slot 53 is still next page arrow
        inventory.setItem(53, ItemBuilder.of(Material.ARROW)
                .name(Component.text(msg("buttons.next-page"), NamedTextColor.WHITE))
                .lore(Component.text(page.hasNextPage() ? msg("buttons.next-page-lore") : msg("buttons.next-page-none"), NamedTextColor.GRAY))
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
            auctionService.purchaseAuction(player, auctionId).thenAccept(result -> sendAndRefresh(player, result));
            return;
        }

        AuctionBrowseRequest request = session.request();
        if (slot == 47) {
            // price sort action (no previous page arrow anymore)
            session.request(request.withSortMode(request.sortMode().next()));
            guiManager.refreshAuctionHouse(player);
            return;
        }

        if (slot == 48) {
            guiManager.openFilterMenu(player);
            return;
        }

        if (slot == 49) {
            guiManager.refreshAuctionHouse(player);
            return;
        }

        if (slot == 50) {
            guiManager.beginSearch(player);
            return;
        }

        if (slot == 51) {
            guiManager.openPlayerItems(player);
            return;
        }

        if (slot == 53 && auctionService.browse(request).hasNextPage()) {
            session.request(request.withPage(request.page() + 1));
            guiManager.refreshAuctionHouse(player);
        }
    }

    private ItemStack buildListingItem(AuctionListing listing, long now) {
        ItemStack display = listing.item().clone();
        OfflinePlayer seller = Bukkit.getOfflinePlayer(listing.seller());
        String sellerName = donutCoreHook.resolveDisplayName(listing.seller(), seller.getName());
        display.editMeta(meta -> {
            meta.lore(List.of(
                    Component.text(msg("listing-lore.price", "{0}", auctionService.formatPrice(listing.price())), NamedTextColor.GRAY),
                    Component.text(msg("listing-lore.seller", "{0}", sellerName), NamedTextColor.GRAY),
                    Component.text(msg("listing-lore.expires", "{0}", TimeUtil.formatDuration(listing.expirationTime() - now)), NamedTextColor.GRAY),
                    Component.text(msg("listing-lore.click-buy"), NamedTextColor.GREEN)
            ));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        });
        return display;
    }

    private void sendAndRefresh(Player player, ActionResult result) {
        guiManager.plugin().schedulerAdapter().runEntity(player, () -> {
            guiManager.plugin().messages().send(player, result.message());
            guiManager.refreshAuctionHouse(player);
        });
    }
}
