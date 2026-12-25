package com.minxforge.rift.fx; 

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.core.ConfigManager;
import com.minxforge.rift.rift.RiftInstance;
import com.minxforge.rift.rift.RiftManager;
import com.minxforge.rift.rift.RiftState;
import com.minxforge.rift.rift.RiftType;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

public final class VortexParticleEngine {

    private final MinxRift plugin;
    private final ConfigManager configManager;
    private final RiftManager riftManager;

    private BukkitTask task;
    private double phase;

    public VortexParticleEngine(MinxRift plugin, ConfigManager configManager, RiftManager riftManager) {
        this.plugin = plugin;
        this.configManager = configManager;
        this.riftManager = riftManager;
    }

    public void start() {
        stop();
        this.task = org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, this::renderTick, 0L, 2L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void renderTick() {
        if (riftManager.getActiveRifts().isEmpty()) {
            return;
        }
        phase += 0.22;
        if (phase >= Math.PI * 200.0) {
            phase = 0.0;
        }

        double viewDistSq = configManager.getParticleViewDistance() * configManager.getParticleViewDistance();
        int ringPoints = configManager.getRingPoints();
        int helixStrands = configManager.getHelixStrands();

        for (RiftInstance rift : riftManager.getActiveRifts()) {
            if (!rift.getState().isActive()) {
                continue;
            }
            Location gateLoc = rift.getGateLocation();
            World gateWorld = gateLoc.getWorld();
            if (gateWorld != null && hasNearbyViewer(gateWorld, gateLoc, viewDistSq)) {
                renderGateVortex(gateWorld, gateLoc, rift.getType(), rift.getState(), ringPoints, helixStrands);
            }

            Location spawnLoc = rift.getDungeonSpawnLocation();
            if (spawnLoc != null && spawnLoc.getWorld() != null
                    && hasNearbyViewer(spawnLoc.getWorld(), spawnLoc, viewDistSq)) {
                renderReturnPad(spawnLoc.getWorld(), spawnLoc, rift.getType());
            }
        }
    }

    private void renderGateVortex(World world, Location center, RiftType type, RiftState state, int ringPoints, int helixStrands) {
        double yawRad = Math.toRadians(center.getYaw());
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);

        boolean collapsing = state == RiftState.COLLAPSING;
        boolean bossPhase = state == RiftState.BOSS_PHASE;

        double pulse = 1.0 + Math.sin(phase * (collapsing ? 4.0 : 1.5)) * (collapsing ? 0.14 : 0.06);
        double rx = 1.55 * pulse;
        double ry = 2.45 * pulse;

        Color outerColor = collapsing ? Color.fromRGB(255, 30, 30) : type.getPrimaryColor();
        Color innerColor = bossPhase ? Color.fromRGB(255, 205, 45) : type.getSecondaryColor();
        Particle.DustOptions outerDust = new Particle.DustOptions(outerColor, collapsing ? 1.5f : 1.2f);
        Particle.DustOptions innerDust = new Particle.DustOptions(innerColor, 1.0f);

        double cx = center.getX();
        double cy = center.getY();
        double cz = center.getZ();

        // Outer rotating dimensional ellipse ring
        for (int i = 0; i < ringPoints; i++) {
            double theta = (2.0 * Math.PI * i / ringPoints) + (phase * 0.45);
            double ex = rx * Math.cos(theta);
            double ey = ry * Math.sin(theta);
            double px = cx + ex * rightX;
            double py = cy + ey;
            double pz = cz + ex * rightZ;
            world.spawnParticle(Particle.DUST, px, py, pz, 1, 0.0, 0.0, 0.0, 0.0, outerDust);
        }

        // 3D counter-rotating helix spirals converging around the gate plane
        for (int strand = 0; strand < helixStrands; strand++) {
            double strandOffset = (2.0 * Math.PI * strand) / helixStrands;
            for (int step = 0; step < 10; step++) {
                double t = step / 10.0;
                double angle = phase * (collapsing ? 2.6 : 1.4) + strandOffset + t * Math.PI * 2.0;
                double spiralRadius = 0.25 + (1.0 - t) * 1.15;
                double ex = spiralRadius * Math.cos(angle);
                double ey = spiralRadius * 1.45 * Math.sin(angle);
                double depth = (t - 0.5) * 0.9;

                double px = cx + ex * rightX + depth * fwdX;
                double py = cy + ey;
                double pz = cz + ex * rightZ + depth * fwdZ;
                world.spawnParticle(Particle.DUST, px, py, pz, 1, 0.02, 0.02, 0.02, 0.0, innerDust);
            }
        }

        // Ambient dimensional core accents
        Particle accent = collapsing ? Particle.FLAME : type.getPrimaryParticle();
        world.spawnParticle(accent, cx, cy, cz, collapsing ? 5 : 2, 0.35, 0.65, 0.35, 0.01);
        if (bossPhase || type == RiftType.S_RANK_RED_GATE) {
            world.spawnParticle(type.getSecondaryParticle(), cx, cy, cz, 2, 0.5, 0.9, 0.5, 0.01);
        }
    }

    private void renderReturnPad(World world, Location spawnLoc, RiftType type) {
        Particle.DustOptions padDust = new Particle.DustOptions(type.getPrimaryColor(), 0.9f);
        double radius = 1.25;
        for (int i = 0; i < 6; i++) {
            double angle = phase * 1.2 + (2.0 * Math.PI * i / 6.0);
            double px = spawnLoc.getX() + Math.cos(angle) * radius;
            double py = spawnLoc.getY() + 0.12 + Math.sin(phase * 2.0 + i) * 0.08;
            double pz = spawnLoc.getZ() + Math.sin(angle) * radius;
            world.spawnParticle(Particle.DUST, px, py, pz, 1, 0.0, 0.0, 0.0, 0.0, padDust);
        }
    }

    private boolean hasNearbyViewer(World world, Location location, double viewDistSq) {
        for (Player player : world.getPlayers()) {
            if (player.getLocation().distanceSquared(location) <= viewDistSq) {
                return true;
            }
        }
        return false;
    }
}
