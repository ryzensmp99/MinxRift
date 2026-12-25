package com.minxforge.rift.core;

import com.minxforge.rift.MinxRift;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class PlayerStatsRepository implements Listener {

    public record PlayerStats(
            UUID uuid,
            String username,
            int riftsEntered,
            int riftsCleared,
            String highestRank,
            int kills,
            double damageDealt,
            long shards,
            int keystoneCrafted,
            boolean codexGiven,
            long lastSeen
    ) {
        public PlayerStats withShards(long newShards) {
            return new PlayerStats(uuid, username, riftsEntered, riftsCleared, highestRank, kills, damageDealt, newShards, keystoneCrafted, codexGiven, lastSeen);
        }

        public PlayerStats withKeystoneCrafted(int newCount) {
            return new PlayerStats(uuid, username, riftsEntered, riftsCleared, highestRank, kills, damageDealt, shards, newCount, codexGiven, lastSeen);
        }

        public PlayerStats withCodexGiven(boolean given) {
            return new PlayerStats(uuid, username, riftsEntered, riftsCleared, highestRank, kills, damageDealt, shards, keystoneCrafted, given, lastSeen);
        }

        public PlayerStats withKills(int newKills) {
            return new PlayerStats(uuid, username, riftsEntered, riftsCleared, highestRank, newKills, damageDealt, shards, keystoneCrafted, codexGiven, lastSeen);
        }

        public PlayerStats withDamage(double newDamage) {
            return new PlayerStats(uuid, username, riftsEntered, riftsCleared, highestRank, kills, newDamage, shards, keystoneCrafted, codexGiven, lastSeen);
        }

        public PlayerStats withClears(int newClears) {
            return new PlayerStats(uuid, username, riftsEntered, newClears, highestRank, kills, damageDealt, shards, keystoneCrafted, codexGiven, lastSeen);
        }
    }

    private final MinxRift plugin;
    private final DatabaseManager databaseManager;
    private final AsyncExecutor asyncExecutor;
    private final Map<UUID, PlayerStats> cache = new ConcurrentHashMap<>();

    public PlayerStatsRepository(MinxRift plugin, DatabaseManager databaseManager, AsyncExecutor asyncExecutor) {
        this.plugin = plugin;
        this.databaseManager = databaseManager;
        this.asyncExecutor = asyncExecutor;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        loadPlayerStats(player.getUniqueId(), player.getName()).thenAccept(stats -> {
            cache.put(player.getUniqueId(), stats);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cache.remove(event.getPlayer().getUniqueId());
    }

    public PlayerStats getCached(UUID uuid) {
        return cache.get(uuid);
    }

    public long getCachedShards(UUID uuid) {
        PlayerStats stats = cache.get(uuid);
        return stats == null ? 0L : stats.shards();
    }

    public int getCachedKeystoneCrafted(UUID uuid) {
        PlayerStats stats = cache.get(uuid);
        return stats == null ? 0 : stats.keystoneCrafted();
    }

    public boolean isCacheLoaded(UUID uuid) {
        return cache.containsKey(uuid);
    }

    public CompletableFuture<PlayerStats> loadPlayerStats(UUID uuid, String username) {
        return asyncExecutor.supply(() -> {
            long now = System.currentTimeMillis();
            if (!databaseManager.isReady()) {
                return new PlayerStats(uuid, username, 0, 0, "E_RANK", 0, 0.0, 0L, 0, false, now);
            }

            String selectSql = """
                    SELECT rifts_entered, rifts_cleared, highest_rank, kills, damage_dealt,
                           shards, keystone_crafted, codex_given, last_seen
                    FROM player_rift_stats
                    WHERE uuid = ?;
                    """;

            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement select = connection.prepareStatement(selectSql)) {
                select.setString(1, uuid.toString());
                try (ResultSet rs = select.executeQuery()) {
                    if (rs.next()) {
                        int riftsEntered = rs.getInt("rifts_entered");
                        int riftsCleared = rs.getInt("rifts_cleared");
                        String highestRank = rs.getString("highest_rank");
                        int kills = rs.getInt("kills");
                        double damageDealt = rs.getDouble("damage_dealt");
                        long shards = rs.getLong("shards");
                        int keystoneCrafted = rs.getInt("keystone_crafted");
                        boolean codexGiven = rs.getInt("codex_given") != 0;

                        String updateSql = "UPDATE player_rift_stats SET username = ?, last_seen = ? WHERE uuid = ?;";
                        try (PreparedStatement update = connection.prepareStatement(updateSql)) {
                            update.setString(1, username);
                            update.setLong(2, now);
                            update.setString(3, uuid.toString());
                            update.executeUpdate();
                        }

                        return new PlayerStats(
                                uuid,
                                username,
                                riftsEntered,
                                riftsCleared,
                                highestRank != null ? highestRank : "E_RANK",
                                kills,
                                damageDealt,
                                shards,
                                keystoneCrafted,
                                codexGiven,
                                now
                        );
                    }
                }

                String insertSql = """
                        INSERT INTO player_rift_stats (
                            uuid, username, rifts_entered, rifts_cleared, highest_rank,
                            kills, damage_dealt, shards, keystone_crafted, codex_given, last_seen
                        ) VALUES (?, ?, 0, 0, 'E_RANK', 0, 0.0, 0, 0, 0, ?);
                        """;
                try (PreparedStatement insert = connection.prepareStatement(insertSql)) {
                    insert.setString(1, uuid.toString());
                    insert.setString(2, username);
                    insert.setLong(3, now);
                    insert.executeUpdate();
                }
                return new PlayerStats(uuid, username, 0, 0, "E_RANK", 0, 0.0, 0L, 0, false, now);
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to load player stats for " + uuid, ex);
                return new PlayerStats(uuid, username, 0, 0, "E_RANK", 0, 0.0, 0L, 0, false, now);
            }
        });
    }

    public CompletableFuture<Void> addShards(UUID uuid, long delta) {
        if (delta == 0L) {
            return CompletableFuture.completedFuture(null);
        }
        cache.computeIfPresent(uuid, (id, existing) -> existing.withShards(Math.max(0L, existing.shards() + delta)));
        return asyncExecutor.runAsync(() -> {
            if (!databaseManager.isReady()) {
                return;
            }
            String sql = "UPDATE player_rift_stats SET shards = MAX(0, shards + ?) WHERE uuid = ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setLong(1, delta);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to update shards for " + uuid, ex);
            }
        });
    }

    public CompletableFuture<Void> setShards(UUID uuid, long amount) {
        final long clamped = Math.max(0L, amount);
        cache.computeIfPresent(uuid, (id, existing) -> existing.withShards(clamped));
        return asyncExecutor.runAsync(() -> {
            if (!databaseManager.isReady()) {
                return;
            }
            String sql = "UPDATE player_rift_stats SET shards = ? WHERE uuid = ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setLong(1, clamped);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to set shards for " + uuid, ex);
            }
        });
    }

    public CompletableFuture<Boolean> spendShards(UUID uuid, long cost) {
        final long normalizedCost = Math.max(0L, cost);
        if (normalizedCost == 0L) {
            return CompletableFuture.completedFuture(true);
        }
        final AtomicBoolean spentInCache = new AtomicBoolean(false);
        cache.computeIfPresent(uuid, (id, existing) -> {
            if (existing.shards() >= normalizedCost) {
                spentInCache.set(true);
                return existing.withShards(existing.shards() - normalizedCost);
            }
            return existing;
        });
        if (!spentInCache.get() && cache.containsKey(uuid)) {
            return CompletableFuture.completedFuture(false);
        }
        return asyncExecutor.supply(() -> {
            if (!databaseManager.isReady()) {
                return false;
            }
            String sql = "UPDATE player_rift_stats SET shards = shards - ? WHERE uuid = ? AND shards >= ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setLong(1, normalizedCost);
                ps.setString(2, uuid.toString());
                ps.setLong(3, normalizedCost);
                return ps.executeUpdate() > 0;
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to spend shards for " + uuid, ex);
                return false;
            }
        });
    }

    public CompletableFuture<Void> incrementKeystoneCrafted(UUID uuid) {
        cache.computeIfPresent(uuid, (id, existing) -> existing.withKeystoneCrafted(existing.keystoneCrafted() + 1));
        return asyncExecutor.runAsync(() -> {
            if (!databaseManager.isReady()) {
                return;
            }
            String sql = "UPDATE player_rift_stats SET keystone_crafted = keystone_crafted + 1 WHERE uuid = ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to increment keystone count for " + uuid, ex);
            }
        });
    }

    public CompletableFuture<Void> markCodexGiven(UUID uuid) {
        cache.computeIfPresent(uuid, (id, existing) -> existing.withCodexGiven(true));
        return asyncExecutor.runAsync(() -> {
            if (!databaseManager.isReady()) {
                return;
            }
            String sql = "UPDATE player_rift_stats SET codex_given = 1 WHERE uuid = ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to mark codex given for " + uuid, ex);
            }
        });
    }

    public CompletableFuture<Void> addKills(UUID uuid, int delta) {
        if (delta <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        cache.computeIfPresent(uuid, (id, existing) -> existing.withKills(existing.kills() + delta));
        return asyncExecutor.runAsync(() -> {
            if (!databaseManager.isReady()) {
                return;
            }
            String sql = "UPDATE player_rift_stats SET kills = kills + ? WHERE uuid = ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setInt(1, delta);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to add kills for " + uuid, ex);
            }
        });
    }

    public CompletableFuture<Void> addDamage(UUID uuid, double delta) {
        if (delta <= 0.0) {
            return CompletableFuture.completedFuture(null);
        }
        cache.computeIfPresent(uuid, (id, existing) -> existing.withDamage(existing.damageDealt() + delta));
        return asyncExecutor.runAsync(() -> {
            if (!databaseManager.isReady()) {
                return;
            }
            String sql = "UPDATE player_rift_stats SET damage_dealt = damage_dealt + ? WHERE uuid = ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setDouble(1, delta);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to add damage for " + uuid, ex);
            }
        });
    }

    public CompletableFuture<Void> incrementRiftsCleared(UUID uuid) {
        cache.computeIfPresent(uuid, (id, existing) -> existing.withClears(existing.riftsCleared() + 1));
        return asyncExecutor.runAsync(() -> {
            if (!databaseManager.isReady()) {
                return;
            }
            String sql = "UPDATE player_rift_stats SET rifts_cleared = rifts_cleared + 1 WHERE uuid = ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to increment rifts cleared for " + uuid, ex);
            }
        });
    }

    public CompletableFuture<List<PlayerStats>> getTopByClears(int limit) {
        return queryTop("rifts_cleared", limit);
    }

    public CompletableFuture<List<PlayerStats>> getTopByKills(int limit) {
        return queryTop("kills", limit);
    }

    public CompletableFuture<List<PlayerStats>> getTopByShards(int limit) {
        return queryTop("shards", limit);
    }

    public CompletableFuture<List<PlayerStats>> getTopByDamage(int limit) {
        return queryTop("damage_dealt", limit);
    }

    private CompletableFuture<List<PlayerStats>> queryTop(String orderColumn, int limit) {
        final int safeLimit = Math.max(1, Math.min(50, limit));
        final String safeColumn = switch (orderColumn) {
            case "rifts_cleared", "kills", "shards", "damage_dealt", "rifts_entered" -> orderColumn;
            default -> "rifts_cleared";
        };
        return asyncExecutor.supply(() -> {
            List<PlayerStats> results = new ArrayList<>();
            if (!databaseManager.isReady()) {
                return results;
            }
            String sql = "SELECT uuid, username, rifts_entered, rifts_cleared, highest_rank, kills, damage_dealt, shards, keystone_crafted, codex_given, last_seen "
                    + "FROM player_rift_stats ORDER BY " + safeColumn + " DESC LIMIT ?;";
            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setInt(1, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        results.add(new PlayerStats(
                                UUID.fromString(rs.getString("uuid")),
                                rs.getString("username"),
                                rs.getInt("rifts_entered"),
                                rs.getInt("rifts_cleared"),
                                rs.getString("highest_rank"),
                                rs.getInt("kills"),
                                rs.getDouble("damage_dealt"),
                                rs.getLong("shards"),
                                rs.getInt("keystone_crafted"),
                                rs.getInt("codex_given") != 0,
                                rs.getLong("last_seen")
                        ));
                    }
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to query leaderboard for " + safeColumn, ex);
            }
            return results;
        });
    }
}
