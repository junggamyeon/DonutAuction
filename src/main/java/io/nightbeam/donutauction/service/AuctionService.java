package io.nightbeam.donutauction.service;

import static io.nightbeam.donutauction.AuctionHousePlugin.msg;

import io.nightbeam.donutauction.AuctionHousePlugin;
import io.nightbeam.donutauction.economy.VaultEconomyProvider;
import io.nightbeam.donutauction.hook.DonutCoreHook;
import io.nightbeam.donutauction.model.AuctionBrowseRequest;
import io.nightbeam.donutauction.model.AuctionListing;
import io.nightbeam.donutauction.model.AuctionPage;
import io.nightbeam.donutauction.model.AuctionStatus;
import io.nightbeam.donutauction.model.ListingPriceValidationResult;
import io.nightbeam.donutauction.storage.AuctionRepository;
import io.nightbeam.donutauction.util.SchedulerAdapter;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

public final class AuctionService {

    private final AuctionHousePlugin plugin;
    private final SchedulerAdapter schedulerAdapter;
    private final VaultEconomyProvider economyProvider;
    private final AuctionRepository repository;
    private final AuctionManager auctionManager;
    private final DonutCoreHook donutCoreHook;
    private final Map<UUID, AtomicBoolean> operationLocks = new ConcurrentHashMap<>();

    private ScheduledTask expiryTask;

    public AuctionService(
            AuctionHousePlugin plugin,
            SchedulerAdapter schedulerAdapter,
            VaultEconomyProvider economyProvider,
            AuctionRepository repository,
            AuctionManager auctionManager,
            DonutCoreHook donutCoreHook
    ) {
        this.plugin = plugin;
        this.schedulerAdapter = schedulerAdapter;
        this.economyProvider = economyProvider;
        this.repository = repository;
        this.auctionManager = auctionManager;
        this.donutCoreHook = donutCoreHook;
    }

    public void initialize() {
        repository.initialize()
                .thenCompose(ignored -> repository.loadAll())
                .thenAccept(auctionManager::replaceAll)
                .exceptionally(throwable -> {
                    plugin.getLogger().severe("Failed to initialize auction storage: " + throwable.getMessage());
                    throwable.printStackTrace();
                    return null;
                });

        long intervalSeconds = plugin.getConfig().getLong("auction.expired-scan-interval-seconds", 60L);
        long intervalTicks = Math.max(20L, intervalSeconds * 20L);
        this.expiryTask = schedulerAdapter.runGlobalRepeating(this::scanAndExpireAuctions, intervalTicks, intervalTicks);
    }

    public void shutdown() {
        if (expiryTask != null) {
            expiryTask.cancel();
        }
        schedulerAdapter.shutdown();
    }

    public AuctionPage browse(AuctionBrowseRequest request) {
        return auctionManager.browse(request, System.currentTimeMillis());
    }

    public List<AuctionListing> getPlayerAuctions(UUID playerId) {
        return auctionManager.sellerListings(playerId);
    }

    public CompletableFuture<ActionResult> createAuction(Player player, ItemStack itemInHand, double price) {
        if (itemInHand == null || itemInHand.getType() == Material.AIR) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.hold-item")));
        }

