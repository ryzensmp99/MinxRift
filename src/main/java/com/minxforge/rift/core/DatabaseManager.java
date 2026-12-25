package com.minxforge.rift.core;

import com.minxforge.rift.MinxRift;
import com.minxforge.rift.rift.RiftInstance;
import com.minxforge.rift.rift.RiftType;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.Location;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

public final class DatabaseManager {

    private final MinxRift plugin;
    private final AsyncExecutor asyncExecutor;
    private HikariDataSource dataSource;

    public DatabaseManager(MinxRift plugin, AsyncExecutor asyncExecutor) {
        this.plugin = plugin;
        this.asyncExecutor = asyncExecutor;
    }

    public CompletableFuture<Void> initialize() {
        return asyncExecutor.runAsync(() -> {
            File dataFolder = plugin.getDataFolder();
            if (!dataFolder.exists() && !dataFolder.mkdirs()) {
                throw new IllegalStateException("Could not create plugin data directory: " + dataFolder.getAbsolutePath());
            }

            File dbFile = new File(dataFolder, "minxrift.db");
            try {
                Class.forName("org.sqlite.JDBC");
            } catch (ClassNotFoundException ex) {
                throw new IllegalStateException("SQLite JDBC driver not found in plugin classpath", ex);
            }

            HikariConfig config = new HikariConfig();
            config.setPoolName("MinxRift-SQLite");
            config.setJdbcUrl("jdbc:sqlite:" + dbFile.getAbsolutePath());
            config.setDriverClassName("org.sqlite.JDBC");
            config.setMaximumPoolSize(1);
            config.setMinimumIdle(1);
            config.setConnectionTimeout(10_000L);
            config.setIdleTimeout(600_000L);
            config.setMaxLifetime(1_800_000L);
            config.setConnectionTestQuery("SELECT 1");
            config.setConnectionInitSql("PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000;");

            this.dataSource = new HikariDataSource(config);
            createSchema();
        });
    }

    private void createSchema() {
        String riftHistoryTable = """
                CREATE TABLE IF NOT EXISTS rift_history (
                    rift_id TEXT PRIMARY KEY,
                    rank_type TEXT NOT NULL,
                    world_name TEXT NOT NULL,
                    x REAL NOT NULL,
                    y REAL NOT NULL,
                    z REAL NOT NULL,
                    state TEXT NOT NULL,
                    boss_defeated INTEGER NOT NULL DEFAULT 0,
                    total_visitors INTEGER NOT NULL DEFAULT 0,
                    spawned_at INTEGER NOT NULL,
                    ended_at INTEGER
                );
                """;

        String playerStatsTable = """
                CREATE TABLE IF NOT EXISTS player_rift_stats (
                    uuid TEXT PRIMARY KEY,
                    username TEXT NOT NULL,
                    rifts_entered INTEGER NOT NULL DEFAULT 0,
                    rifts_cleared INTEGER NOT NULL DEFAULT 0,
                    highest_rank TEXT NOT NULL DEFAULT 'E_RANK',
                    last_seen INTEGER NOT NULL
                );
                """;

        try (Connection connection = getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(riftHistoryTable);
            statement.execute(playerStatsTable);
        } catch (SQLException ex) {
            throw new RuntimeException("Failed to create SQLite schema", ex);
        }
    }

