package io.nightbeam.donutauction;

import io.nightbeam.donutauction.command.AuctionCommand;
import io.nightbeam.donutauction.economy.VaultEconomyProvider;
import io.nightbeam.donutauction.gui.GuiManager;
import io.nightbeam.donutauction.hook.DonutCoreHook;
import io.nightbeam.donutauction.hook.HookManager;
import io.nightbeam.donutauction.listener.AuctionChatListener;
import io.nightbeam.donutauction.listener.AuctionInventoryListener;
import io.nightbeam.donutauction.listener.PlayerQuitListener;
import io.nightbeam.donutauction.service.AuctionManager;
import io.nightbeam.donutauction.service.AuctionService;
import io.nightbeam.donutauction.storage.AuctionRepository;
import io.nightbeam.donutauction.storage.DatabaseManager;
import io.nightbeam.donutauction.storage.SqlAuctionRepository;
import io.nightbeam.donutauction.util.MessageUtil;
import io.nightbeam.donutauction.util.SchedulerAdapter;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AuctionHousePlugin extends JavaPlugin {

    private static AuctionHousePlugin instance;
    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");

    private SchedulerAdapter schedulerAdapter;
    private VaultEconomyProvider economyProvider;
    private DatabaseManager databaseManager;
    private AuctionRepository auctionRepository;
    private AuctionManager auctionManager;
    private AuctionService auctionService;
    private GuiManager guiManager;
    private DonutCoreHook donutCoreHook;
    private FileConfiguration messagesConfig;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        applyConfigDefaults();
        loadMessages();

        this.schedulerAdapter = new SchedulerAdapter(this);
        this.economyProvider = VaultEconomyProvider.create(this)
                .orElseThrow(() -> new IllegalStateException("Vault economy provider was not found."));
        this.databaseManager = DatabaseManager.fromConfig(this);
        this.databaseManager.start();

        this.auctionRepository = new SqlAuctionRepository(databaseManager, schedulerAdapter.asyncExecutor());
        this.auctionManager = new AuctionManager(getConfig().getInt("auction.browse-page-size", 45));
        this.donutCoreHook = HookManager.create(this);
        this.auctionService = new AuctionService(this, schedulerAdapter, economyProvider, auctionRepository, auctionManager, donutCoreHook);
        this.guiManager = new GuiManager(this, auctionService, auctionManager, donutCoreHook);

        this.auctionService.initialize();
        registerCommands();
        registerListeners();

        getLogger().info("DonutAuctionHouse enabled using " + databaseManager.getDatabaseType().name() + " storage.");
    }

    @Override
    public void onDisable() {
        if (auctionService != null) {
            auctionService.shutdown();
        }
        if (databaseManager != null) {
            databaseManager.shutdown();
        }
    }

    private void registerCommands() {
        AuctionCommand auctionCommand = new AuctionCommand(this, auctionService, guiManager);
        registerCommand("ah", auctionCommand);
        registerCommand("auction", auctionCommand);
    }

    private void registerListeners() {
        getServer().getPluginManager().registerEvents(new AuctionInventoryListener(guiManager), this);
        getServer().getPluginManager().registerEvents(new AuctionChatListener(guiManager), this);
        getServer().getPluginManager().registerEvents(new PlayerQuitListener(guiManager), this);
    }

    private void registerCommand(String name, AuctionCommand command) {
        PluginCommand pluginCommand = getCommand(name);
        if (pluginCommand == null) {
            throw new IllegalStateException("Missing command in plugin.yml: " + name);
        }

        pluginCommand.setExecutor(command);
        pluginCommand.setTabCompleter(command);
    }

    public SchedulerAdapter schedulerAdapter() {
        return schedulerAdapter;
    }

    public MessageUtil messages() {
        return new MessageUtil(getConfig().getString("messages.prefix", "&6[DonutAuctionHouse]&r "));
    }

    public void applyConfigDefaults() {
        getConfig().addDefault("auction.min-price", 10.0D);
        getConfig().addDefault("messages.price-below-min", "&cMinimum auction price is &6%min_price%&c.");
        getConfig().options().copyDefaults(true);
        saveConfig();
    }

    // ── Messages.yml ──────────────────────────────────────────────────────────

    private void loadMessages() {
        File messagesFile = new File(getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            saveResource("messages.yml", false);
        }
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
    }

    public void reloadMessages() {
        loadMessages();
    }

    public FileConfiguration getMessagesConfig() {
        return messagesConfig;
    }

    /** Returns the singleton plugin instance. */
    public static AuctionHousePlugin getInstance() {
        return instance;
    }

    /**
     * Retrieves a message from messages.yml by path and colorizes it.
     */
    public static String msg(String path) {
        String message = instance.messagesConfig.getString(path, "");
        return colorize(message);
    }

    /**
     * Retrieves a message from messages.yml by path, applies replacements, colorizes it.
     */
    public static String msg(String path, String... replacements) {
        String message = msg(path);
        for (int i = 0; i < replacements.length - 1; i += 2) {
            message = message.replace(replacements[i], replacements[i + 1]);
        }
        return message;
    }

    /**
     * Translates &#RRGGBB and &x color codes into Minecraft § encoding.
     */
    public static String colorize(String text) {
        if (text == null) return "";
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder replacement = new StringBuilder("§x");
            for (char c : hex.toCharArray()) {
                replacement.append('§').append(c);
            }
            matcher.appendReplacement(buffer, replacement.toString());
        }
        matcher.appendTail(buffer);
        return org.bukkit.ChatColor.translateAlternateColorCodes('&', buffer.toString());
    }
}
