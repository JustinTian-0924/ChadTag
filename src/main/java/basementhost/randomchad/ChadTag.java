package basementhost.randomchad;

import basementhost.randomchad.command.ChadTagCommand;
import basementhost.randomchad.config.SettingsLoader;
import basementhost.randomchad.lang.LanguageManager;
import basementhost.randomchad.listener.PlayerConnectionListener;
import basementhost.randomchad.listener.AttributeUpdateListener;
import basementhost.randomchad.listener.GuiListener;
import basementhost.randomchad.listener.PlaceholderLifecycleListener;
import basementhost.randomchad.listener.VoucherListener;
import basementhost.randomchad.hook.PlaceholderApiHook;
import basementhost.randomchad.manager.AttributeManager;
import basementhost.randomchad.manager.PlayerTagManager;
import basementhost.randomchad.manager.TagManager;
import basementhost.randomchad.manager.TagConfigSync;
import basementhost.randomchad.manager.GuiManager;
import basementhost.randomchad.manager.MariaDbProfiles;
import basementhost.randomchad.manager.PlaceholderManager;
import basementhost.randomchad.manager.NameColorManager;
import basementhost.randomchad.manager.ChatColorManager;
import basementhost.randomchad.manager.VoucherManager;
import basementhost.randomchad.model.ChadTagSettings;
import basementhost.randomchad.model.AttributeSettings;
import basementhost.randomchad.model.ConfigSyncSettings;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.StorageSettings;
import basementhost.randomchad.model.SharedTagConfig;
import basementhost.randomchad.model.SharedTagConfig.Rules;
import basementhost.randomchad.model.TagCatalog;
import basementhost.randomchad.model.TitleVoucher;
import basementhost.randomchad.storage.PlayerDataStore;
import basementhost.randomchad.storage.MariaDbPlayerStore;
import basementhost.randomchad.storage.RecordStore;
import basementhost.randomchad.storage.SqliteStorage;
import basementhost.randomchad.storage.VoucherStore;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.logging.Level;

public final class ChadTag extends JavaPlugin {
    private LanguageManager languageManager;
    private TagManager tagManager;
    private PlayerTagManager playerTagManager;
    private AttributeManager attributeManager;
    private GuiManager guiManager;
    private PlaceholderManager placeholderManager;
    private NameColorManager nameColorManager;
    private ChatColorManager chatColorManager;
    private VoucherManager voucherManager;
    private SqliteStorage sqliteStorage;
    private TagConfigSync tagConfigSync;
    private Runnable placeholderCleanup;
    private boolean initialized;
    private ChadTagSettings settings;
    private Rules sharedRules;
    private BukkitTask permissionTask;
    private BukkitTask autosaveTask;
    private BukkitTask attributeTask;
    private BukkitTask expirationTask;
    private BukkitTask sharedProfilesTask;
    private BukkitTask sharedTagsTask;

    @Override
    public void onEnable() {
        languageManager = new LanguageManager(this);
        tagManager = new TagManager();
        attributeManager = new AttributeManager(this);
        nameColorManager = new NameColorManager(this);
        chatColorManager = new ChatColorManager(this);
        guiManager = new GuiManager(this);
        placeholderManager = new PlaceholderManager(this);
        try {
            saveDefaultConfig();
            if (!new File(getDataFolder(), "tags.yml").exists()) {
                saveResource("tags.yml", false);
            }
            applyPluginSettings(SettingsLoader.load(new File(getDataFolder(), "config.yml")));
        } catch (IOException | InvalidConfigurationException | RuntimeException exception) {
            getLogger().log(Level.SEVERE, "Could not initialize ChadTag.", exception);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!isEnabled()) {
            return;
        }
        PluginCommand command = Objects.requireNonNull(getCommand("chadtag"), "Missing chadtag command in plugin.yml");
        ChadTagCommand handler = new ChadTagCommand(this);
        command.setExecutor(handler);
        command.setTabCompleter(handler);
        getServer().getPluginManager().registerEvents(new PlayerConnectionListener(this), this);
        getServer().getPluginManager().registerEvents(new AttributeUpdateListener(this), this);
        getServer().getPluginManager().registerEvents(new GuiListener(this), this);
        getServer().getPluginManager().registerEvents(new PlaceholderLifecycleListener(this), this);
        getServer().getPluginManager().registerEvents(new VoucherListener(voucherManager), this);
        for (Player player : getServer().getOnlinePlayers()) {
            loadPlayer(player);
        }
        initialized = true;
        connectPlaceholders();
        if (!getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            getComponentLogger().info(languageManager.getMessage("hook.placeholderapi-missing"));
        }
        getComponentLogger().info(languageManager.getMessage("plugin.enabled"));
    }

