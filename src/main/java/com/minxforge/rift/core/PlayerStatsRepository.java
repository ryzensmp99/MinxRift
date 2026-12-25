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
            try (Connection conn = databaseManager.getConnection()) {
                String upsert = """
                        INSERT INTO player_rift_stats (uuid, username, last_seen)
                        VALUES (?, ?, ?)
                        ON CONFLICT(uuid) DO UPDATE SET username = excluded.username, last_seen = excluded.last_seen;
                        """;
                try (PreparedStatement ps = conn.prepareStatement(upsert)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, username);
                    ps.setLong(3, now);
                    ps.executeUpdate();
                }
                String select = "SELECT * FROM player_rift_stats WHERE uuid = ?;";
                try (PreparedStatement ps = conn.prepareStatement(select)) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            PlayerStats loaded = mapRow(rs);
                            cache.put(uuid, loaded);
                            return loaded;
                        }
                    }
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to load stats for " + username, ex);
            }
            return new PlayerStats(uuid, username, 0, 0, "E_RANK", 0, 0.0, 0L, 0, false, now);
        });
    }

    public void addShards(UUID uuid, String username, long delta) {
        if (delta == 0L) {
            return;
        }
        cache.computeIfPresent(uuid, (id, s) -> s.withShards(Math.max(0L, s.shards() + delta)));
        if (!databaseManager.isReady()) {
            return;
        }
        long now = System.currentTimeMillis();
        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT INTO player_rift_stats (uuid, username, shards, last_seen)
                    VALUES (?, ?, MAX(0, ?), ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        shards = MAX(0, shards + ?),
                        last_seen = excluded.last_seen;
                    """;
            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, username);
                ps.setLong(3, delta);
                ps.setLong(4, now);
                ps.setLong(5, delta);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to update shards for " + username, ex);
            }
        });
    }

    public CompletableFuture<Boolean> trySpendShards(UUID uuid, String username, long cost) {
        if (cost <= 0L) {
            return CompletableFuture.completedFuture(true);
        }
        PlayerStats cached = cache.get(uuid);
        if (cached != null && cached.shards() < cost) {
            return CompletableFuture.completedFuture(false);
        }
        if (!databaseManager.isReady()) {
            return CompletableFuture.completedFuture(false);
        }
        return asyncExecutor.supply(() -> {
            long now = System.currentTimeMillis();
            try (Connection conn = databaseManager.getConnection()) {
                long current = 0L;
                try (PreparedStatement sel = conn.prepareStatement("SELECT shards FROM player_rift_stats WHERE uuid = ?;")) {
                    sel.setString(1, uuid.toString());
                    try (ResultSet rs = sel.executeQuery()) {
                        if (rs.next()) {
                            current = rs.getLong("shards");
                        }
                    }
                }
                if (current < cost) {
                    cache.computeIfPresent(uuid, (id, s) -> s.withShards(current));
                    return false;
                }
                long remaining = current - cost;
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE player_rift_stats SET shards = ?, username = ?, last_seen = ? WHERE uuid = ?;")) {
                    upd.setLong(1, remaining);
                    upd.setString(2, username);
                    upd.setLong(3, now);
                    upd.setString(4, uuid.toString());
                    upd.executeUpdate();
                }
                cache.computeIfPresent(uuid, (id, s) -> s.withShards(remaining));
                return true;
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to spend shards for " + username, ex);
                return false;
            }
        });
    }

    public void incrementKills(UUID uuid, String username, int amount) {
        if (amount <= 0) {
            return;
        }
        cache.computeIfPresent(uuid, (id, s) -> s.withKills(s.kills() + amount));
        if (!databaseManager.isReady()) {
            return;
        }
        long now = System.currentTimeMillis();
        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT INTO player_rift_stats (uuid, username, kills, last_seen)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        kills = kills + ?,
                        last_seen = excluded.last_seen;
                    """;
            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, username);
                ps.setInt(3, amount);
                ps.setLong(4, now);
                ps.setInt(5, amount);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to increment kills for " + username, ex);
            }
        });
    }

    public void addDamage(UUID uuid, String username, double damage) {
        if (damage <= 0.0) {
            return;
        }
        cache.computeIfPresent(uuid, (id, s) -> s.withDamage(s.damageDealt() + damage));
        if (!databaseManager.isReady()) {
            return;
        }
        long now = System.currentTimeMillis();
        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT INTO player_rift_stats (uuid, username, damage_dealt, last_seen)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        damage_dealt = damage_dealt + ?,
                        last_seen = excluded.last_seen;
                    """;
            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, username);
                ps.setDouble(3, damage);
                ps.setLong(4, now);
                ps.setDouble(5, damage);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record damage for " + username, ex);
            }
        });
    }

    public void incrementKeystoneCrafted(UUID uuid, String username, int amount) {
        if (amount <= 0) {
            return;
        }
        cache.computeIfPresent(uuid, (id, s) -> s.withKeystoneCrafted(s.keystoneCrafted() + amount));
        if (!databaseManager.isReady()) {
            return;
        }
        long now = System.currentTimeMillis();
        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT INTO player_rift_stats (uuid, username, keystone_crafted, last_seen)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        keystone_crafted = keystone_crafted + ?,
                        last_seen = excluded.last_seen;
                    """;
            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, username);
                ps.setInt(3, amount);
                ps.setLong(4, now);
                ps.setInt(5, amount);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to increment keystone count for " + username, ex);
            }
        });
    }

    public void markCodexGiven(UUID uuid, String username) {
        cache.computeIfPresent(uuid, (id, s) -> s.withCodexGiven(true));
        if (!databaseManager.isReady()) {
            return;
        }
        long now = System.currentTimeMillis();
        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT INTO player_rift_stats (uuid, username, codex_given, last_seen)
                    VALUES (?, ?, 1, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        codex_given = 1,
                        last_seen = excluded.last_seen;
                    """;
            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, username);
                ps.setLong(3, now);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to mark codex given for " + username, ex);
            }
        });
    }

    public void markCacheClear(UUID uuid) {
        cache.computeIfPresent(uuid, (id, s) -> s.withClears(s.riftsCleared() + 1));
    }

    public CompletableFuture<List<PlayerStats>> getTopByColumn(String column, int limit) {
        String safeColumn = switch (column) {
            case "rifts_cleared" -> "rifts_cleared";
            case "damage_dealt" -> "damage_dealt";
            case "shards" -> "shards";
            case "kills" -> "kills";
            default -> "rifts_cleared";
        };
        int safeLimit = Math.max(1, Math.min(50, limit));
        return asyncExecutor.supply(() -> {
            List<PlayerStats> results = new ArrayList<>();
            if (!databaseManager.isReady()) {
                return results;
            }
            String sql = "SELECT * FROM player_rift_stats ORDER BY " + safeColumn + " DESC LIMIT ?;";
            try (Connection conn = databaseManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql))
            {
                ps.setInt(1, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        results.add(mapRow(rs));
                    }
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to query leaderboard " + safeColumn, ex);
            }
            return results;
        });
    }

    private PlayerStats mapRow(ResultSet rs) throws SQLException {
        return new PlayerStats(
                UUID.fromString(rs.getString("uuid")),
                rs.getString("username"),
                rs.getInt("rifts_entered"),
                rs.getInt("rifts_cleared"),
                rs.getString("highest_rank"),
                rs.getInt("kills"),
                rs.getDouble("damage_dealt"),
                rs.getLong("shards"),
                rs.getInt("keystone_crafted"),
                rs.getInt("codex_given") == 1,
                rs.getLong("last_seen")
        );
    }
}