    public void recordRiftStart(RiftInstance rift) {
        if (!isReady()) {
            return;
        }
        Location loc = rift.getGateLocation();
        String worldName = loc.getWorld() != null ? loc.getWorld().getName() : "unknown";
        String riftId = rift.getId().toString();
        String rankType = rift.getType().name();
        String state = rift.getState().name();
        double x = loc.getX();
        double y = loc.getY();
        double z = loc.getZ();
        long createdAt = rift.getCreatedAtMillis();

        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT OR REPLACE INTO rift_history
                        (rift_id, rank_type, world_name, x, y, z, state, boss_defeated, total_visitors, spawned_at, ended_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0, ?, NULL)
                    """;
            try (Connection connection = getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, riftId);
                ps.setString(2, rankType);
                ps.setString(3, worldName);
                ps.setDouble(4, x);
                ps.setDouble(5, y);
                ps.setDouble(6, z);
                ps.setString(7, state);
                ps.setLong(8, createdAt);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record rift start for " + riftId, ex);
            }
        });
    }

    public void recordRiftEnd(RiftInstance rift) {
        if (!isReady()) {
            return;
        }
        String riftId = rift.getId().toString();
        String state = rift.getState().name();
        int bossDefeated = rift.isBossDefeated() ? 1 : 0;
        int totalVisitors = rift.getAllVisitors().size();
        long endedAt = rift.getEndedAtMillis() > 0 ? rift.getEndedAtMillis() : System.currentTimeMillis();

        asyncExecutor.execute(() -> {
            String sql = """
                    UPDATE rift_history
                    SET state = ?, boss_defeated = ?, total_visitors = ?, ended_at = ?
                    WHERE rift_id = ?
                    """;
            try (Connection connection = getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, state);
                ps.setInt(2, bossDefeated);
                ps.setInt(3, totalVisitors);
                ps.setLong(4, endedAt);
                ps.setString(5, riftId);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record rift end for " + riftId, ex);
            }
        });
    }

    public void recordPlayerEntry(UUID uuid, String username) {
        if (!isReady()) {
            return;
        }
        long now = System.currentTimeMillis();
        String id = uuid.toString();

        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT INTO player_rift_stats (uuid, username, rifts_entered, rifts_cleared, highest_rank, last_seen)
                    VALUES (?, ?, 1, 0, 'E_RANK', ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        rifts_entered = player_rift_stats.rifts_entered + 1,
                        last_seen = excluded.last_seen
                    """;
            try (Connection connection = getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, id);
                ps.setString(2, username);
                ps.setLong(3, now);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record player rift entry for " + username, ex);
            }
        });
    }

    public void recordPlayerClear(UUID uuid, String username, RiftType clearedType) {
        if (!isReady()) {
            return;
        }
        long now = System.currentTimeMillis();
        String id = uuid.toString();

        asyncExecutor.execute(() -> {
            try (Connection connection = getConnection()) {
                String currentRankName = "E_RANK";
                try (PreparedStatement query = connection.prepareStatement(
                        "SELECT highest_rank FROM player_rift_stats WHERE uuid = ?")) {
                    query.setString(1, id);
                    try (ResultSet rs = query.executeQuery()) {
                        if (rs.next()) {
                            currentRankName = rs.getString("highest_rank");
                        }
                    }
                }
                RiftType currentBest = RiftType.fromString(currentRankName);
                RiftType newBest = (currentBest == null || clearedType.getTierLevel() > currentBest.getTierLevel())
                        ? clearedType
                        : currentBest;

                String upsert = """
                        INSERT INTO player_rift_stats (uuid, username, rifts_entered, rifts_cleared, highest_rank, last_seen)
                        VALUES (?, ?, 1, 1, ?, ?)
                        ON CONFLICT(uuid) DO UPDATE SET
                            username = excluded.username,
                            rifts_cleared = player_rift_stats.rifts_cleared + 1,
                            highest_rank = excluded.highest_rank,
                            last_seen = excluded.last_seen
                        """;
                try (PreparedStatement ps = connection.prepareStatement(upsert)) {
                    ps.setString(1, id);
                    ps.setString(2, username);
                    ps.setString(3, newBest.name());
                    ps.setLong(4, now);
                    ps.executeUpdate();
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record player rift clear for " + username, ex);
            }
        });
    }

    public CompletableFuture<Integer> getTotalRiftsRecorded() {
        if (!isReady()) {
            return CompletableFuture.completedFuture(0);
        }
        return asyncExecutor.supply(() -> {
            try (Connection connection = getConnection();
                 PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM rift_history");
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to query rift history count", ex);
                return 0;
            }
        });
    }

    private Connection getConnection() throws SQLException {
        if (dataSource == null || dataSource.isClosed()) {
            throw new SQLException("Database pool is not initialized or has been closed.");
        }
        return dataSource.getConnection();
    }

    public boolean isReady() {
        return dataSource != null && !dataSource.isClosed();
    }

    public void shutdown() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
        }
    }
}
