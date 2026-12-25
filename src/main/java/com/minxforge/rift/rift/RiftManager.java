package com.minxforge.rift.rift;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.core.DatabaseManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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
        spawnHologram(rift);

        activeRifts.put(rift.getId(), rift);
        databaseManager.recordRiftStart(rift);

        World gateWorld = gateLoc.getWorld();
        if (gateWorld != null) {
            gateWorld.playSound(gateLoc, Sound.BLOCK_END_PORTAL_SPAWN, 1.4f, type == RiftType.S_RANK_RED_GATE ? 0.6f : 1.0f);
        }

        if (configManager.isBroadcastGateEvents()) {
            String coords = String.format("%d, %d, %d", gateLoc.getBlockX(), gateLoc.getBlockY(), gateLoc.getBlockZ());
            String worldName = gateWorld != null ? gateWorld.getName() : "world";
            Bukkit.broadcast(configManager.format(
                    "<white>A </white><bold>" + rankTag(type) + "</bold><white> has manifested at </white>"
                            + "<aqua>" + coords + "</aqua><gray> (" + worldName + ")</gray><white>!</white>"
            ));
        }

        return rift;
    }

    private void spawnHologram(RiftInstance rift) {
        Location gateLoc = rift.getGateLocation();
        World world = gateLoc.getWorld();
        if (world == null) {
            return;
        }
        Location holoLoc = gateLoc.clone().add(0.0, 3.2, 0.0);
        TextDisplay display = world.spawn(holoLoc, TextDisplay.class, td -> {
            td.text(rift.buildHologramText());
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setSeeThrough(false);
            td.setDefaultBackground(false);
            td.setBackgroundColor(Color.fromARGB(135, 10, 10, 22));
            td.setPersistent(false);
        });
        rift.setHologramEntityId(display.getUniqueId());
    }

    private void updateHologram(RiftInstance rift) {
        UUID holoId = rift.getHologramEntityId();
        if (holoId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(holoId);
        if (entity instanceof TextDisplay display) {
            display.text(rift.buildHologramText());
        }
    }

    private void removeHologram(RiftInstance rift) {
        UUID holoId = rift.getHologramEntityId();
        if (holoId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(holoId);
        if (entity != null) {
            entity.remove();
        }
        rift.setHologramEntityId(null);
    }

    private void tickRifts() {
        if (configManager.isNaturalSpawnsEnabled() && activeRifts.size() < configManager.getMaxActiveRifts()) {
            naturalSpawnTimerSeconds++;
            if (naturalSpawnTimerSeconds >= configManager.getNaturalSpawnIntervalSeconds()) {
                naturalSpawnTimerSeconds = 0;
                tryNaturalSpawn();
            }
        }

        List<RiftInstance> snapshot = new ArrayList<>(activeRifts.values());
        for (RiftInstance rift : snapshot) {
            rift.incrementSecond();

            switch (rift.getState()) {
                case SPAWNING -> {
                    if (rift.getStateElapsedSeconds() >= rift.getSpawningDurationSeconds()) {
                        transitionState(rift, RiftState.ACTIVE);
                    }
                }
                case ACTIVE -> {
                    int remaining = rift.getRemainingActiveSeconds();
                    int threshold = (int) Math.ceil(rift.getTotalDurationSeconds() * configManager.getBossPhaseThresholdRatio());
                    if (remaining <= threshold) {
                        transitionState(rift, RiftState.BOSS_PHASE);
                    }
                }
                case BOSS_PHASE -> {
                    if (rift.isBossDefeated() || rift.getRemainingActiveSeconds() <= 0) {
                        transitionState(rift, RiftState.COLLAPSING);
                    }
                }
                case COLLAPSING -> {
                    if (rift.getRemainingCollapseSeconds() <= 0) {
                        endRift(rift);
                        continue;
                    }
                    playCollapsePulse(rift);
                }
                case ENDED -> {
                    activeRifts.remove(rift.getId());
                    continue;
                }
            }

            rift.refreshBossBar();
            updateHologram(rift);
        }
    }

    private void transitionState(RiftInstance rift, RiftState nextState) {
        rift.setState(nextState);
        Location gateLoc = rift.getGateLocation();
        World gateWorld = gateLoc.getWorld();

        switch (nextState) {
            case ACTIVE -> {
                if (gateWorld != null) {
                    gateWorld.playSound(gateLoc, Sound.BLOCK_PORTAL_TRIGGER, 1.0f, 1.0f);
                }
            }
            case BOSS_PHASE -> {
                spawnRiftBoss(rift);
                Title bossTitle = Title.title(
                        Component.text("BOSS AWAKENED", NamedTextColor.RED, TextDecoration.BOLD),
                        Component.text(rift.getType().getBossName(), rift.getType().getChatColor()),
                        Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(600))
                );
                for (UUID uuid : rift.getParticipants()) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null && player.isOnline()) {
                        player.showTitle(bossTitle);
                        player.playSound(player.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.9f, 0.85f);
                    }
                }
            }
            case COLLAPSING -> {
                if (gateWorld != null) {
                    gateWorld.playSound(gateLoc, Sound.BLOCK_BEACON_DEACTIVATE, 1.2f, 0.6f);
                }
                Component msg = configManager.format(
                        rift.isBossDefeated()
                                ? "<green>Gate cleared! Collapsing in " + rift.getCollapsingDurationSeconds() + "s...</green>"
                                : "<red>The dimensional gate is collapsing in " + rift.getCollapsingDurationSeconds() + "s! Evacuate!</red>"
                );
                for (UUID uuid : rift.getParticipants()) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null && player.isOnline()) {
                        player.sendMessage(msg);
                        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 0.7f);
                    }
                }
            }
            default -> {
                // Handled by endRift()
            }
        }
    }

    private void spawnRiftBoss(RiftInstance rift) {
        if (rift.isBossSpawned()) {
            return;
        }
        Location center = rift.getDungeonCenterLocation();
        if (center == null || center.getWorld() == null) {
            return;
        }
        World world = center.getWorld();
        center.getChunk().load();

        RiftType type = rift.getType();
        Entity spawned = world.spawnEntity(center, type.getBossEntityType());
        if (spawned instanceof LivingEntity boss) {
            boss.customName(Component.text(type.getBossName(), type.getChatColor(), TextDecoration.BOLD));
            boss.setCustomNameVisible(true);
            boss.setPersistent(false);
            boss.setRemoveWhenFarAway(false);

            applyMaxHealth(boss, type.getBossHealth());
            boss.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, Integer.MAX_VALUE, 0, false, false));
            boss.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, Integer.MAX_VALUE, 0, false, false));
            if (type.getTierLevel() >= 3) {
                boss.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, Integer.MAX_VALUE, Math.min(2, type.getTierLevel() - 3), false, false));
            }
            rift.setBossEntityId(boss.getUniqueId());
            rift.setBossSpawned(true);
        }

        int minionCount = Math.min(4, 1 + type.getTierLevel() / 2);
        EntityType minionType = type.getTierLevel() >= 4 ? EntityType.WITHER_SKELETON : EntityType.ZOMBIE;
        for (int i = 0; i < minionCount; i++) {
            double angle = (2.0 * Math.PI / minionCount) * i;
            Location mLoc = center.clone().add(Math.cos(angle) * 4.5, 0.0, Math.sin(angle) * 4.5);
            Entity minionEntity = world.spawnEntity(mLoc, minionType);
            if (minionEntity instanceof LivingEntity minion) {
                minion.customName(Component.text("Rift Guardian", NamedTextColor.GRAY));
                minion.setCustomNameVisible(false);
                minion.setPersistent(false);
                minion.setRemoveWhenFarAway(false);
                applyMaxHealth(minion, 24.0 + type.getTierLevel() * 10.0);
                rift.addMinion(minion.getUniqueId());
            }
        }
    }

    private void applyMaxHealth(LivingEntity entity, double maxHealth) {
        Attribute attribute = Registry.ATTRIBUTE.get(NamespacedKey.minecraft("max_health"));
        if (attribute == null) {
            attribute = Registry.ATTRIBUTE.get(NamespacedKey.minecraft("generic.max_health"));
        }
        if (attribute != null) {
            AttributeInstance instance = entity.getAttribute(attribute);
            if (instance != null) {
                instance.setBaseValue(maxHealth);
                entity.setHealth(maxHealth);
            }
        }
    }

    private void playCollapsePulse(RiftInstance rift) {
        for (UUID uuid : rift.getParticipants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                player.playSound(player.getLocation(), Sound.BLOCK_PORTAL_AMBIENT, 0.6f, 0.6f);
            }
        }
    }

    private void checkPortalProximity() {
        if (activeRifts.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        long cooldownMillis = configManager.getPortalCooldownSeconds() * 1000L;
        double entryRadiusSq = configManager.getGateEntryRadius() * configManager.getGateEntryRadius();
        double returnRadiusSq = configManager.getReturnPadRadius() * configManager.getReturnPadRadius();

        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID playerId = player.getUniqueId();
            long lastUse = portalCooldowns.getOrDefault(playerId, 0L);
            if (now - lastUse < cooldownMillis) {
                continue;
            }

            Location playerLoc = player.getLocation();
            World playerWorld = playerLoc.getWorld();
            if (playerWorld == null) {
                continue;
            }

            if (dungeonManager.isDungeonWorld(playerWorld)) {
                RiftInstance currentRift = findRiftByParticipant(playerId);
                if (currentRift != null && currentRift.getDungeonSpawnLocation() != null) {
                    Location pad = currentRift.getDungeonSpawnLocation();
                    if (pad.getWorld() != null && pad.getWorld().equals(playerWorld)
                            && pad.distanceSquared(playerLoc) <= returnRadiusSq && player.isSneaking()) {
                        exitRift(player, currentRift, now);
                    }
                }
                continue;
            }

            for (RiftInstance rift : activeRifts.values()) {
                if (!rift.getState().isEnterable()) {
                    continue;
                }
                Location gateLoc = rift.getGateLocation();
                if (gateLoc.getWorld() == null || !gateLoc.getWorld().equals(playerWorld)) {
                    continue;
                }
                if (gateLoc.distanceSquared(playerLoc) <= entryRadiusSq) {
                    enterRift(player, rift, now);
                    break;
                }
            }
        }
    }

    private void enterRift(Player player, RiftInstance rift, long now) {
        Location dest = rift.getDungeonSpawnLocation();
        if (dest == null || dest.getWorld() == null) {
            return;
        }
        Location returnLoc = player.getLocation().clone();
        portalCooldowns.put(player.getUniqueId(), now);
        dest.getChunk().load();

        rift.addParticipant(player, returnLoc);
        player.teleport(dest);
        player.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.85f);
        player.showTitle(Title.title(
                Component.text(rift.getType().getDisplayName(), rift.getType().getChatColor(), TextDecoration.BOLD),
                Component.text("Sneak on the glowing pad to exit", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(2), Duration.ofMillis(500))
        ));

        databaseManager.recordPlayerEntry(player.getUniqueId(), player.getName());
    }

    private void exitRift(Player player, RiftInstance rift, long now) {
        portalCooldowns.put(player.getUniqueId(), now);
        Location returnLoc = rift.removeParticipant(player);
        if (returnLoc == null || returnLoc.getWorld() == null) {
            returnLoc = getFallbackSpawn();
        }
        player.teleport(returnLoc);
        player.playSound(returnLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.15f);
        player.sendMessage(configManager.format("<gray>You have exited the dimensional gate.</gray>"));
    }

    public boolean stopRiftByPrefix(String shortIdPrefix) {
        if (shortIdPrefix == null || shortIdPrefix.isBlank()) {
            return false;
        }
        String lowered = shortIdPrefix.trim().toLowerCase();
        for (RiftInstance rift : new ArrayList<>(activeRifts.values())) {
            if (rift.getId().toString().toLowerCase().startsWith(lowered)) {
                endRift(rift);
                return true;
            }
        }
        return false;
    }

    public int stopAllRifts() {
        List<RiftInstance> snapshot = new ArrayList<>(activeRifts.values());
        for (RiftInstance rift : snapshot) {
            endRift(rift);
        }
        return snapshot.size();
    }

    public void endRift(RiftInstance rift) {
        if (rift == null || rift.getState() == RiftState.ENDED) {
            return;
        }
        rift.setState(RiftState.ENDED);
        activeRifts.remove(rift.getId());

        // Evacuate all participants safely
        for (UUID uuid : new ArrayList<>(rift.getParticipants())) {
            Location returnLoc = rift.removeParticipantById(uuid);
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                player.hideBossBar(rift.getBossBar());
                Location safeDest = (returnLoc != null && returnLoc.getWorld() != null) ? returnLoc : getFallbackSpawn();
                player.teleport(safeDest);
                player.playSound(safeDest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.7f);
                player.sendMessage(configManager.format("<gray>The </gray>" + rankTag(rift.getType()) + "<gray> has closed.</gray>"));
            } else if (returnLoc != null) {
                pendingReturns.put(uuid, returnLoc);
            }
        }

        // Ensure no BossBar viewers remain attached
        for (UUID viewerId : new ArrayList<>(rift.getBossBarViewers())) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null && viewer.isOnline()) {
                viewer.hideBossBar(rift.getBossBar());
            }
        }

        removeHologram(rift);
        removeRiftEntities(rift);
        dungeonManager.clearArena(rift);
        databaseManager.recordRiftEnd(rift);
    }

    private void removeRiftEntities(RiftInstance rift) {
        if (rift.getBossEntityId() != null) {
            Entity boss = Bukkit.getEntity(rift.getBossEntityId());
            if (boss != null) {
                boss.remove();
            }
            rift.setBossEntityId(null);
        }
        for (UUID minionId : rift.getMinionIds()) {
            Entity minion = Bukkit.getEntity(minionId);
            if (minion != null) {
                minion.remove();
            }
        }
        rift.clearMinionIds();
    }

    private void tryNaturalSpawn() {
        World world = Bukkit.getWorld(configManager.getNaturalSpawnWorld());
        if (world == null) {
            return;
        }
        int radius = configManager.getNaturalSpawnRadius();
        int x = random.nextInt(radius * 2 + 1) - radius;
        int z = random.nextInt(radius * 2 + 1) - radius;
        int y = world.getHighestBlockYAt(x, z) + 1;
        Location loc = new Location(world, x + 0.5, y, z + 0.5);
        RiftType[] types = RiftType.values();
        RiftType chosen = types[random.nextInt(types.length)];
        spawnRift(chosen, loc);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityDeath(EntityDeathEvent event) {
        UUID deadId = event.getEntity().getUniqueId();
        for (RiftInstance rift : activeRifts.values()) {
            if (deadId.equals(rift.getBossEntityId())) {
                rift.setBossDefeated(true);
                rift.setBossEntityId(null);

                Title victoryTitle = Title.title(
                        Component.text("RIFT CLEARED", NamedTextColor.GREEN, TextDecoration.BOLD),
                        Component.text(rift.getType().getBossName() + " defeated!", NamedTextColor.GOLD),
                        Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(600))
                );

                for (UUID visitorId : rift.getAllVisitors()) {
                    Player visitor = Bukkit.getPlayer(visitorId);
                    if (visitor != null && visitor.isOnline()) {
                        visitor.showTitle(victoryTitle);
                        visitor.playSound(visitor.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.8f, 1.4f);
                        databaseManager.recordPlayerClear(visitorId, visitor.getName(), rift.getType());
                    }
                }

                if (configManager.isBroadcastGateEvents()) {
                    Bukkit.broadcast(configManager.format(
                            "<green>The </green>" + rankTag(rift.getType()) + "<green> has been cleared!</green>"
                    ));
                }
                transitionState(rift, RiftState.COLLAPSING);
                break;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        portalCooldowns.remove(uuid);

        RiftInstance rift = findRiftByParticipant(uuid);
        if (rift != null) {
            Location returnLoc = rift.removeParticipant(player);
            if (returnLoc != null) {
                pendingReturns.put(uuid, returnLoc);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        Location pending = pendingReturns.remove(uuid);
        if (pending != null && pending.getWorld() != null) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    player.teleport(pending);
                }
            });
            return;
        }
        if (dungeonManager.isDungeonWorld(player.getWorld()) && findRiftByParticipant(uuid) == null) {
            Location fallback = getFallbackSpawn();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    player.teleport(fallback);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        RiftInstance rift = findRiftByParticipant(player.getUniqueId());
        if (rift != null) {
            Location returnLoc = rift.removeParticipant(player);
            event.setRespawnLocation(returnLoc != null && returnLoc.getWorld() != null ? returnLoc : getFallbackSpawn());
        }
    }

    private RiftInstance findRiftByParticipant(UUID playerId) {
        for (RiftInstance rift : activeRifts.values()) {
            if (rift.getParticipants().contains(playerId)) {
                return rift;
            }
        }
        return null;
    }

    private Location getFallbackSpawn() {
        for (World world : Bukkit.getWorlds()) {
            if (!dungeonManager.isDungeonWorld(world)) {
                return world.getSpawnLocation();
            }
        }
        return Bukkit.getWorlds().getFirst().getSpawnLocation();
    }

    private String rankTag(RiftType type) {
        return switch (type) {
            case E_RANK -> "<gray>E-Rank Gate</gray>";
            case C_RANK -> "<green>C-Rank Gate</green>";
            case B_RANK -> "<aqua>B-Rank Gate</aqua>";
            case A_RANK -> "<light_purple>A-Rank Gate</light_purple>";
            case S_RANK_RED_GATE -> "<red>S-Rank Red Gate</red>";
        };
    }

    public Collection<RiftInstance> getActiveRifts() {
        return Collections.unmodifiableCollection(activeRifts.values());
    }

    public void shutdown() {
        stopTasks();
        stopAllRifts();
        portalCooldowns.clear();
        pendingReturns.clear();
    }
}
