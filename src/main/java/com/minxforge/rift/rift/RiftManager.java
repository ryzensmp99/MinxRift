package com.minxforge.rift.rift;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.core.DatabaseManager;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public final class RiftManager implements Listener {

    private final MinxRift plugin;
    private final ConfigManager configManager;
    private final DatabaseManager databaseManager;
    private final DungeonDimensionManager dungeonManager;
    private final Random random = new Random();

    private final Map<UUID, RiftInstance> activeRifts = new LinkedHashMap<>();
    private final Map<UUID, Long> portalCooldowns = new HashMap<>();
    private final Map<UUID, Location> pendingReturns = new HashMap<>();
    private final Map<UUID, UUID> playerToRift = new HashMap<>();
    private final Map<UUID, Location> playerReturnLocations = new HashMap<>();
    private final Map<UUID, UUID> riftHolograms = new HashMap<>();
    private final Map<UUID, UUID> riftBosses = new HashMap<>();
    private final Map<UUID, List<UUID>> riftMinions = new HashMap<>();
    private final Map<UUID, Boolean> bossSpawnedFlags = new HashMap<>();
    private final Map<UUID, BossBar> riftBossBars = new HashMap<>();
    private final Map<UUID, Set<UUID>> riftBossBarViewers = new HashMap<>();

    private BukkitTask lifecycleTask;
    private BukkitTask proximityTask;
    private int naturalSpawnTimerSeconds;

    public RiftManager(
            MinxRift plugin,
            ConfigManager configManager,
            DatabaseManager databaseManager,
            DungeonDimensionManager dungeonManager
    ) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.databaseManager = databaseManager;
        this.dungeonManager = dungeonManager;
    }

    public void start() {
        stopTasks();
        this.naturalSpawnTimerSeconds = 0;
        this.lifecycleTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickRifts, 20L, 20L);
        this.proximityTask = Bukkit.getScheduler().runTaskTimer(plugin, this::checkPortalProximity, 10L, 5L);
    }

    private void stopTasks() {
        if (lifecycleTask != null) {
            lifecycleTask.cancel();
            lifecycleTask = null;
        }
        if (proximityTask != null) {
            proximityTask.cancel();
            proximityTask = null;
        }
    }

    public void shutdown() {
        stopTasks();
        List<RiftInstance> copy = new ArrayList<>(activeRifts.values());
        for (RiftInstance rift : copy) {
            endRift(rift, true);
        }
        activeRifts.clear();
        portalCooldowns.clear();
        playerToRift.clear();
        playerReturnLocations.clear();
        riftHolograms.clear();
        riftBosses.clear();
        riftMinions.clear();
        bossSpawnedFlags.clear();
        riftBossBars.clear();
        riftBossBarViewers.clear();
    }

    public Collection<RiftInstance> getActiveRifts() {
        return Collections.unmodifiableCollection(activeRifts.values());
    }

    public RiftInstance spawnRift(RiftType type, Location requestedLocation) {
        if (type == null || requestedLocation == null || requestedLocation.getWorld() == null) {
            return null;
        }
        if (dungeonManager.isDungeonWorld(requestedLocation.getWorld())) {
            return null;
        }
        if (activeRifts.size() >= configManager.getMaxActiveRifts()) {
            return null;
        }

        Location gateLoc = requestedLocation.clone();
        gateLoc.setY(gateLoc.getY() + 2.0);

        int arenaIndex = dungeonManager.allocateArenaIndex();
        RiftInstance rift = new RiftInstance(
                arenaIndex,
                type,
                gateLoc,
                configManager.getDurationSeconds(type),
                configManager.getSpawningDurationSeconds(),
                configManager.getCollapsingDurationSeconds()
        );

        dungeonManager.buildArena(rift);

        activeRifts.put(rift.getId(), rift);
        bossSpawnedFlags.put(rift.getId(), Boolean.FALSE);
        riftMinions.put(rift.getId(), new ArrayList<>());
        riftBossBarViewers.put(rift.getId(), new HashSet<>());
        riftBossBars.put(rift.getId(), BossBar.bossBar(
                buildBossBarTitle(rift),
                1.0f,
                type.getBarColor(),
                BossBar.Overlay.NOTCHED_10
        ));

        spawnHologram(rift);

        World world = gateLoc.getWorld();
        if (world != null) {
            world.playSound(gateLoc, Sound.BLOCK_END_PORTAL_SPAWN, 1.5f, 0.8f);
        }

        if (plugin.getConfig().getBoolean("messages.broadcast-gate-events", true)) {
            Component msg = configManager.format("<gray>A </gray>"
                    + "<white>" + type.getDisplayName() + "</white>"
                    + "<gray> has manifested at </gray>"
                    + "<aqua>" + gateLoc.getBlockX() + ", " + gateLoc.getBlockY() + ", " + gateLoc.getBlockZ() + "</aqua>"
                    + "<gray> in </gray><white>" + (world != null ? world.getName() : "unknown") + "</white><gray>.</gray>");
            Bukkit.broadcast(msg);
        }

        return rift;
    }

    public boolean stopRift(String idOrPrefix) {
        if (idOrPrefix == null || idOrPrefix.isBlank()) {
            return false;
        }
        String target = idOrPrefix.toLowerCase();
        RiftInstance match = null;
        for (RiftInstance rift : activeRifts.values()) {
            if (rift.getId().toString().toLowerCase().startsWith(target)
                    || rift.getShortId().toLowerCase().startsWith(target)) {
                match = rift;
                break;
            }
        }
        if (match == null) {
            return false;
        }
        endRift(match, false);
        return true;
    }

    public int stopAllRifts() {
        List<RiftInstance> copy = new ArrayList<>(activeRifts.values());
        for (RiftInstance rift : copy) {
            endRift(rift, false);
        }
        return copy.size();
    }

    private void tickRifts() {
        handleNaturalSpawnTick();

        if (activeRifts.isEmpty()) {
            return;
        }

        int spawningSeconds = configManager.getSpawningDurationSeconds();
        double bossThreshold = Math.max(0.1, Math.min(0.85,
                plugin.getConfig().getDouble("gates.boss-phase-threshold-ratio", 0.35)));

        List<RiftInstance> toEnd = new ArrayList<>();

        for (RiftInstance rift : new ArrayList<>(activeRifts.values())) {
            rift.incrementSecond();

            switch (rift.getState()) {
                case SPAWNING -> {
                    if (rift.getRemainingActiveSeconds() > 0 && spawningSeconds <= 1) {
                        activateRift(rift);
                    } else if (shouldFinishSpawning(rift, spawningSeconds)) {
                        activateRift(rift);
                    }
                }
                case ACTIVE -> {
                    int total = Math.max(1, configManager.getDurationSeconds(rift.getType()));
                    double ratio = (double) rift.getRemainingActiveSeconds() / (double) total;
                    if (ratio <= bossThreshold && !Boolean.TRUE.equals(bossSpawnedFlags.get(rift.getId()))) {
                        startBossPhase(rift);
                    } else if (rift.getRemainingActiveSeconds() <= 0) {
                        startCollapsing(rift, false);
                    }
                }
                case BOSS_PHASE -> {
                    if (rift.getRemainingActiveSeconds() <= 0) {
                        startCollapsing(rift, false);
                    }
                }
                case COLLAPSING -> {
                    if (rift.getRemainingCollapseSeconds() <= 0) {
                        toEnd.add(rift);
                    }
                }
                case ENDED -> toEnd.add(rift);
            }

            if (rift.getState().isActive()) {
                rift.refreshBossBar();
                updateRiftBossBar(rift);
                updateHologram(rift);
            }
        }

        for (RiftInstance rift : toEnd) {
            endRift(rift, false);
        }
    }

    private final Map<UUID, Integer> spawningTicks = new HashMap<>();

    private boolean shouldFinishSpawning(RiftInstance rift, int spawningSeconds) {
        int elapsed = spawningTicks.getOrDefault(rift.getId(), 0) + 1;
        spawningTicks.put(rift.getId(), elapsed);
        return elapsed >= spawningSeconds;
    }

    private void activateRift(RiftInstance rift) {
        spawningTicks.remove(rift.getId());
        rift.setState(RiftState.ACTIVE);
        spawnWaveMinions(rift, 3 + rift.getType().getTierLevel());
        World world = rift.getGateLocation().getWorld();
        if (world != null) {
            world.playSound(rift.getGateLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.7f);
        }
    }

    private void startBossPhase(RiftInstance rift) {
        bossSpawnedFlags.put(rift.getId(), Boolean.TRUE);
        rift.setState(RiftState.BOSS_PHASE);
        spawnRiftBoss(rift);
        notifyParticipants(rift, configManager.format("<gold><bold>BOSS PHASE!</bold></gold> <yellow>"
                + rift.getType().getBossName() + " has awakened!</yellow>"));
    }

    private void startCollapsing(RiftInstance rift, boolean cleared) {
        if (rift.getState() == RiftState.COLLAPSING || rift.getState() == RiftState.ENDED) {
            return;
        }
        rift.setState(RiftState.COLLAPSING);
        if (cleared) {
            notifyParticipants(rift, configManager.format("<green><bold>GATE CLEARED!</bold></green> <gray>Return to the pad before the rift collapses in "
                    + configManager.getCollapsingDurationSeconds() + "s!</gray>"));
        } else {
            notifyParticipants(rift, configManager.format("<red><bold>GATE COLLAPSING!</bold></red> <gray>Evacuate within "
                    + configManager.getCollapsingDurationSeconds() + "s!</gray>"));
        }
    }

    private void endRift(RiftInstance rift, boolean immediateShutdown) {
        if (rift.getState() == RiftState.ENDED) {
            return;
        }
        rift.setState(RiftState.ENDED);
        activeRifts.remove(rift.getId());
        spawningTicks.remove(rift.getId());
        bossSpawnedFlags.remove(rift.getId());

        removeHologram(rift);
        despawnEntities(rift);
        evacuateParticipants(rift, immediateShutdown);
        clearBossBar(rift);
    }

    private void handleNaturalSpawnTick() {
        if (!plugin.getConfig().getBoolean("natural-spawns.enabled", false)) {
            return;
        }
        int interval = Math.max(60, plugin.getConfig().getInt("natural-spawns.interval-seconds", 600));
        naturalSpawnTimerSeconds++;
        if (naturalSpawnTimerSeconds < interval) {
            return;
        }
        naturalSpawnTimerSeconds = 0;

        if (activeRifts.size() >= configManager.getMaxActiveRifts()) {
            return;
        }

        String worldName = plugin.getConfig().getString("natural-spawns.world", "world");
        World world = Bukkit.getWorld(worldName);
        if (world == null || world.getPlayers().isEmpty()) {
            return;
        }

        int radius = Math.max(50, plugin.getConfig().getInt("natural-spawns.radius", 500));
        Location spawn = world.getSpawnLocation();
        double angle = random.nextDouble() * Math.PI * 2.0;
        double dist = 40.0 + random.nextDouble() * Math.max(10.0, radius - 40.0);
        int x = (int) Math.round(spawn.getX() + Math.cos(angle) * dist);
        int z = (int) Math.round(spawn.getZ() + Math.sin(angle) * dist);
        int y = world.getHighestBlockYAt(x, z) + 1;

        RiftType[] types = RiftType.values();
        RiftType chosen = types[random.nextInt(types.length)];
        spawnRift(chosen, new Location(world, x + 0.5, y, z + 0.5));
    }

    private void checkPortalProximity() {
        if (activeRifts.isEmpty()) {
            return;
        }

        long now = System.currentTimeMillis();
        double entryRadius = Math.max(1.2, plugin.getConfig().getDouble("gates.entry-radius", 2.5));
        double entryRadiusSq = entryRadius * entryRadius;
        double returnRadius = Math.max(1.2, plugin.getConfig().getDouble("gates.return-pad-radius", 2.4));
        double returnRadiusSq = returnRadius * returnRadius;

        for (Player player : Bukkit.getOnlinePlayers()) {
            Long cooldownUntil = portalCooldowns.get(player.getUniqueId());
            if (cooldownUntil != null && now < cooldownUntil) {
                continue;
            }

            UUID currentRiftId = playerToRift.get(player.getUniqueId());
            if (currentRiftId != null) {
                RiftInstance rift = activeRifts.get(currentRiftId);
                if (rift == null || !rift.getState().isActive()) {
                    exitRift(player, null);
                    continue;
                }
                Location returnPad = rift.getDungeonSpawnLocation();
                if (returnPad != null && returnPad.getWorld() != null
                        && returnPad.getWorld().equals(player.getWorld())
                        && returnPad.distanceSquared(player.getLocation()) <= returnRadiusSq) {
                    exitRift(player, rift);
                }
                continue;
            }

            for (RiftInstance rift : activeRifts.values()) {
                if (!rift.getState().isEnterable()) {
                    continue;
                }
                Location gateLoc = rift.getGateLocation();
                if (gateLoc.getWorld() == null || !gateLoc.getWorld().equals(player.getWorld())) {
                    continue;
                }
                if (gateLoc.distanceSquared(player.getLocation()) <= entryRadiusSq) {
                    enterRift(player, rift);
                    break;
                }
            }
        }
    }

    private void enterRift(Player player, RiftInstance rift) {
        Location dungeonSpawn = rift.getDungeonSpawnLocation();
        if (dungeonSpawn == null || dungeonSpawn.getWorld() == null) {
            return;
        }

        applyPortalCooldown(player);
        playerReturnLocations.put(player.getUniqueId(), player.getLocation().clone());
        playerToRift.put(player.getUniqueId(), rift.getId());

        player.teleport(dungeonSpawn);
        player.playSound(dungeonSpawn, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.9f);
        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 30, 0, false, false));

        player.showTitle(Title.title(
                Component.text(rift.getType().getDisplayName(), rift.getType().getChatColor(), TextDecoration.BOLD),
                Component.text("Defeat the guardian to clear the gate", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(1800), Duration.ofMillis(500))
        ));

        BossBar bar = riftBossBars.get(rift.getId());
        if (bar != null) {
            player.showBossBar(bar);
            Set<UUID> viewers = riftBossBarViewers.get(rift.getId());
            if (viewers != null) {
                viewers.add(player.getUniqueId());
            }
        }

        databaseManager.recordPlayerEntry(player.getUniqueId(), player.getName(), rift.getType());
    }

    private void exitRift(Player player, RiftInstance rift) {
        applyPortalCooldown(player);
        UUID playerId = player.getUniqueId();
        UUID previousRiftId = playerToRift.remove(playerId);
        Location returnLoc = playerReturnLocations.remove(playerId);

        if (returnLoc == null || returnLoc.getWorld() == null) {
            World fallback = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
            returnLoc = fallback != null ? fallback.getSpawnLocation() : null;
        }

        if (returnLoc != null) {
            player.teleport(returnLoc);
            player.playSound(returnLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.15f);
        }

        UUID barRiftId = rift != null ? rift.getId() : previousRiftId;
        if (barRiftId != null) {
            BossBar bar = riftBossBars.get(barRiftId);
            if (bar != null) {
                player.hideBossBar(bar);
            }
            Set<UUID> viewers = riftBossBarViewers.get(barRiftId);
            if (viewers != null) {
                viewers.remove(playerId);
            }
        }
    }

    private void evacuateParticipants(RiftInstance rift, boolean immediateShutdown) {
        List<UUID> inside = new ArrayList<>();
        for (Map.Entry<UUID, UUID> entry : playerToRift.entrySet()) {
            if (rift.getId().equals(entry.getValue())) {
                inside.add(entry.getKey());
            }
        }
        for (UUID uuid : inside) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                exitRift(player, rift);
                if (!immediateShutdown) {
                    player.sendMessage(configManager.format("<red>The dimensional gate has collapsed!</red>"));
                }
            } else {
                Location ret = playerReturnLocations.remove(uuid);
                playerToRift.remove(uuid);
                if (ret != null) {
                    pendingReturns.put(uuid, ret);
                }
            }
        }
    }

    private void applyPortalCooldown(Player player) {
        int cooldownSec = Math.max(1, plugin.getConfig().getInt("gates.portal-cooldown-seconds", 3));
        portalCooldowns.put(player.getUniqueId(), System.currentTimeMillis() + (cooldownSec * 1000L));
    }

    private void spawnWaveMinions(RiftInstance rift, int count) {
        Location spawn = rift.getDungeonSpawnLocation();
        if (spawn == null || spawn.getWorld() == null) {
            return;
        }
        World world = spawn.getWorld();
        List<UUID> minions = riftMinions.computeIfAbsent(rift.getId(), k -> new ArrayList<>());
        EntityType minionType = switch (rift.getType()) {
            case E_RANK -> EntityType.ZOMBIE;
            case C_RANK -> EntityType.SKELETON;
            case B_RANK -> EntityType.WITHER_SKELETON;
            case A_RANK -> EntityType.BLAZE;
            case S_RANK_RED_GATE -> EntityType.PIGLIN_BRUTE;
        };

        for (int i = 0; i < count; i++) {
            double angle = (2.0 * Math.PI * i) / Math.max(1, count);
            Location loc = spawn.clone().add(Math.cos(angle) * 6.0, 0.5, Math.sin(angle) * 6.0);
            Entity entity = world.spawnEntity(loc, minionType);
            if (entity instanceof LivingEntity living) {
                living.customName(Component.text("Rift Minion", rift.getType().getChatColor()));
                living.setCustomNameVisible(true);
                living.setRemoveWhenFarAway(false);
                minions.add(living.getUniqueId());
            }
        }
    }

    private void spawnRiftBoss(RiftInstance rift) {
        Location spawn = rift.getDungeonSpawnLocation();
        if (spawn == null || spawn.getWorld() == null) {
            return;
        }
        Location bossLoc = spawn.clone().add(0, 0.5, 6);
        Entity entity = spawn.getWorld().spawnEntity(bossLoc, rift.getType().getBossEntityType());
        if (entity instanceof LivingEntity boss) {
            boss.customName(Component.text(rift.getType().getBossName(), rift.getType().getChatColor(), TextDecoration.BOLD));
            boss.setCustomNameVisible(true);
            boss.setRemoveWhenFarAway(false);
            AttributeInstance maxHealth = boss.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealth != null) {
                maxHealth.setBaseValue(rift.getType().getBossHealth());
                boss.setHealth(rift.getType().getBossHealth());
            }
            riftBosses.put(rift.getId(), boss.getUniqueId());
        }
    }

    private void despawnEntities(RiftInstance rift) {
        UUID bossId = riftBosses.remove(rift.getId());
        if (bossId != null) {
            Entity boss = Bukkit.getEntity(bossId);
            if (boss != null) {
                boss.remove();
            }
        }
        List<UUID> minions = riftMinions.remove(rift.getId());
        if (minions != null) {
            for (UUID minionId : minions) {
                Entity minion = Bukkit.getEntity(minionId);
                if (minion != null) {
                    minion.remove();
                }
            }
        }
    }

    private void spawnHologram(RiftInstance rift) {
        Location holoLoc = rift.getGateLocation().clone().add(0.0, 2.8, 0.0);
        World world = holoLoc.getWorld();
        if (world == null) {
            return;
        }
        TextDisplay display = world.spawn(holoLoc, TextDisplay.class, entity -> {
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setBackgroundColor(Color.fromARGB(160, 15, 15, 25));
            entity.text(buildHologramText(rift));
        });
        riftHolograms.put(rift.getId(), display.getUniqueId());
    }

    private void updateHologram(RiftInstance rift) {
        UUID holoId = riftHolograms.get(rift.getId());
        if (holoId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(holoId);
        if (entity instanceof TextDisplay display) {
            display.text(buildHologramText(rift));
        }
    }

    private void removeHologram(RiftInstance rift) {
        UUID holoId = riftHolograms.remove(rift.getId());
        if (holoId != null) {
            Entity entity = Bukkit.getEntity(holoId);
            if (entity != null) {
                entity.remove();
            }
        }
    }

    private Component buildHologramText(RiftInstance rift) {
        return Component.text(rift.getType().getDisplayName(), rift.getType().getChatColor(), TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(rift.getState().getDisplayName(), rift.getState().getColor()))
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(Component.text(formatTime(rift.getState() == RiftState.COLLAPSING
                        ? rift.getRemainingCollapseSeconds()
                        : rift.getRemainingActiveSeconds()), NamedTextColor.WHITE));
    }

    private Component buildBossBarTitle(RiftInstance rift) {
        int seconds = rift.getState() == RiftState.COLLAPSING
                ? rift.getRemainingCollapseSeconds()
                : rift.getRemainingActiveSeconds();
        return Component.text(rift.getType().getDisplayName() + " - " + rift.getState().getDisplayName() + " (" + formatTime(seconds) + ")",
                rift.getType().getChatColor());
    }

    private void updateRiftBossBar(RiftInstance rift) {
        BossBar bar = riftBossBars.get(rift.getId());
        if (bar == null) {
            return;
        }
        bar.name(buildBossBarTitle(rift));
        float progress;
        switch (rift.getState()) {
            case SPAWNING -> {
                progress = 1.0f;
                bar.color(BossBar.Color.WHITE);
            }
            case ACTIVE -> {
                int total = Math.max(1, configManager.getDurationSeconds(rift.getType()));
                progress = (float) rift.getRemainingActiveSeconds() / (float) total;
                bar.color(rift.getType().getBarColor());
            }
            case BOSS_PHASE -> {
                int total = Math.max(1, configManager.getDurationSeconds(rift.getType()));
                progress = (float) rift.getRemainingActiveSeconds() / (float) total;
                bar.color(BossBar.Color.YELLOW);
            }
            case COLLAPSING -> {
                int collapseTotal = Math.max(1, configManager.getCollapsingDurationSeconds());
                progress = (float) rift.getRemainingCollapseSeconds() / (float) collapseTotal;
                bar.color(BossBar.Color.RED);
            }
            default -> progress = 0.0f;
        }
        bar.progress(Math.max(0.0f, Math.min(1.0f, progress)));
    }

    private void clearBossBar(RiftInstance rift) {
        BossBar bar = riftBossBars.remove(rift.getId());
        Set<UUID> viewers = riftBossBarViewers.remove(rift.getId());
        if (bar != null && viewers != null) {
            for (UUID viewerId : viewers) {
                Player player = Bukkit.getPlayer(viewerId);
                if (player != null) {
                    player.hideBossBar(bar);
                }
            }
        }
    }

    private void notifyParticipants(RiftInstance rift, Component message) {
        for (Map.Entry<UUID, UUID> entry : playerToRift.entrySet()) {
            if (rift.getId().equals(entry.getValue())) {
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player != null) {
                    player.sendMessage(message);
                }
            }
        }
    }

    private String formatTime(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        int minutes = clamped / 60;
        int seconds = clamped % 60;
        return String.format("%02d:%02d", minutes, seconds);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        UUID deadId = event.getEntity().getUniqueId();
        for (Map.Entry<UUID, UUID> entry : new ArrayList<>(riftBosses.entrySet())) {
            if (deadId.equals(entry.getValue())) {
                RiftInstance rift = activeRifts.get(entry.getKey());
                riftBosses.remove(entry.getKey());
                if (rift != null) {
                    startCollapsing(rift, true);
                }
                return;
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        portalCooldowns.remove(playerId);
        UUID riftId = playerToRift.remove(playerId);
        Location returnLoc = playerReturnLocations.remove(playerId);
        if (riftId != null) {
            BossBar bar = riftBossBars.get(riftId);
            if (bar != null) {
                player.hideBossBar(bar);
            }
            Set<UUID> viewers = riftBossBarViewers.get(riftId);
            if (viewers != null) {
                viewers.remove(playerId);
            }
            if (returnLoc != null) {
                pendingReturns.put(playerId, returnLoc);
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Location pending = pendingReturns.remove(player.getUniqueId());
        if (pending != null && pending.getWorld() != null) {
            Bukkit.getScheduler().runTask(plugin, () -> player.teleport(pending));
        } else if (dungeonManager.isDungeonWorld(player.getWorld())) {
            World fallback = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
            if (fallback != null) {
                Bukkit.getScheduler().runTask(plugin, () -> player.teleport(fallback.getSpawnLocation()));
            }
        }
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        if (dungeonManager.isDungeonWorld(event.getRespawnLocation().getWorld()) || playerToRift.containsKey(playerId)) {
            UUID riftId = playerToRift.remove(playerId);
            Location returnLoc = playerReturnLocations.remove(playerId);
            if (riftId != null) {
                BossBar bar = riftBossBars.get(riftId);
                if (bar != null) {
                    player.hideBossBar(bar);
                }
            }
            if (returnLoc != null && returnLoc.getWorld() != null) {
                event.setRespawnLocation(returnLoc);
            } else if (!Bukkit.getWorlds().isEmpty()) {
                event.setRespawnLocation(Bukkit.getWorlds().get(0).getSpawnLocation());
            }
        }
    }
}
