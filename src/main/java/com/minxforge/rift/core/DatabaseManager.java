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
import java.util.Locale;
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
            throw new IllegalStateException("Failed to initialize SQLite schema", ex);
        }
    }

    private void migratePlayerStatsColumns(Connection connection, Statement statement) throws SQLException {
        Set<String> existingColumns = new HashSet<>();
        try (ResultSet rs = statement.executeQuery("PRAGMA table_info(player_rift_stats);")) {
            while (rs.next()) {
                existingColumns.add(rs.getString("name").toLowerCase(Locale.ROOT));
            }
        }

        addColumnIfMissing(statement, existingColumns, "rifts_entered", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(statement, existingColumns, "rifts_cleared", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(statement, existingColumns, "highest_rank", "TEXT NOT NULL DEFAULT 'E_RANK'");
        addColumnIfMissing(statement, existingColumns, "kills", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(statement, existingColumns, "damage_dealt", "REAL NOT NULL DEFAULT 0");
        addColumnIfMissing(statement, existingColumns, "shards", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(statement, existingColumns, "keystone_crafted", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(statement, existingColumns, "codex_given", "INTEGER NOT NULL DEFAULT 0");
        addColumnIfMissing(statement, existingColumns, "last_seen", "INTEGER NOT NULL DEFAULT 0");
    }

    private void addColumnIfMissing(Statement statement, Set<String> existingColumns, String columnName, String definition)
            throws SQLException {
        if (!existingColumns.contains(columnName.toLowerCase(Locale.ROOT))) {
            statement.execute("ALTER TABLE player_rift_stats ADD COLUMN " + columnName + " " + definition + ";");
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

    public CompletableFuture<Void> recordRiftSpawn(RiftInstance rift) {
        if (rift == null || !isReady()) {
            return CompletableFuture.completedFuture(null);
        }

        String riftId = rift.getId().toString();
        String rankType = rift.getType().name();
        Location loc = rift.getGateLocation();
        String worldName = (loc != null && loc.getWorld() != null) ? loc.getWorld().getName() : "unknown";
        double x = loc != null ? loc.getX() : 0.0;
        double y = loc != null ? loc.getY() : 0.0;
        double z = loc != null ? loc.getZ() : 0.0;
        String state = rift.getState().name();
        int bossDefeated = rift.isBossDefeated() ? 1 : 0;
        int totalVisitors = rift.getAllVisitors().size();
        long spawnedAt = rift.getCreatedAtMillis();

        String sql = """
                INSERT OR REPLACE INTO rift_history
                    (rift_id, rank_type, world_name, x, y, z, state, boss_defeated, total_visitors, spawned_at, ended_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL);
                """;

        return asyncExecutor.runAsync(() -> {
            try (Connection connection = getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, riftId);
                ps.setString(2, rankType);
                ps.setString(3, worldName);
                ps.setDouble(4, x);
                ps.setDouble(5, y);
                ps.setDouble(6, z);
                ps.setString(7, state);
                ps.setInt(8, bossDefeated);
                ps.setInt(9, totalVisitors);
                ps.setLong(10, spawnedAt);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record rift spawn for " + riftId, ex);
            }
        });
    }

    public CompletableFuture<Void> recordRiftEnd(RiftInstance rift) {
        if (rift == null || !isReady()) {
            return CompletableFuture.completedFuture(null);
        }

        String riftId = rift.getId().toString();
        String rankType = rift.getType().name();
        Location loc = rift.getGateLocation();
        String worldName = (loc != null && loc.getWorld() != null) ? loc.getWorld().getName() : "unknown";
        double x = loc != null ? loc.getX() : 0.0;
        double y = loc != null ? loc.getY() : 0.0;
        double z = loc != null ? loc.getZ() : 0.0;
        String state = rift.getState().name();
        int bossDefeated = rift.isBossDefeated() ? 1 : 0;
        int totalVisitors = rift.getAllVisitors().size();
        long spawnedAt = rift.getCreatedAtMillis();
        long endedAt = rift.getEndedAtMillis() > 0L ? rift.getEndedAtMillis() : System.currentTimeMillis();

        String sql = """
                INSERT INTO rift_history
                    (rift_id, rank_type, world_name, x, y, z, state, boss_defeated, total_visitors, spawned_at, ended_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(rift_id) DO UPDATE SET
                    state = excluded.state,
                    boss_defeated = excluded.boss_defeated,
                    total_visitors = excluded.total_visitors,
                    ended_at = excluded.ended_at;
                """;

        return asyncExecutor.runAsync(() -> {
            try (Connection connection = getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, riftId);
                ps.setString(2, rankType);
                ps.setString(3, worldName);
                ps.setDouble(4, x);
                ps.setDouble(5, y);
                ps.setDouble(6, z);
                ps.setString(7, state);
                ps.setInt(8, bossDefeated);
                ps.setInt(9, totalVisitors);
                ps.setLong(10, spawnedAt);
                ps.setLong(11, endedAt);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record rift end for " + riftId, ex);
            }
        });
    }

    public CompletableFuture<Void> recordPlayerEntry(UUID playerId, String username) {
        if (playerId == null || !isReady()) {
            return CompletableFuture.completedFuture(null);
        }

        String uuidStr = playerId.toString();
        String safeName = username != null ? username : "Unknown";
        long now = System.currentTimeMillis();

        String sql = """
                INSERT INTO player_rift_stats (uuid, username, rifts_entered, last_seen)
                VALUES (?, ?, 1, ?)
                ON CONFLICT(uuid) DO UPDATE SET
                    username = excluded.username,
                    rifts_entered = rifts_entered + 1,
                    last_seen = excluded.last_seen;
                """;

        return asyncExecutor.runAsync(() -> {
            try (Connection connection = getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuidStr);
                ps.setString(2, safeName);
                ps.setLong(3, now);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record rift entry for " + uuidStr, ex);
            }
        });
    }

    public CompletableFuture<Void> recordPlayerClear(UUID playerId, String username, RiftType rank) {
        if (playerId == null || rank == null || !isReady()) {
            return CompletableFuture.completedFuture(null);
        }

        String uuidStr = playerId.toString();
        String safeName = username != null ? username : "Unknown";
        long now = System.currentTimeMillis();

        String selectSql = "SELECT highest_rank FROM player_rift_stats WHERE uuid = ?;";
        String upsertSql = """
                INSERT INTO player_rift_stats (uuid, username, rifts_cleared, highest_rank, last_seen)
                VALUES (?, ?, 1, ?, ?)
                ON CONFLICT(uuid) DO UPDATE SET
                    username = excluded.username,
                    rifts_cleared = rifts_cleared + 1,
                    highest_rank = excluded.highest_rank,
                    last_seen = excluded.last_seen;
                """;

        return asyncExecutor.runAsync(() -> {
            try (Connection connection = getConnection()) {
                RiftType bestRank = rank;
                try (PreparedStatement selectPs = connection.prepareStatement(selectSql)) {
                    selectPs.setString(1, uuidStr);
                    try (ResultSet rs = selectPs.executeQuery()) {
                        if (rs.next()) {
                            RiftType existing = RiftType.fromString(rs.getString("highest_rank"));
                            if (existing != null && existing.ordinal() > bestRank.ordinal()) {
                                bestRank = existing;
                            }
                        }
                    }
                }

                try (PreparedStatement upsertPs = connection.prepareStatement(upsertSql)) {
                    upsertPs.setString(1, uuidStr);
                    upsertPs.setString(2, safeName);
                    upsertPs.setString(3, bestRank.name());
                    upsertPs.setLong(4, now);
                    upsertPs.executeUpdate();
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to record rift clear for " + uuidStr, ex);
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
