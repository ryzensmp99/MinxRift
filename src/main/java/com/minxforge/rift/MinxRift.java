package com.minxforge.rift;

import com.minxforge.rift.commands.RiftAdminCommand;
import com.minxforge.rift.commands.RiftCommand;
import com.minxforge.rift.core.AsyncExecutor;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.core.DatabaseManager;
import com.minxforge.rift.core.MessageManager;
import com.minxforge.rift.core.RiftRewardStorage;
import com.minxforge.rift.fx.VortexParticleEngine;
import com.minxforge.rift.rift.BossDamageTracker;
import com.minxforge.rift.rift.DungeonDimensionManager;
import com.minxforge.rift.rift.RiftManager;
import com.minxforge.rift.rift.RiftScheduleManager;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public final class MinxRift extends JavaPlugin {

    private ConfigManager configManager;
    private MessageManager messageManager;
    private AsyncExecutor asyncExecutor;
    private DatabaseManager databaseManager;
    private RiftRewardStorage rewardStorage;
    private DungeonDimensionManager dungeonDimensionManager;
    private RiftManager riftManager;
    private VortexParticleEngine vortexParticleEngine;
    private BossDamageTracker bossDamageTracker;
    private RiftScheduleManager riftScheduleManager;

    @Override
    public void onEnable() {
        long startMillis = System.currentTimeMillis();
        String version = getPluginVersion();

        try {
            this.configManager = new ConfigManager(this);
            this.configManager.load();

            this.messageManager = new MessageManager(this);
            this.messageManager.load();

            this.asyncExecutor = new AsyncExecutor(this);

            this.databaseManager = new DatabaseManager(this, asyncExecutor);
            this.databaseManager.initialize().whenComplete((ignored, throwable) -> {
                if (throwable != null) {
                    getLogger().log(Level.SEVERE, "Failed to initialize SQLite database", throwable);
                } else {
                    getLogger().info("SQLite database initialized successfully (WAL mode).");
                }
            });

            this.rewardStorage = new RiftRewardStorage(this, databaseManager, asyncExecutor);

            this.dungeonDimensionManager = new DungeonDimensionManager(this, configManager);
            this.dungeonDimensionManager.ensureWorldLoaded();
            Bukkit.getPluginManager().registerEvents(dungeonDimensionManager, this);

            this.riftManager = new RiftManager(this, configManager, databaseManager, dungeonDimensionManager);
            Bukkit.getPluginManager().registerEvents(riftManager, this);
            this.riftManager.start();

            this.vortexParticleEngine = new VortexParticleEngine(this, configManager, riftManager);
            this.vortexParticleEngine.start();

            this.bossDamageTracker = new BossDamageTracker(this, configManager, messageManager, rewardStorage);
            Bukkit.getPluginManager().registerEvents(bossDamageTracker, this);
            this.bossDamageTracker.start();

            this.riftScheduleManager = new RiftScheduleManager(
                    this,
                    configManager,
                    messageManager,
                    riftManager,
                    bossDamageTracker
            );
            this.bossDamageTracker.setScheduleManager(riftScheduleManager);
            this.riftScheduleManager.start();

            registerCommands();

            long elapsed = System.currentTimeMillis() - startMillis;
            getLogger().info("MinxRift v" + version + " enabled in " + elapsed + "ms. Dungeon dimension: "
                    + configManager.getDungeonWorldName());
        } catch (Exception ex) {
            getLogger().log(Level.SEVERE, "Fatal error while enabling MinxRift v" + version, ex);
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        getLogger().info("Shutting down MinxRift v" + getPluginVersion() + "...");

        if (riftScheduleManager != null) {
            riftScheduleManager.stop();
        }

        if (bossDamageTracker != null) {
            bossDamageTracker.stop();
        }

        if (vortexParticleEngine != null) {
            vortexParticleEngine.stop();
        }

        if (riftManager != null) {
            riftManager.shutdown();
        }

        if (databaseManager != null) {
            databaseManager.shutdown();
        }

        if (asyncExecutor != null) {
            asyncExecutor.shutdown();
        }

        Bukkit.getScheduler().cancelTasks(this);
        getLogger().info("MinxRift v" + getPluginVersion() + " cleanly disabled.");
    }

    private void registerCommands() {
        PluginCommand adminCmd = getCommand("riftadmin");
        if (adminCmd == null) {
            getLogger().severe("Command 'riftadmin' is missing from plugin.yml!");
        } else {
            RiftAdminCommand executor = new RiftAdminCommand(this, configManager, riftManager, vortexParticleEngine);
            adminCmd.setExecutor(executor);
            adminCmd.setTabCompleter(executor);
        }

        PluginCommand riftCmd = getCommand("rift");
        if (riftCmd == null) {
            getLogger().severe("Command 'rift' is missing from plugin.yml!");
        } else {
            RiftCommand riftExecutor = new RiftCommand(this, configManager, messageManager, riftManager, riftScheduleManager);
            riftCmd.setExecutor(riftExecutor);
            riftCmd.setTabCompleter(riftExecutor);
        }
    }

    public String getPluginVersion() {
        return getPluginMeta().getVersion();
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public MessageManager getMessageManager() {
        return messageManager;
    }

    public AsyncExecutor getAsyncExecutor() {
        return asyncExecutor;
    }

    public DatabaseManager getDatabaseManager() {
        return databaseManager;
    }

    public RiftRewardStorage getRewardStorage() {
        return rewardStorage;
    }

    public DungeonDimensionManager getDungeonDimensionManager() {
        return dungeonDimensionManager;
    }

    public RiftManager getRiftManager() {
        return riftManager;
    }

    public VortexParticleEngine getVortexParticleEngine() {
        return vortexParticleEngine;
    }

    public BossDamageTracker getBossDamageTracker() {
        return bossDamageTracker;
    }

    public RiftScheduleManager getRiftScheduleManager() {
        return riftScheduleManager;
    }
}