        double minPrice = plugin.getConfig().getDouble("auction.min-price", 10.0D);
        double maxPrice = plugin.getConfig().getDouble("auction.max-price", 1.0E9);
        ListingPriceValidationResult validationResult = ListingPriceValidationResult.validate(price, minPrice, maxPrice);
        if (validationResult == ListingPriceValidationResult.BELOW_MINIMUM) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.price-below-min", "{0}", economyProvider.format(Math.max(0.0D, minPrice)))));
        }
        if (validationResult == ListingPriceValidationResult.INVALID_OR_ABOVE_MAX) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.price-invalid")));
        }

        long now = System.currentTimeMillis();
        long duration = plugin.getConfig().getLong("auction.listing-duration-hours", 48L) * 3_600_000L;
        AuctionListing listing = new AuctionListing(UUID.randomUUID(), itemInHand.clone(), player.getUniqueId(), price, now, now + duration, AuctionStatus.ACTIVE, null, 0L, false);

        removeHeldItem(player);
        return repository.save(listing)
                .thenApply(ignored -> {
                    auctionManager.upsert(listing);
                    return ActionResult.success(msg("service.listed-success", "{0}", itemName(itemInHand), "{1}", economyProvider.format(price)));
                })
                .exceptionally(throwable -> {
                    schedulerAdapter.runEntity(player, () -> restoreItem(player, itemInHand));
                    plugin.getLogger().severe("Failed to save auction listing: " + throwable.getMessage());
                    return ActionResult.failure(msg("service.list-failed"));
                });
    }

    public CompletableFuture<ActionResult> purchaseAuction(Player buyer, UUID auctionId) {
        AuctionListing listing = auctionManager.findCached(auctionId);
        if (listing == null) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.not-available")));
        }
        if (listing.seller().equals(buyer.getUniqueId())) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.cannot-buy-own")));
        }

        long now = System.currentTimeMillis();
        if (!listing.isActive(now)) {
            expireListingIfNeeded(listing);
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.auction-expired")));
        }

        AtomicBoolean operationLock = operationLocks.computeIfAbsent(auctionId, ignored -> new AtomicBoolean());
        if (!operationLock.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.already-processing")));
        }

        OfflinePlayer offlineBuyer = Bukkit.getOfflinePlayer(buyer.getUniqueId());
        if (!economyProvider.has(offlineBuyer, listing.price())) {
            operationLock.set(false);
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.not-enough-money")));
        }

        EconomyResponse withdrawal = economyProvider.withdraw(offlineBuyer, listing.price());
        if (!withdrawal.transactionSuccess()) {
            operationLock.set(false);
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.withdraw-failed", "{0}", withdrawal.errorMessage)));
        }

        OfflinePlayer seller = Bukkit.getOfflinePlayer(listing.seller());
        EconomyResponse deposit = economyProvider.deposit(seller, listing.price());
        if (!deposit.transactionSuccess()) {
            economyProvider.deposit(offlineBuyer, listing.price());
            operationLock.set(false);
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.pay-seller-failed")));
        }

        AuctionListing soldListing = listing.asSold(buyer.getUniqueId(), now);
        auctionManager.upsert(soldListing);
        deliverItem(buyer, soldListing.item());

        return repository.update(soldListing)
                .thenApply(ignored -> ActionResult.success(msg("service.purchased-success", "{0}", itemName(soldListing.item()), "{1}", economyProvider.format(soldListing.price()))))
                .exceptionally(throwable -> {
                    plugin.getLogger().severe("Failed to persist auction purchase: " + throwable.getMessage());
                    return ActionResult.success(msg("service.purchase-persist-error"));
                })
                .whenComplete((result, throwable) -> operationLock.set(false));
    }

    public CompletableFuture<ActionResult> cancelAuction(Player seller, UUID auctionId) {
        AuctionListing listing = auctionManager.findCached(auctionId);
        if (listing == null || !listing.seller().equals(seller.getUniqueId())) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.auction-not-found")));
        }
        if (listing.status() != AuctionStatus.ACTIVE) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.only-active-cancel")));
        }

        AuctionListing cancelled = listing.withStatus(AuctionStatus.CANCELLED).markSellerClaimed();
        auctionManager.upsert(cancelled);
        restoreItem(seller, cancelled.item());
        return repository.update(cancelled)
                .thenApply(ignored -> ActionResult.success(msg("service.cancelled-success")))
                .exceptionally(throwable -> {
                    plugin.getLogger().severe("Failed to persist cancellation: " + throwable.getMessage());
                    return ActionResult.success(msg("service.cancel-persist-error"));
                });
    }

    public CompletableFuture<ActionResult> collectSellerProceeds(Player seller, UUID auctionId) {
        AuctionListing listing = auctionManager.findCached(auctionId);
        if (listing == null || !listing.seller().equals(seller.getUniqueId())) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.auction-not-found")));
        }
        if (listing.sellerClaimed()) {
            return CompletableFuture.completedFuture(ActionResult.failure(msg("service.already-collected")));
        }

        if (listing.status() == AuctionStatus.SOLD && !listing.sellerClaimed()) {
            AuctionListing claimed = listing.markSellerClaimed();
            auctionManager.upsert(claimed);
            return repository.update(claimed)
                    .thenApply(ignored -> ActionResult.success(msg("service.collect-sold-success")))
                    .exceptionally(throwable -> ActionResult.failure(msg("service.collect-sold-failed")));
        }

        if (listing.status() == AuctionStatus.EXPIRED || listing.status() == AuctionStatus.CANCELLED) {
            restoreItem(seller, listing.item());
            AuctionListing collected = listing.markSellerClaimed();
            auctionManager.upsert(collected);
            return repository.update(collected)
                    .thenApply(ignored -> ActionResult.success(msg("service.collect-expired-success")))
                    .exceptionally(throwable -> ActionResult.failure(msg("service.collect-expired-failed")));
        }

        return CompletableFuture.completedFuture(ActionResult.failure(msg("service.nothing-to-collect")));
    }

    public Optional<AuctionListing> findListing(UUID auctionId) {
        return Optional.ofNullable(auctionManager.findCached(auctionId));
    }

    public DonutCoreHook donutCoreHook() {
        return donutCoreHook;
    }

    public String formatPrice(double price) {
        return economyProvider.format(price);
    }

    private void scanAndExpireAuctions() {
        long now = System.currentTimeMillis();
        repository.findExpiredActive(now).thenAccept(listings -> {
            for (AuctionListing listing : listings) {
                AuctionListing expired = listing.asExpired();
                auctionManager.upsert(expired);
                repository.update(expired);
            }
        }).exceptionally(throwable -> {
            plugin.getLogger().warning("Failed to scan expired auctions: " + throwable.getMessage());
            return null;
        });
    }

    private void expireListingIfNeeded(AuctionListing listing) {
        if (listing.status() != AuctionStatus.ACTIVE) {
            return;
        }
        AuctionListing expired = listing.asExpired();
        auctionManager.upsert(expired);
        repository.update(expired);
    }

    private void removeHeldItem(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.setItemInMainHand(new ItemStack(Material.AIR));
    }

    private void restoreItem(Player player, ItemStack itemStack) {
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(itemStack.clone());
        leftovers.values().forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
    }

    private void deliverItem(Player player, ItemStack itemStack) {
        restoreItem(player, itemStack);
    }

    private String itemName(ItemStack itemStack) {
        if (itemStack.hasItemMeta() && itemStack.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(itemStack.getItemMeta().displayName());
        }
        return itemStack.getType().name().replace('_', ' ');
    }
}
