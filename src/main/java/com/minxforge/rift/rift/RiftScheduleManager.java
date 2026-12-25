package com.minxforge.rift.rift;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.core.MessageManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public final class RiftScheduleManager {

    public enum ScheduleState {
        WAITING,
        PREPARING_LOCATION,
        COUNTDOWN,
        ACTIVE
    }

    private static final int MIN_INTERVAL_SECONDS = 45 * 60;
    private static final int MAX_INTERVAL_SECONDS = 120 * 60;
    private static final int COUNTDOWN_START_SECONDS = 5 * 60;
    private static final Set<Integer> COUNTDOWN_ALERTS = Set.of(300, 60, 30, 10);
    private static final Set<Integer> ENDING_ALERTS = Set.of(120, 30);

    private static final int WEIGHT_B = 60;
    private static final int WEIGHT_A = 30;
    private static final int WEIGHT_S = 10;

    private final MinxRift plugin;
    private final ConfigManager configManager;
    private final MessageManager messageManager;
    private final RiftManager riftManager;
    private final BossDamageTracker bossDamageTracker;
    private final Random random = new Random();
    private final List<UUID> trackedMobs = new ArrayList<>();

    private BukkitTask task;
    private ScheduleState state = ScheduleState.WAITING;
    private int timerSeconds;
    private RiftType scheduledRank;
    private Location scheduledLocation;
    private RiftInstance activeRift;
    private int activeDurationMinutes;
    private double activeMobMultiplier = 1.0;
    private double activeRewardMultiplier = 1.0;

    public RiftScheduleManager(
            MinxRift plugin,
            ConfigManager configManager,
            MessageManager messageManager,
            RiftManager riftManager,
            BossDamageTracker bossDamageTracker
    ) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.messageManager = messageManager;
        this.riftManager = riftManager;
        this.bossDamageTracker = bossDamageTracker;
    }

    public void start() {
        stop();
        scheduleNextWait();
        this.task = new BukkitRunnable() {
            @Override
            public void run() {
                tick();
            }
        }.runTaskTimer(plugin, 20L, 20L);
        plugin.getLogger().info("RiftScheduleManager started. Next random Rift in " + formatReadableTime(timerSeconds) + ".");
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        cleanupTrackedMobs();
        this.activeRift = null;
        this.scheduledLocation = null;
        this.scheduledRank = null;
        this.state = ScheduleState.WAITING;
    }

    public boolean isActive() {
        return state == ScheduleState.ACTIVE;
    }

    public ScheduleState getState() {
        return state;
    }

    public RiftType getActiveRank() {
        return scheduledRank;
    }

    public Location getScheduledLocation() {
        return scheduledLocation == null ? null : scheduledLocation.clone();
    }

    public int getTimerSeconds() {
        return Math.max(0, timerSeconds);
    }

    public int getActiveRemainingSeconds() {
        return state == ScheduleState.ACTIVE ? Math.max(0, timerSeconds) : 0;
    }

    public double getActiveMobMultiplier() {
        return activeMobMultiplier;
    }

    public double getActiveRewardMultiplier() {
        return activeRewardMultiplier;
    }

    public void trackMob(UUID entityId) {
        if (entityId != null) {
            trackedMobs.add(entityId);
        }
    }

    private void scheduleNextWait() {
        this.state = ScheduleState.WAITING;
        this.activeRift = null;
        this.scheduledRank = null;
        this.scheduledLocation = null;
        this.activeMobMultiplier = 1.0;
        this.activeRewardMultiplier = 1.0;
        this.activeDurationMinutes = 0;
        this.timerSeconds = MIN_INTERVAL_SECONDS + random.nextInt(MAX_INTERVAL_SECONDS - MIN_INTERVAL_SECONDS + 1);
    }

    private void tick() {
        switch (state) {
            case WAITING -> {
                timerSeconds--;
                if (timerSeconds <= 0) {
                    beginLocationSelection();
                }
            }
            case PREPARING_LOCATION -> {
                // Waiting for async chunk callback
            }
            case COUNTDOWN -> {
                if (COUNTDOWN_ALERTS.contains(timerSeconds)) {
                    sendCountdownAlerts(timerSeconds);
                }
                timerSeconds--;
                if (timerSeconds <= 0) {
                    openScheduledRift();
                }
            }
            case ACTIVE -> {
                if (activeRift == null || activeRift.getState() == RiftState.ENDED) {
                    finishActiveRift(false);
                    return;
                }
                if (ENDING_ALERTS.contains(timerSeconds)) {
                    sendEndingSoonAlert(timerSeconds);
                }
                timerSeconds--;
                if (timerSeconds <= 0) {
                    finishActiveRift(true);
                }
            }
        }
    }

    private void beginLocationSelection() {
        this.state = ScheduleState.PREPARING_LOCATION;
        RiftType chosen = rollWeightedRank();
        this.scheduledRank = chosen;
        this.activeDurationMinutes = getDurationMinutes(chosen);
        this.activeMobMultiplier = getMobMultiplier(chosen);
        this.activeRewardMultiplier = getRewardMultiplier(chosen);

        String targetWorldName = plugin.getConfig().getString("natural-spawns.world", "world");
        World world = Bukkit.getWorld(targetWorldName);
        if (world == null) {
            List<World> worlds = Bukkit.getWorlds();
            for (World w : worlds) {
                if (w.getEnvironment() == World.Environment.NORMAL
                        && !w.getName().equalsIgnoreCase(configManager.getDungeonWorldName())) {
                    world = w;
                    break;
                }
            }
        }
        if (world == null) {
            plugin.getLogger().warning("No valid overworld found for scheduled Rift. Rescheduling.");
            scheduleNextWait();
            return;
        }

        int radius = Math.max(50, plugin.getConfig().getInt("natural-spawns.radius", 500));
        Location spawnCenter = world.getSpawnLocation();
        int x = spawnCenter.getBlockX() + random.nextInt(radius * 2 + 1) - radius;
        int z = spawnCenter.getBlockZ() + random.nextInt(radius * 2 + 1) - radius;
        int chunkX = x >> 4;
        int chunkZ = z >> 4;

        final World targetWorld = world;
        targetWorld.getChunkAtAsync(chunkX, chunkZ, true).whenComplete((chunk, ex) -> {
            if (!plugin.isEnabled() || state != ScheduleState.PREPARING_LOCATION) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (ex != null || chunk == null) {
                    plugin.getLogger().warning("Failed to load chunk for scheduled Rift; using world spawn offset.");
                    Location fallback = targetWorld.getSpawnLocation().clone().add(12, 1, 12);
                    this.scheduledLocation = fallback;
                } else {
                    int groundY = targetWorld.getHighestBlockYAt(x, z);
                    Block ground = targetWorld.getBlockAt(x, groundY, z);
                    int safeY = Math.max(targetWorld.getMinHeight() + 5, ground.getY() + 2);
                    this.scheduledLocation = new Location(targetWorld, x + 0.5, safeY, z + 0.5);
                }
                this.state = ScheduleState.COUNTDOWN;
                this.timerSeconds = COUNTDOWN_START_SECONDS;
                sendCountdownAlerts(COUNTDOWN_START_SECONDS);
            });
        });
    }

    private void openScheduledRift() {
        if (scheduledRank == null || scheduledLocation == null || scheduledLocation.getWorld() == null) {
            scheduleNextWait();
            return;
        }

        RiftInstance spawned = riftManager.spawnRift(scheduledRank, scheduledLocation);
        if (spawned == null) {
            plugin.getLogger().warning("Could not open scheduled " + scheduledRank.name()
                    + " Rift (max active rifts reached: " + configManager.getMaxActiveRifts() + "). Retrying later.");
            scheduleNextWait();
            return;
        }

        this.activeRift = spawned;
        this.state = ScheduleState.ACTIVE;
        this.timerSeconds = activeDurationMinutes * 60;

        Map<String, String> placeholders = buildPlaceholders(formatReadableTime(timerSeconds));

        messageManager.broadcastRaw("broadcasts.rift-rank-opened", placeholders);
        messageManager.broadcastPrefixed("rift.spawned", placeholders);
        messageManager.broadcastRaw("broadcasts.boss-started", placeholders);
        messageManager.broadcastTitle(
                "broadcasts.title-started-main",
                "broadcasts.title-started-sub",
                placeholders,
                400L,
                3500L,
                700L
        );

        Sound openSound = (scheduledRank == RiftType.S_RANK_RED_GATE)
                ? Sound.ENTITY_ENDER_DRAGON_GROWL
                : Sound.BLOCK_END_PORTAL_SPAWN;
        playGlobalSound(openSound, 0.9f, scheduledRank == RiftType.S_RANK_RED_GATE ? 0.85f : 1.0f);

        plugin.getLogger().info("Scheduled " + scheduledRank.name() + " Rift opened [" + spawned.getShortId()
                + "] at " + scheduledLocation.getBlockX() + ", " + scheduledLocation.getBlockY() + ", "
                + scheduledLocation.getBlockZ() + " (Duration: " + activeDurationMinutes + "m, MobMult: "
                + activeMobMultiplier + "x, RewardMult: " + activeRewardMultiplier + "x).");
    }

    private void sendCountdownAlerts(int secondsLeft) {
        Map<String, String> placeholders = buildPlaceholders(formatReadableTime(secondsLeft));

        messageManager.broadcastRaw("broadcasts.rift-rank-upcoming", placeholders);
        if (scheduledRank == RiftType.S_RANK_RED_GATE) {
            messageManager.broadcastRaw("broadcasts.s-rank-alert", placeholders);
            messageManager.broadcastRaw("broadcasts.boss-warning", placeholders);
            playGlobalSound(Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 0.9f);
        } else if (scheduledRank == RiftType.A_RANK && (secondsLeft == 60 || secondsLeft == 10)) {
            messageManager.broadcastRaw("broadcasts.boss-warning", placeholders);
            playGlobalSound(Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.1f);
        }

        messageManager.broadcastTitle(
                "broadcasts.title-warning-main",
                "broadcasts.title-warning-sub",
                placeholders,
                300L,
                2800L,
                600L
        );
    }

    private void sendEndingSoonAlert(int secondsLeft) {
        Map<String, String> placeholders = buildPlaceholders(formatReadableTime(secondsLeft));
        messageManager.broadcastTitle(
                "broadcasts.title-ending-soon-main",
                "broadcasts.title-ending-soon-sub",
                placeholders,
                250L,
                2500L,
                500L
        );
    }

    private void finishActiveRift(boolean expiredByTimer) {
        RiftType finishedRank = this.scheduledRank;
        RiftInstance rift = this.activeRift;

        cleanupTrackedMobs();

        if (expiredByTimer && rift != null && rift.getState() != RiftState.ENDED
                && rift.getState() != RiftState.COLLAPSING) {
            rift.setState(RiftState.COLLAPSING);
        }

        if (finishedRank != null) {
            bossDamageTracker.endSessionsForRiftType(finishedRank, true);
        }

        if (expiredByTimer) {
            messageManager.broadcastPrefixed("rift.closed", Map.of());
        }

        scheduleNextWait();
        plugin.getLogger().info("Scheduled Rift closed. Next random Rift in " + formatReadableTime(timerSeconds) + ".");
    }

    private void cleanupTrackedMobs() {
        for (UUID id : trackedMobs) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null && entity.isValid() && !entity.isDead()) {
                entity.remove();
            }
        }
        trackedMobs.clear();
    }

    private void playGlobalSound(Sound sound, float volume, float pitch) {
        if (!messageManager.isBroadcastsEnabled()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    private Map<String, String> buildPlaceholders(String timeFormatted) {
        Map<String, String> map = new HashMap<>();
        RiftType rank = scheduledRank != null ? scheduledRank : RiftType.B_RANK;
        map.put("rank", formatRankBadge(rank));
        map.put("boss", BossDamageTracker.getBossNameForType(rank));
        map.put("time", timeFormatted);
        map.put("duration", String.valueOf(activeDurationMinutes));
        if (scheduledLocation != null) {
            map.put("x", String.valueOf(scheduledLocation.getBlockX()));
            map.put("y", String.valueOf(scheduledLocation.getBlockY()));
            map.put("z", String.valueOf(scheduledLocation.getBlockZ()));
        } else {
            map.put("x", "0");
            map.put("y", "0");
            map.put("z", "0");
        }
        return map;
    }

    private RiftType rollWeightedRank() {
        int total = WEIGHT_B + WEIGHT_A + WEIGHT_S;
        int roll = random.nextInt(total);
        if (roll < WEIGHT_B) {
            return RiftType.B_RANK;
        }
        if (roll < WEIGHT_B + WEIGHT_A) {
            return RiftType.A_RANK;
        }
        return RiftType.S_RANK_RED_GATE;
    }

    private int getDurationMinutes(RiftType type) {
        return switch (type) {
            case B_RANK -> 15;
            case A_RANK -> 20;
            case S_RANK_RED_GATE -> 30;
            case C_RANK -> 10;
            case E_RANK -> 8;
        };
    }

    private double getMobMultiplier(RiftType type) {
        return switch (type) {
            case B_RANK -> 1.0;
            case A_RANK -> 1.4;
            case S_RANK_RED_GATE -> 2.0;
            default -> 1.0;
        };
    }

    private double getRewardMultiplier(RiftType type) {
        return switch (type) {
            case B_RANK -> 1.0;
            case A_RANK -> 1.25;
            case S_RANK_RED_GATE -> 1.5;
            default -> 1.0;
        };
    }

    public static String formatRankBadge(RiftType type) {
        return switch (type) {
            case E_RANK -> "&7E-Rank";
            case C_RANK -> "&aC-Rank";
            case B_RANK -> "&bB-Rank";
            case A_RANK -> "&dA-Rank";
            case S_RANK_RED_GATE -> "&4&lS-Rank";
        };
    }

    public static String formatReadableTime(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        if (clamped >= 3600) {
            int hours = clamped / 3600;
            int mins = (clamped % 3600) / 60;
            return mins > 0 ? hours + "h " + mins + "m" : hours + "h";
        }
        if (clamped >= 60) {
            int mins = clamped / 60;
            int secs = clamped % 60;
            return secs > 0 ? mins + "m " + secs + "s" : mins + "m";
        }
        return clamped + "s";
    }
}
