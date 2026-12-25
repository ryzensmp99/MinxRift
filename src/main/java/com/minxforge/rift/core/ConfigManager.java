package com.minxforge.rift.core;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.rift.RiftType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.EnumMap;
import java.util.Map;

public final class ConfigManager {

    private final MinxRift plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final Map<RiftType, Integer> rankDurations = new EnumMap<>(RiftType.class);

    private String rawPrefix;
    private Component prefix;
    private boolean broadcastGateEvents;

    private String dungeonWorldName;
    private int arenaSpacing;
    private int arenaBaseY;

    private int maxActiveRifts;
    private double gateEntryRadius;
    private double returnPadRadius;
    private int portalCooldownSeconds;
    private int spawningDurationSeconds;
    private double bossPhaseThresholdRatio;
    private int collapsingDurationSeconds;

    private double particleViewDistance;
    private int helixStrands;
    private int ringPoints;

    private boolean naturalSpawnsEnabled;
    private int naturalSpawnIntervalSeconds;
    private String naturalSpawnWorld;
    private int naturalSpawnRadius;

    public ConfigManager(MinxRift plugin) {
        this.plugin = plugin;
    }

    public void load() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();

        this.rawPrefix = cfg.getString(
                "messages.prefix",
                "<dark_gray>[<gradient:#7b2ff7:#00d4ff><bold>MinxRift</bold></gradient><dark_gray>]<reset> "
        );
        this.prefix = miniMessage.deserialize(this.rawPrefix);
        this.broadcastGateEvents = cfg.getBoolean("messages.broadcast-gate-events", true);

        this.dungeonWorldName = cfg.getString("dimension.world-name", "minxrift_dungeons");
        this.arenaSpacing = Math.max(128, cfg.getInt("dimension.arena-spacing", 256));
        this.arenaBaseY = Math.max(16, Math.min(240, cfg.getInt("dimension.arena-base-y", 64)));

        this.maxActiveRifts = Math.max(1, cfg.getInt("gates.max-active", 5));
        this.gateEntryRadius = Math.max(1.2, cfg.getDouble("gates.entry-radius", 2.5));
        this.returnPadRadius = Math.max(1.2, cfg.getDouble("gates.return-pad-radius", 2.4));
        this.portalCooldownSeconds = Math.max(1, cfg.getInt("gates.portal-cooldown-seconds", 3));
        this.spawningDurationSeconds = Math.max(2, cfg.getInt("gates.spawning-duration-seconds", 5));
        this.bossPhaseThresholdRatio = Math.max(0.1, Math.min(0.85, cfg.getDouble("gates.boss-phase-threshold-ratio", 0.35)));
        this.collapsingDurationSeconds = Math.max(5, cfg.getInt("gates.collapsing-duration-seconds", 10));

        this.rankDurations.clear();
        for (RiftType type : RiftType.values()) {
            int duration = cfg.getInt("gates.durations." + type.name(), type.getDefaultDurationSeconds());
            this.rankDurations.put(type, Math.max(45, duration));
        }

        this.particleViewDistance = Math.max(16.0, cfg.getDouble("particles.view-distance", 64.0));
        this.helixStrands = Math.max(1, Math.min(4, cfg.getInt("particles.helix-strands", 2)));
        this.ringPoints = Math.max(12, Math.min(60, cfg.getInt("particles.ring-points", 28)));

        this.naturalSpawnsEnabled = cfg.getBoolean("natural-spawns.enabled", false);
        this.naturalSpawnIntervalSeconds = Math.max(60, cfg.getInt("natural-spawns.interval-seconds", 600));
        this.naturalSpawnWorld = cfg.getString("natural-spawns.world", "world");
        this.naturalSpawnRadius = Math.max(50, cfg.getInt("natural-spawns.radius", 500));
    }

    public Component format(String miniMessageText) {
        return prefix.append(miniMessage.deserialize(miniMessageText));
    }

    public Component parse(String miniMessageText) {
        return miniMessage.deserialize(miniMessageText);
    }

    public MiniMessage getMiniMessage() {
        return miniMessage;
    }

    public String getRawPrefix() {
        return rawPrefix;
    }

    public Component getPrefix() {
        return prefix;
    }

    public boolean isBroadcastGateEvents() {
        return broadcastGateEvents;
    }

    public String getDungeonWorldName() {
        return dungeonWorldName;
    }

    public int getArenaSpacing() {
        return arenaSpacing;
    }

    public int getArenaBaseY() {
        return arenaBaseY;
    }

    public int getMaxActiveRifts() {
        return maxActiveRifts;
    }

    public double getGateEntryRadius() {
        return gateEntryRadius;
    }

    public double getReturnPadRadius() {
        return returnPadRadius;
    }

    public int getPortalCooldownSeconds() {
        return portalCooldownSeconds;
    }

    public int getSpawningDurationSeconds() {
        return spawningDurationSeconds;
    }

    public double getBossPhaseThresholdRatio() {
        return bossPhaseThresholdRatio;
    }

    public int getCollapsingDurationSeconds() {
        return collapsingDurationSeconds;
    }

    public int getDurationSeconds(RiftType type) {
        return rankDurations.getOrDefault(type, type.getDefaultDurationSeconds());
    }

    public double getParticleViewDistance() {
        return particleViewDistance;
    }

    public int getHelixStrands() {
        return helixStrands;
    }

    public int getRingPoints() {
        return ringPoints;
    }

    public boolean isNaturalSpawnsEnabled() {
        return naturalSpawnsEnabled;
    }

    public int getNaturalSpawnIntervalSeconds() {
        return naturalSpawnIntervalSeconds;
    }

    public String getNaturalSpawnWorld() {
        return naturalSpawnWorld;
    }

    public int getNaturalSpawnRadius() {
        return naturalSpawnRadius;
    }
}
