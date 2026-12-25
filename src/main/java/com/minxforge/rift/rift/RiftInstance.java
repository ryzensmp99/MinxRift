package com.minxforge.rift.rift;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class RiftInstance {

    private final UUID id;
    private final int arenaIndex;
    private final RiftType type;
    private final Location gateLocation;
    private final long createdAtMillis;
    private final int totalDurationSeconds;
    private final int spawningDurationSeconds;
    private final int collapsingDurationSeconds;

    private Location dungeonCenterLocation;
    private Location dungeonSpawnLocation;
    private RiftState state;
    private long endedAtMillis;
    private int activeElapsedSeconds;
    private int stateElapsedSeconds;
    private boolean bossSpawned;
    private boolean bossDefeated;

    private UUID bossEntityId;
    private UUID hologramEntityId;
    private final List<UUID> minionIds = new ArrayList<>();

    private final BossBar bossBar;
    private final Set<UUID> participants = new HashSet<>();
    private final Set<UUID> allVisitors = new HashSet<>();
    private final Map<UUID, Location> returnLocations = new HashMap<>();
    private final Set<UUID> bossBarViewers = new HashSet<>();

    public RiftInstance(
            int arenaIndex,
            RiftType type,
            Location gateLocation,
            int totalDurationSeconds,
            int spawningDurationSeconds,
            int collapsingDurationSeconds
    ) {
        this.id = UUID.randomUUID();
        this.arenaIndex = arenaIndex;
        this.type = type;
        this.gateLocation = gateLocation.clone();
        this.createdAtMillis = System.currentTimeMillis();
        this.totalDurationSeconds = totalDurationSeconds;
        this.spawningDurationSeconds = spawningDurationSeconds;
        this.collapsingDurationSeconds = collapsingDurationSeconds;
        this.state = RiftState.SPAWNING;
        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                type.getBarColor(),
                BossBar.Overlay.NOTCHED_10
        );
    }

    public String getShortId() {
        return id.toString().substring(0, 8);
    }

    public void setState(RiftState newState) {
        this.state = newState;
        this.stateElapsedSeconds = 0;
        if (newState == RiftState.ENDED) {
            this.endedAtMillis = System.currentTimeMillis();
        }
        refreshBossBar();
    }

    public void incrementSecond() {
        this.stateElapsedSeconds++;
        if (this.state == RiftState.ACTIVE || this.state == RiftState.BOSS_PHASE) {
            this.activeElapsedSeconds++;
        }
    }

    public int getRemainingActiveSeconds() {
        return Math.max(0, totalDurationSeconds - activeElapsedSeconds);
    }

    public int getRemainingCollapseSeconds() {
        return Math.max(0, collapsingDurationSeconds - stateElapsedSeconds);
    }

    public void refreshBossBar() {
        float progress;
        BossBar.Color color;

        switch (state) {
            case SPAWNING -> {
                progress = spawningDurationSeconds <= 0
                        ? 1.0f
                        : (float) stateElapsedSeconds / (float) spawningDurationSeconds;
                color = BossBar.Color.WHITE;
            }
            case ACTIVE -> {
                progress = (float) getRemainingActiveSeconds() / (float) Math.max(1, totalDurationSeconds);
                color = type.getBarColor();
            }
            case BOSS_PHASE -> {
                progress = (float) getRemainingActiveSeconds() / (float) Math.max(1, totalDurationSeconds);
                color = BossBar.Color.YELLOW;
            }
            case COLLAPSING -> {
                progress = (float) getRemainingCollapseSeconds() / (float) Math.max(1, collapsingDurationSeconds);
                color = BossBar.Color.RED;
            }
            default -> {
                progress = 0.0f;
                color = BossBar.Color.WHITE;
            }
        }

        bossBar.name(buildBossBarTitle());
        bossBar.color(color);
        bossBar.progress(Math.max(0.0f, Math.min(1.0f, progress)));
    }

    public Component buildBossBarTitle() {
        int secondsShown = switch (state) {
            case SPAWNING -> Math.max(0, spawningDurationSeconds - stateElapsedSeconds);
            case COLLAPSING -> getRemainingCollapseSeconds();
            case ENDED -> 0;
            default -> getRemainingActiveSeconds();
        };
        return Component.text(type.getDisplayName(), type.getChatColor(), TextDecoration.BOLD)
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(Component.text(state.getDisplayName(), state.getColor()))
                .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                .append(Component.text(formatDuration(secondsShown), NamedTextColor.WHITE));
    }

    public Component buildHologramText() {
        int seconds = switch (state) {
            case SPAWNING -> Math.max(0, spawningDurationSeconds - stateElapsedSeconds);
            case COLLAPSING -> getRemainingCollapseSeconds();
            case ENDED -> 0;
            default -> getRemainingActiveSeconds();
        };
        return Component.text("[ " + type.getDisplayName() + " ]", type.getChatColor(), TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text(state.getDisplayName(), state.getColor()))
                .append(Component.text(" • " + formatDuration(seconds), NamedTextColor.WHITE))
                .append(Component.newline())
                .append(Component.text(
                        state.isEnterable() ? "Walk in to enter" : "Gate unstable",
                        state.isEnterable() ? NamedTextColor.GRAY : NamedTextColor.RED
                ));
    }

    public void addParticipant(Player player, Location returnLocation) {
        UUID uuid = player.getUniqueId();
        participants.add(uuid);
        allVisitors.add(uuid);
        returnLocations.put(uuid, returnLocation.clone());
        showBossBar(player);
    }

    public Location removeParticipant(Player player) {
        UUID uuid = player.getUniqueId();
        participants.remove(uuid);
        hideBossBar(player);
        return returnLocations.remove(uuid);
    }

    public Location removeParticipantById(UUID uuid) {
        participants.remove(uuid);
        bossBarViewers.remove(uuid);
        return returnLocations.remove(uuid);
    }

    public void showBossBar(Player player) {
        if (bossBarViewers.add(player.getUniqueId())) {
            player.showBossBar(bossBar);
        }
    }

    public void hideBossBar(Player player) {
        if (bossBarViewers.remove(player.getUniqueId())) {
            player.hideBossBar(bossBar);
        }
    }

    public void addMinion(UUID uuid) {
        minionIds.add(uuid);
    }

    public static String formatDuration(int totalSeconds) {
        int minutes = Math.max(0, totalSeconds) / 60;
        int seconds = Math.max(0, totalSeconds) % 60;
        return String.format("%02d:%02d", minutes, seconds);
    }

    public UUID getId() {
        return id;
    }

    public int getArenaIndex() {
        return arenaIndex;
    }

    public RiftType getType() {
        return type;
    }

    public Location getGateLocation() {
        return gateLocation.clone();
    }

    public long getCreatedAtMillis() {
        return createdAtMillis;
    }

    public long getEndedAtMillis() {
        return endedAtMillis;
    }

    public int getTotalDurationSeconds() {
        return totalDurationSeconds;
    }

    public int getSpawningDurationSeconds() {
        return spawningDurationSeconds;
    }

    public int getCollapsingDurationSeconds() {
        return collapsingDurationSeconds;
    }

    public int getStateElapsedSeconds() {
        return stateElapsedSeconds;
    }

    public int getActiveElapsedSeconds() {
        return activeElapsedSeconds;
    }

    public Location getDungeonCenterLocation() {
        return dungeonCenterLocation != null ? dungeonCenterLocation.clone() : null;
    }

    public void setDungeonCenterLocation(Location dungeonCenterLocation) {
        this.dungeonCenterLocation = dungeonCenterLocation.clone();
    }

    public Location getDungeonSpawnLocation() {
        return dungeonSpawnLocation != null ? dungeonSpawnLocation.clone() : null;
    }

    public void setDungeonSpawnLocation(Location dungeonSpawnLocation) {
        this.dungeonSpawnLocation = dungeonSpawnLocation.clone();
    }

    public RiftState getState() {
        return state;
    }

    public boolean isBossSpawned() {
        return bossSpawned;
    }

    public void setBossSpawned(boolean bossSpawned) {
        this.bossSpawned = bossSpawned;
    }

    public boolean isBossDefeated() {
        return bossDefeated;
    }

    public void setBossDefeated(boolean bossDefeated) {
        this.bossDefeated = bossDefeated;
    }

    public UUID getBossEntityId() {
        return bossEntityId;
    }

    public void setBossEntityId(UUID bossEntityId) {
        this.bossEntityId = bossEntityId;
    }

    public UUID getHologramEntityId() {
        return hologramEntityId;
    }

    public void setHologramEntityId(UUID hologramEntityId) {
        this.hologramEntityId = hologramEntityId;
    }

    public List<UUID> getMinionIds() {
        return Collections.unmodifiableList(minionIds);
    }

    public void clearMinionIds() {
        minionIds.clear();
    }

    public BossBar getBossBar() {
        return bossBar;
    }

    public Set<UUID> getParticipants() {
        return Collections.unmodifiableSet(participants);
    }

    public Set<UUID> getAllVisitors() {
        return Collections.unmodifiableSet(allVisitors);
    }

    public Set<UUID> getBossBarViewers() {
        return Collections.unmodifiableSet(bossBarViewers);
    }

    public Location getReturnLocation(UUID uuid) {
        Location loc = returnLocations.get(uuid);
        return loc != null ? loc.clone() : null;
    }
}
