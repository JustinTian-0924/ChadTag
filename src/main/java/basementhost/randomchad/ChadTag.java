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
import basementhost.randomchad.manager.GuiManager;
import basementhost.randomchad.manager.PlaceholderManager;
import basementhost.randomchad.manager.NameColorManager;
import basementhost.randomchad.manager.ChatColorManager;
import basementhost.randomchad.manager.VoucherManager;
import basementhost.randomchad.model.ChadTagSettings;
import basementhost.randomchad.model.TagCatalog;
import basementhost.randomchad.storage.PlayerDataStore;
import basementhost.randomchad.storage.VoucherStore;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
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
    private Runnable placeholderCleanup;
    private boolean initialized;
    private ChadTagSettings settings;
    private BukkitTask permissionTask;
    private BukkitTask autosaveTask;
    private BukkitTask attributeTask;
    private BukkitTask expirationTask;

    @Override
    public void onEnable() {
        languageManager = new LanguageManager(this);
        tagManager = new TagManager();
        playerTagManager = new PlayerTagManager(tagManager,
                new PlayerDataStore(getDataFolder().toPath().resolve("data/players")), getLogger());
        voucherManager = new VoucherManager(this, new VoucherStore(getDataFolder().toPath().resolve("data/vouchers")));
        attributeManager = new AttributeManager(this);
        nameColorManager = new NameColorManager(this);
        chatColorManager = new ChatColorManager(this);
        guiManager = new GuiManager(this);
        placeholderManager = new PlaceholderManager(this);
        playerTagManager.setSelectionListener((player, attributesChanged) -> {
            if (attributesChanged) {
                attributeManager.refresh(player);
            }
            placeholderManager.refresh(player);
            guiManager.requestRefresh(player);
        });
        try {
            saveDefaultConfig();
            if (!new File(getDataFolder(), "tags.yml").exists()) {
                saveResource("tags.yml", false);
            }
            if (!reloadPluginSettings()) {
                if (isEnabled()) {
                    getServer().getPluginManager().disablePlugin(this);
                }
                return;
            }
        } catch (RuntimeException exception) {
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
        }
        if (chatColorManager != null) {
            chatColorManager.close();
        }
        getLogger().info("ChadTag disabled.");
    }

    public boolean reloadPluginSettings() {
        try {
            ChadTagSettings preparedSettings = SettingsLoader.load(new File(getDataFolder(), "config.yml"));
            TagCatalog preparedTags = tagManager.load(new File(getDataFolder(), "tags.yml"));
            languageManager.load(preparedSettings.language());
            // Retire open menus only after validation; queued clicks from old inventories cannot execute.
            guiManager.closeAll();
            // Publish only after every configuration file has loaded successfully.
            settings = preparedSettings;
            tagManager.replaceAll(preparedTags);
            attributeManager.configure(settings.attributes());
            nameColorManager.configure(settings.nameColors());
            playerTagManager.configureNameColors(settings.nameColors());
            chatColorManager.configure(settings.chatColors());
            playerTagManager.configureChatColors(settings.chatColors());
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
            getLogger().log(Level.SEVERE, "ChadTag settings were not applied. Existing live settings were retained.", exception);
            return false;
        }
        if (!settings.enabled()) {
            getComponentLogger().warn(languageManager.getMessage("plugin.disabled-by-config"));
            getServer().getPluginManager().disablePlugin(this);
            return true;
        }
        playerTagManager.reconcileOnline();
        playerTagManager.saveDirty();
        attributeManager.refreshOnline();
        placeholderManager.rebuildOnline();
        restartTasks();
        if (initialized) {
            connectPlaceholders();
        }
        return true;
    }

    public void loadPlayer(Player player) {
        try {
            playerTagManager.reconcile(player);
            attributeManager.refresh(player);
            attributeManager.requestRefresh(player);
            placeholderManager.refresh(player);
        } catch (IOException exception) {
            getLogger().log(Level.SEVERE, "Cannot load ChadTag data for " + player.getUniqueId() + ". File left untouched.", exception);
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
        autosaveTask = getServer().getScheduler().runTaskTimer(this, playerTagManager::saveDirty,
                settings.autosaveTicks(), settings.autosaveTicks());
        if (settings.attributes().periodicEnabled()) {
            attributeTask = getServer().getScheduler().runTaskTimer(this, attributeManager::refreshActive,
                    settings.attributes().refreshTicks(), settings.attributes().refreshTicks());
        }
        expirationTask = getServer().getScheduler().runTaskTimer(this,
                () -> playerTagManager.checkTemporaryGrants(settings.expiryReminders(), languageManager),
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
    }

    public LanguageManager getLanguageManager() {
        return languageManager;
    }

    public TagManager getTagManager() {
        return tagManager;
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