    private void initializeStorage(StorageSettings storage, ConfigSyncSettings sync) throws IOException {
        Path dataFolder = getDataFolder().toPath();
        RecordStore<PlayerTagData> players = null;
        RecordStore<TitleVoucher> vouchers = null;
        MariaDbProfiles profiles = null;
        if (storage.mode() == StorageSettings.Mode.MARIADB) {
            Path sqliteSource = storage.importFromSqlite() ? dataFolder.resolve("data.db") : null;
            profiles = new MariaDbProfiles(this, new MariaDbPlayerStore(storage.mariaDb()), sqliteSource);
            playerTagManager = new PlayerTagManager(tagManager, profiles, getLogger());
            if (sync.enabled()) {
                tagConfigSync = new TagConfigSync(this, profiles, sync, storage.mariaDb().jdbcUrl());
            }
            profiles.start().thenRun(() -> getLogger().info("Connected to MariaDB for shared ChadTag profiles."));
        } else if (storage.mode() == StorageSettings.Mode.SQLITE) {
            sqliteStorage = SqliteStorage.open(dataFolder, storage.migrateFromYaml(), getLogger());
            players = sqliteStorage.players();
            vouchers = sqliteStorage.vouchers();
            getLogger().info("Using SQLite storage in data.db.");
        } else {
            players = new PlayerDataStore(dataFolder.resolve("data/players"));
            vouchers = new VoucherStore(dataFolder.resolve("data/vouchers"));
            if (Files.exists(dataFolder.resolve("data.db"))) {
                getLogger().warning("Using YAML storage while data.db exists. The YAML saves may contain older progress.");
            }
        }
        if (players != null) {
            playerTagManager = new PlayerTagManager(tagManager, players, getLogger());
        }
        voucherManager = new VoucherManager(this, vouchers, profiles);
        playerTagManager.setSelectionListener((player, attributesChanged) -> {
            if (attributesChanged) {
                attributeManager.refresh(player);
            }
            placeholderManager.refresh(player);
            guiManager.requestRefresh(player);
        });
    }

    @Override
    public void onDisable() {
        initialized = false;
        disconnectPlaceholders();
        stopTasks();
        if (placeholderManager != null) {
            placeholderManager.clear();
        }
        if (guiManager != null) {
            guiManager.closeAll();
        }
        if (attributeManager != null) {
            attributeManager.removeAll();
        }
        if (playerTagManager != null) {
            playerTagManager.setSelectionListener((player, attributesChanged) -> { });
            playerTagManager.saveAll();
            playerTagManager = null;
        }
        if (sqliteStorage != null) {
            try {
                sqliteStorage.close();
            } catch (IOException exception) {
                getLogger().log(Level.SEVERE, "Could not close ChadTag storage.", exception);
            }
            sqliteStorage = null;
        }
        if (chatColorManager != null) {
            chatColorManager.close();
        }
        settings = null;
        sharedRules = null;
        tagConfigSync = null;
        getLogger().info("ChadTag disabled.");
    }

    public boolean reloadPluginSettings() {
        try {
            ChadTagSettings preparedSettings = SettingsLoader.load(new File(getDataFolder(), "config.yml"));
            if (!settings.storage().equals(preparedSettings.storage())) {
                throw new IllegalArgumentException("Storage settings require a full server restart.");
            }
            if ((settings.usesConfigSync() || preparedSettings.usesConfigSync())
                    && !settings.configSync().equals(preparedSettings.configSync())) {
                throw new IllegalArgumentException("Configuration sync settings require a full server restart.");
            }
            applyPluginSettings(preparedSettings);
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
            getLogger().log(Level.SEVERE, "ChadTag settings were not applied. Existing live settings were retained.", exception);
            return false;
        }
        return true;
    }

    private void applyPluginSettings(ChadTagSettings preparedSettings) throws IOException, InvalidConfigurationException {
        TagCatalog preparedTags = preparedSettings.usesConfigSync() ? null : tagManager.load(new File(getDataFolder(), "tags.yml"));
        languageManager.load(preparedSettings.language());
        if (!preparedSettings.enabled()) {
            getComponentLogger().warn(languageManager.getMessage("plugin.disabled-by-config"));
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (playerTagManager == null) {
            initializeStorage(preparedSettings.storage(), preparedSettings.configSync());
            if (tagConfigSync != null) {
                SharedTagConfig cached = tagConfigSync.restoreCached();
                preparedTags = cached.catalog();
                sharedRules = cached.rules();
                try {
                    tagConfigSync.readLocalCandidate();
                } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
                    getLogger().log(Level.WARNING, "Local title or gameplay rules are invalid and will not seed shared configuration.", exception);
                }
            }
        }
        // Retire open menus only after validation; queued clicks from old inventories cannot execute.
        guiManager.closeAll();
        settings = preparedSettings;
        if (preparedTags != null) {
            tagManager.replaceAll(preparedTags);
        }
        configureGameplay();
        playerTagManager.reconcileOnline();
        playerTagManager.saveDirty();
        attributeManager.refreshOnline();
        placeholderManager.rebuildOnline();
        restartTasks();
        if (initialized) {
            connectPlaceholders();
        }
    }

    public void applySharedConfiguration(SharedTagConfig snapshot) {
        guiManager.closeAll();
        tagManager.replaceAll(snapshot.catalog());
        sharedRules = snapshot.rules();
        configureGameplay();
        playerTagManager.reconcileOnline();
        attributeManager.refreshOnline();
        placeholderManager.rebuildOnline();
    }

