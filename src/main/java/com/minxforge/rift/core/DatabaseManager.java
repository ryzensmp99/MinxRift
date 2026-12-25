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
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

public final class DatabaseManager {

    private final MinxRift plugin;
    private final AsyncExecutor asyncExecutor;
    private volatile HikariDataSource dataSource;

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
                    kills INTEGER NOT NULL DEFAULT 0,
                    damage_dealt REAL NOT NULL DEFAULT 0,
                    shards INTEGER NOT NULL DEFAULT 0,
                    keystone_crafted INTEGER NOT NULL DEFAULT 0,
                    codex_given INTEGER NOT NULL DEFAULT 0,
                    last_seen INTEGER NOT NULL
                );
                """;

        try (Connection connection = getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(riftHistoryTable);
            statement.execute(playerStatsTable);
            migratePlayerStatsColumns(connection, statement);
        } catch (SQLException ex) {
            throw new RuntimeException("Failed to create SQLite schema", ex);
        }
    }

    private void migratePlayerStatsColumns(Connection connection, Statement statement) throws SQLException {
        Set<String> columns = new HashSet<>();
        try (ResultSet rs = statement.executeQuery("PRAGMA table_info(player_rift_stats)")) {
            while (rs.next()) {
                columns.add(rs.getString("name").toLowerCase());
            }
        }
        ensureColumn(statement, columns, "kills", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(statement, columns, "damage_dealt", "REAL NOT NULL DEFAULT 0");
        ensureColumn(statement, columns, "shards", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(statement, columns, "keystone_crafted", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(statement, columns, "codex_given", "INTEGER NOT NULL DEFAULT 0");
    }

    private void ensureColumn(Statement statement, Set<String> existing, String name, String definition) throws SQLException {
        if (!existing.contains(name.toLowerCase())) {
            statement.execute("ALTER TABLE player_rift_stats ADD COLUMN " + name + " " + definition + ";");
        }
    }

    public boolean isReady() {
        HikariDataSource ds = this.dataSource;
        return ds != null && !ds.isClosed();
    }

    public Connection getConnection() throws SQLException {
        HikariDataSource ds = this.dataSource;
        if (ds == null || ds.isClosed()) {
            throw new SQLException("Database connection pool is not initialized or has been closed.");
        }
        return ds.getConnection();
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
                    VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0, ?, NULL);
                    """;
            try (Connection conn = getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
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

    public void recordRiftUpdate(RiftInstance rift) {
        if (!isReady()) {
            return;
        }
        String riftId = rift.getId().toString();
        String state = rift.getState().name();
        int bossDefeated = rift.isBossDefeated() ? 1 : 0;
        int visitors = rift.getAllVisitors().size();
        long endedAt = rift.getEndedAtMillis();

        asyncExecutor.execute(() -> {
            String sql = """
                    UPDATE rift_history
                    SET state = ?, boss_defeated = ?, total_visitors = ?, ended_at = ?
                    WHERE rift_id = ?;
                    """;
            try (Connection conn = getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, state);
                ps.setInt(2, bossDefeated);
                ps.setInt(3, visitors);
                if (endedAt > 0L) {
                    ps.setLong(4, endedAt);
                } else {
                    ps.setNull(4, java.sql.Types.BIGINT);
                }
                ps.setString(5, riftId);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to update rift " + riftId, ex);
            }
        });
    }

    public void recordPlayerEnter(UUID playerId, String username, RiftType rankType) {
        if (!isReady()) {
            return;
        }
        String uuid = playerId.toString();
        long now = System.currentTimeMillis();
        String rankName = rankType.name();

        asyncExecutor.execute(() -> {
            String upsert = """
                    INSERT INTO player_rift_stats (uuid, username, rifts_entered, rifts_cleared, highest_rank, last_seen)
                    VALUES (?, ?, 1, 0, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        rifts_entered = rifts_entered + 1,
                        last_seen = excluded.last_seen;
                    """;
            try (Connection conn = getConnection();
                 PreparedStatement ps = conn.prepareStatement(upsert)) {
                ps.setString(1, uuid);
                ps.setString(2, username);
                ps.setString(3, rankName);
                ps.setLong(4, now);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record player enter for " + username, ex);
            }
        });
    }

    public void recordPlayerClear(UUID playerId, String username, RiftType rankType) {
        if (!isReady()) {
            return;
        }
        String uuid = playerId.toString();
        long now = System.currentTimeMillis();

        asyncExecutor.execute(() -> {
            try (Connection conn = getConnection()) {
                String currentRank = "E_RANK";
                try (PreparedStatement sel = conn.prepareStatement("SELECT highest_rank FROM player_rift_stats WHERE uuid = ?;")) {
                    sel.setString(1, uuid);
                    try (ResultSet rs = sel.executeQuery()) {
                        if (rs.next()) {
                            currentRank = rs.getString("highest_rank");
                        }
                    }
                }
                RiftType existing = RiftType.fromString(currentRank);
                String bestRank = (existing == null || rankType.getTierLevel() > existing.getTierLevel())
                        ? rankType.name()
                        : existing.name();

                String upsert = """
                        INSERT INTO player_rift_stats (uuid, username, rifts_entered, rifts_cleared, highest_rank, last_seen)
                        VALUES (?, ?, 1, 1, ?, ?)
                        ON CONFLICT(uuid) DO UPDATE SET
                            username = excluded.username,
                            rifts_cleared = rifts_cleared + 1,
                            highest_rank = ?,
                            last_seen = excluded.last_seen;
                        """;
                try (PreparedStatement ps = conn.prepareStatement(upsert)) {
                    ps.setString(1, uuid);
                    ps.setString(2, username);
                    ps.setString(3, bestRank);
                    ps.setLong(4, now);
                    ps.setString(5, bestRank);
                    ps.executeUpdate();
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record player clear for " + username, ex);
            }
        });
    }

    public void shutdown() {
        HikariDataSource ds = this.dataSource;
        this.dataSource = null;
        if (ds != null && !ds.isClosed()) {
            ds.close();
        }
    }
}
