package com.minxforge.rift.rift;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.jetbrains.annotations.NotNull;

import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

public final class DungeonDimensionManager implements Listener {

    private final MinxRift plugin;
    private final ConfigManager configManager;
    private final AtomicInteger arenaCounter = new AtomicInteger(1);
    private World dungeonWorld;

    public DungeonDimensionManager(MinxRift plugin, ConfigManager configManager) {
        this.plugin = plugin;
        this.configManager = configManager;
    }

    public World ensureWorldLoaded() {
        String worldName = configManager.getDungeonWorldName();
        World existing = Bukkit.getWorld(worldName);
        if (existing != null) {
            configureWorldRules(existing);
            this.dungeonWorld = existing;
            return existing;
        }

        WorldCreator creator = new WorldCreator(worldName);
        creator.environment(World.Environment.NORMAL);
        creator.generateStructures(false);
        creator.generator(new VoidChunkGenerator());
        World created = creator.createWorld();
        if (created == null) {
            throw new IllegalStateException("Failed to create dungeon dimension world: " + worldName);
        }
        configureWorldRules(created);
        this.dungeonWorld = created;
        plugin.getLogger().info("Created void dungeon dimension '" + worldName + "'.");
        return created;
    }

    private void configureWorldRules(World world) {
        world.setDifficulty(Difficulty.HARD);
        world.setTime(18_000L);
        world.setStorm(false);
        world.setThundering(false);
        world.setAutoSave(true);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.DO_PATROL_SPAWNING, false);
        world.setGameRule(GameRule.DO_TRADER_SPAWNING, false);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
    }

    public int allocateArenaIndex() {
        return arenaCounter.getAndIncrement();
    }

    public void buildArena(RiftInstance rift) {
        World world = ensureWorldLoaded();
        RiftType type = rift.getType();
        int radius = type.getArenaRadius();
        int centerX = rift.getArenaIndex() * configManager.getArenaSpacing();
        int baseY = configManager.getArenaBaseY();
        int centerZ = 0;

        Material floor = type.getFloorMaterial();
        Material accent = type.getAccentMaterial();
        Material pillar = type.getPillarMaterial();
        Material wall = type.getWallMaterial();
        Material glow = type.getAmbientGlowMaterial();

        int radiusSq = radius * radius;
        int innerWallSq = (radius - 1) * (radius - 1);

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int distSq = dx * dx + dz * dz;
                if (distSq > radiusSq) {
                    continue;
                }
                int wx = centerX + dx;
                int wz = centerZ + dz;

                // Solid sub-floor and patterned surface floor
                world.getBlockAt(wx, baseY - 1, wz).setType(pillar, false);
                boolean accentPattern = distSq <= 9 || ((Math.abs(dx) == Math.abs(dz)) && distSq <= (radius - 2) * (radius - 2));
                world.getBlockAt(wx, baseY, wz).setType(accentPattern ? accent : floor, false);

                // Clear interior space cleanly
                for (int dy = 1; dy <= 7; dy++) {
                    world.getBlockAt(wx, baseY + dy, wz).setType(Material.AIR, false);
                }

                // Perimeter rim wall
                if (distSq > innerWallSq) {
                    world.getBlockAt(wx, baseY + 1, wz).setType(pillar, false);
                    world.getBlockAt(wx, baseY + 2, wz).setType(wall, false);
                    if ((dx + dz) % 3 == 0) {
                        world.getBlockAt(wx, baseY + 3, wz).setType(glow, false);
                    }
                }
            }
        }

        // Four corner-aligned glowing obelisk pillars framing the boss arena
        int pillarOffset = Math.max(5, radius - 5);
        int[][] corners = {
                {pillarOffset, pillarOffset},
                {-pillarOffset, pillarOffset},
                {pillarOffset, -pillarOffset},
                {-pillarOffset, -pillarOffset}
        };
        for (int[] corner : corners) {
            int px = centerX + corner[0];
            int pz = centerZ + corner[1];
            for (int dy = 1; dy <= 5; dy++) {
                world.getBlockAt(px, baseY + dy, pz).setType(dy == 5 ? glow : pillar, false);
            }
        }

        // Mark the return pad near the south entrance edge
        int spawnZ = centerZ + radius - 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Material padMat = (dx == 0 && dz == 0) ? glow : Material.CRYING_OBSIDIAN;
                world.getBlockAt(centerX + dx, baseY, spawnZ + dz).setType(padMat, false);
            }
        }

        Location centerLocation = new Location(world, centerX + 0.5, baseY + 1.0, centerZ + 0.5, 0.0f, 0.0f);
        Location spawnLocation = new Location(world, centerX + 0.5, baseY + 1.0, spawnZ + 0.5, 180.0f, 0.0f);
        rift.setDungeonCenterLocation(centerLocation);
        rift.setDungeonSpawnLocation(spawnLocation);
    }

    public void clearArena(RiftInstance rift) {
        World world = getDungeonWorld();
        if (world == null) {
            return;
        }
        int radius = rift.getType().getArenaRadius() + 2;
        int centerX = rift.getArenaIndex() * configManager.getArenaSpacing();
        int baseY = configManager.getArenaBaseY();
        int centerZ = 0;

        // Remove any lingering non-player entities inside the arena bounding box
        Location center = new Location(world, centerX + 0.5, baseY + 3.0, centerZ + 0.5);
        if (center.getChunk().isLoaded()) {
            for (Entity entity : world.getNearbyEntities(center, radius, 12.0, radius)) {
                if (!(entity instanceof Player)) {
                    entity.remove();
                }
            }
        }

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int wx = centerX + dx;
                int wz = centerZ + dz;
                for (int dy = -1; dy <= 7; dy++) {
                    Block block = world.getBlockAt(wx, baseY + dy, wz);
                    if (!block.getType().isAir()) {
                        block.setType(Material.AIR, false);
                    }
                }
            }
        }
    }

    public World getDungeonWorld() {
        if (dungeonWorld == null) {
            dungeonWorld = Bukkit.getWorld(configManager.getDungeonWorldName());
        }
        return dungeonWorld;
    }

    public boolean isDungeonWorld(World world) {
        return world != null && world.getName().equalsIgnoreCase(configManager.getDungeonWorldName());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockBreak(BlockBreakEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockMultiPlace(BlockMultiPlaceEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockIgnite(BlockIgniteEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockBurn(BlockBurnEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockSpread(BlockSpreadEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockFade(BlockFadeEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.blockList().clear();
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (isDungeonWorld(event.getLocation().getWorld())) {
            event.blockList().clear();
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (isDungeonWorld(event.getBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        if (isDungeonWorld(event.getEntity().getWorld())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onPhysicalInteract(PlayerInteractEvent event) {
        if (event.getAction() == Action.PHYSICAL && event.getClickedBlock() != null
                && isDungeonWorld(event.getClickedBlock().getWorld())) {
            event.setCancelled(true);
        }
    }

    private static final class VoidChunkGenerator extends ChunkGenerator {

        @Override
        public boolean canSpawn(@NotNull World world, int x, int z) {
            return true;
        }

        @Override
        public Location getFixedSpawnLocation(@NotNull World world, @NotNull Random random) {
            return new Location(world, 0.5, 65.0, 0.5);
        }

        @Override
        public void generateNoise(@NotNull WorldInfo worldInfo, @NotNull Random random, int chunkX, int chunkZ, @NotNull ChunkData chunkData) {
            // Void dimension - no terrain noise generated
        }

        @Override
        public void generateSurface(@NotNull WorldInfo worldInfo, @NotNull Random random, int chunkX, int chunkZ, @NotNull ChunkData chunkData) {
            // Void dimension - no surface generated
        }

        @Override
        public void generateBedrock(@NotNull WorldInfo worldInfo, @NotNull Random random, int chunkX, int chunkZ, @NotNull ChunkData chunkData) {
            // Void dimension - no bedrock generated
        }

        @Override
        public void generateCaves(@NotNull WorldInfo worldInfo, @NotNull Random random, int chunkX, int chunkZ, @NotNull ChunkData chunkData) {
            // Void dimension - no caves generated
        }
    }
}