    private void configureGameplay() {
        AttributeSettings attributes = settings.attributes();
        if (sharedRules != null) {
            attributes = new AttributeSettings(attributes.mode(), attributes.refreshTicks(), attributes.events(),
                    sharedRules.attributeLimits());
        }
        attributeManager.configure(attributes);
        var names = sharedRules == null ? settings.nameColors() : sharedRules.nameColors();
        var chat = sharedRules == null ? settings.chatColors() : sharedRules.chatColors();
        nameColorManager.configure(names);
        playerTagManager.configureNameColors(names);
        chatColorManager.configure(chat);
        playerTagManager.configureChatColors(chat);
    }

    public void loadPlayer(Player player) {
        if (playerTagManager.usesMariaDb()) {
            playerTagManager.loadRemote(player);
            return;
        }
        try {
            playerTagManager.reconcile(player);
            attributeManager.refresh(player);
            attributeManager.requestRefresh(player);
            placeholderManager.refresh(player);
        } catch (IOException exception) {
            getLogger().log(Level.SEVERE, "Cannot load ChadTag data for " + player.getUniqueId() + ".", exception);
            player.sendMessage(languageManager.getMessage("command.storage-error"));
            attributeManager.remove(player);
            placeholderManager.remove(player.getUniqueId());
        }
    }

    private void restartTasks() {
        stopTasks();
        permissionTask = getServer().getScheduler().runTaskTimer(this, () -> {
            playerTagManager.reconcileOnline();
            placeholderManager.refreshOnline();
        },
                settings.permissionCheckTicks(), settings.permissionCheckTicks());
        if (playerTagManager.usesMariaDb()) {
            long interval = settings.storage().mariaDb().refreshTicks();
            sharedProfilesTask = getServer().getScheduler().runTaskTimer(this, playerTagManager::refreshRemote, interval, interval);
        } else {
            autosaveTask = getServer().getScheduler().runTaskTimer(this, playerTagManager::saveDirty,
                    settings.autosaveTicks(), settings.autosaveTicks());
        }
        if (tagConfigSync != null) {
            sharedTagsTask = getServer().getScheduler().runTaskTimer(this, tagConfigSync::check, 1,
                    settings.configSync().checkTicks());
        }
        if (settings.attributes().periodicEnabled()) {
            attributeTask = getServer().getScheduler().runTaskTimer(this, attributeManager::refreshActive,
                    settings.attributes().refreshTicks(), settings.attributes().refreshTicks());
        }
        expirationTask = getServer().getScheduler().runTaskTimer(this,
                () -> playerTagManager.checkTemporaryGrants(
                        sharedRules == null ? settings.expiryReminders() : sharedRules.expiryReminders(), languageManager),
                settings.expirationCheckTicks(), settings.expirationCheckTicks());
    }

    private void stopTasks() {
        if (permissionTask != null) {
            permissionTask.cancel();
        }
        if (autosaveTask != null) {
            autosaveTask.cancel();
        }
        if (attributeTask != null) {
            attributeTask.cancel();
            attributeTask = null;
        }
        if (expirationTask != null) {
            expirationTask.cancel();
        }
        if (sharedProfilesTask != null) {
            sharedProfilesTask.cancel();
            sharedProfilesTask = null;
        }
        if (sharedTagsTask != null) {
            sharedTagsTask.cancel();
            sharedTagsTask = null;
        }
    }

    public LanguageManager getLanguageManager() {
        return languageManager;
    }

    public TagManager getTagManager() {
        return tagManager;
    }

    public TagConfigSync getTagConfigSync() {
        return tagConfigSync;
    }

    public PlayerTagManager getPlayerTagManager() {
        return playerTagManager;
    }

    public VoucherManager getVoucherManager() {
        return voucherManager;
    }

    public AttributeManager getAttributeManager() {
        return attributeManager;
    }

    public GuiManager getGuiManager() {
        return guiManager;
    }

    public PlaceholderManager getPlaceholderManager() {
        return placeholderManager;
    }

    public NameColorManager getNameColorManager() {
        return nameColorManager;
    }

    public ChatColorManager getChatColorManager() {
        return chatColorManager;
    }

    public void connectPlaceholders() {
        if (!initialized || !isEnabled() || placeholderCleanup != null
                || !getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return;
        }
        try {
            placeholderCleanup = PlaceholderApiHook.register(this);
            if (placeholderCleanup == null) {
                getComponentLogger().warn(languageManager.getMessage("hook.placeholderapi-conflict"));
            } else {
                getComponentLogger().info(languageManager.getMessage("hook.placeholderapi-connected"));
            }
        } catch (RuntimeException | LinkageError exception) {
            getLogger().log(Level.WARNING, "Could not register ChadTag placeholders; core features remain available.", exception);
        }
    }

    public void disconnectPlaceholders() {
        Runnable cleanup = placeholderCleanup;
        placeholderCleanup = null;
        if (cleanup != null) {
            try {
                cleanup.run();
            } catch (RuntimeException | LinkageError exception) {
                getLogger().log(Level.WARNING, "Could not unregister ChadTag placeholders.", exception);
            }
        }
    }
}
