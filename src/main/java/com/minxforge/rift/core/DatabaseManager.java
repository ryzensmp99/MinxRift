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
            migratePlayerStatsColumns(connection);
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to initialize database schema", ex);
        }
    }

    private void migratePlayerStatsColumns(Connection connection) throws SQLException {
        Set<String> existingColumns = new HashSet<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA table_info(player_rift_stats);")) {
            while (rs.next()) {
                String name = rs.getString("name");
                if (name != null) {
                    existingColumns.add(name.toLowerCase(Locale.ROOT));
                }
            }
        }

        try (Statement alter = connection.createStatement()) {
            if (!existingColumns.contains("kills")) {
                alter.execute("ALTER TABLE player_rift_stats ADD COLUMN kills INTEGER NOT NULL DEFAULT 0;");
            }
            if (!existingColumns.contains("damage_dealt")) {
                alter.execute("ALTER TABLE player_rift_stats ADD COLUMN damage_dealt REAL NOT NULL DEFAULT 0;");
            }
            if (!existingColumns.contains("shards")) {
                alter.execute("ALTER TABLE player_rift_stats ADD COLUMN shards INTEGER NOT NULL DEFAULT 0;");
            }
            if (!existingColumns.contains("keystone_crafted")) {
                alter.execute("ALTER TABLE player_rift_stats ADD COLUMN keystone_crafted INTEGER NOT NULL DEFAULT 0;");
            }
            if (!existingColumns.contains("codex_given")) {
                alter.execute("ALTER TABLE player_rift_stats ADD COLUMN codex_given INTEGER NOT NULL DEFAULT 0;");
            }
        }
    }

    public boolean isReady() {
        HikariDataSource ds = this.dataSource;
        return ds != null && !ds.isClosed();
    }

    public Connection getConnection() throws SQLException {
        HikariDataSource ds = this.dataSource;
        if (ds == null || ds.isClosed()) {
            throw new SQLException("Database connection pool is not initialized.");
        }
        return ds.getConnection();
    }

    public void recordRiftStart(RiftInstance rift) {
        if (rift == null || !isReady()) {
            return;
        }
        Location gate = rift.getGateLocation();
        String worldName = (gate != null && gate.getWorld() != null) ? gate.getWorld().getName() : "unknown";
        double x = gate != null ? gate.getX() : 0.0;
        double y = gate != null ? gate.getY() : 0.0;
        double z = gate != null ? gate.getZ() : 0.0;
        String riftId = rift.getId().toString();
        String rankType = rift.getType().name();
        String state = rift.getState().name();
        long spawnedAt = rift.getCreatedAtMillis();

        asyncExecutor.execute(() -> {
            String sql = """
                    INSERT INTO rift_history (
                        rift_id, rank_type, world_name, x, y, z, state, boss_defeated, total_visitors, spawned_at, ended_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0, ?, NULL)
                    ON CONFLICT(rift_id) DO UPDATE SET
                        state = excluded.state;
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
                ps.setLong(8, spawnedAt);
                ps.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.SEVERE, "Failed to record rift start for " + riftId, ex);
            }
        });
    }

    public void recordRiftEnd(RiftInstance rift) {
        if (rift == null || !isReady()) {
            return;
        }
        String riftId = rift.getId().toString();
        String state = rift.getState().name();
        int bossDefeated = rift.isBossDefeated() ? 1 : 0;
        int totalVisitors = rift.getAllVisitors().size();
        long endedAt = rift.getEndedAtMillis() > 0L ? rift.getEndedAtMillis() : System.currentTimeMillis();

        asyncExecutor.execute(() -> {
            String sql = """
                    UPDATE rift_history
                    SET state = ?, boss_defeated = ?, total_visitors = ?, ended_at = ?
                    WHERE rift_id = ?;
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
                plugin.getLogger().log(Level.SEVERE, "Failed to record rift end for " + riftId, ex);
            }
        });
    }

    public void recordPlayerEntry(UUID uuid, String username, RiftType rank) {
        if (uuid == null || !isReady()) {
            return;
        }
        String safeName = (username == null || username.isBlank()) ? uuid.toString() : username;
        RiftType resolvedRank = rank != null ? rank : RiftType.E_RANK;
        long now = System.currentTimeMillis();

        asyncExecutor.execute(() -> {
            try (Connection connection = getConnection()) {
                String currentRank = fetchHighestRank(connection, uuid);
                String nextRank = selectHighestRank(currentRank, resolvedRank);
                String sql = """
                        INSERT INTO player_rift_stats (
                            uuid, username, rifts_entered, rifts_cleared, highest_rank, last_seen
                        ) VALUES (?, ?, 1, 0, ?, ?)
                        ON CONFLICT(uuid) DO UPDATE SET
                            username = excluded.username,
                            rifts_entered = rifts_entered + 1,
                            highest_rank = ?,
                            last_seen = excluded.last_seen;
                        """;
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, safeName);
                    ps.setString(3, nextRank);
                    ps.setLong(4, now);
                    ps.setString(5, nextRank);
                    ps.executeUpdate();
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.SEVERE, "Failed to record rift entry for " + uuid, ex);
            }
        });
    }

    public void recordRiftEntry(UUID uuid, String username, RiftType rank) {
        recordPlayerEntry(uuid, username, rank);
    }

    public void recordPlayerClear(UUID uuid, String username, RiftType rank) {
        if (uuid == null || !isReady()) {
            return;
        }
        String safeName = (username == null || username.isBlank()) ? uuid.toString() : username;
        RiftType resolvedRank = rank != null ? rank : RiftType.E_RANK;
        long now = System.currentTimeMillis();

        asyncExecutor.execute(() -> {
            try (Connection connection = getConnection()) {
                String currentRank = fetchHighestRank(connection, uuid);
                String nextRank = selectHighestRank(currentRank, resolvedRank);
                String sql = """
                        INSERT INTO player_rift_stats (
                            uuid, username, rifts_entered, rifts_cleared, highest_rank, last_seen
                        ) VALUES (?, ?, 0, 1, ?, ?)
                        ON CONFLICT(uuid) DO UPDATE SET
                            username = excluded.username,
                            rifts_cleared = rifts_cleared + 1,
                            highest_rank = ?,
                            last_seen = excluded.last_seen;
                        """;
                try (PreparedStatement ps = connection.prepareStatement(sql)) {
                    ps.setString(1, uuid.toString());
                    ps.setString(2, safeName);
                    ps.setString(3, nextRank);
                    ps.setLong(4, now);
                    ps.setString(5, nextRank);
                    ps.executeUpdate();
                }
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.SEVERE, "Failed to record rift clear for " + uuid, ex);
            }
        });
    }

    public void recordPlayerClear(UUID uuid, RiftType rank) {
        recordPlayerClear(uuid, null, rank);
    }

    public void recordRiftClear(UUID uuid, String username, RiftType rank) {
        recordPlayerClear(uuid, username, rank);
    }

    public void recordRiftClear(UUID uuid, RiftType rank) {
        recordPlayerClear(uuid, null, rank);
    }

    private String fetchHighestRank(Connection connection, UUID uuid) throws SQLException {
        String sql = "SELECT highest_rank FROM player_rift_stats WHERE uuid = ?;";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("highest_rank");
                }
            }
        }
        return RiftType.E_RANK.name();
    }

    private String selectHighestRank(String existingRaw, RiftType candidate) {
        RiftType existing = existingRaw != null ? RiftType.fromString(existingRaw) : null;
        if (existing == null || candidate.ordinal() > existing.ordinal()) {
            return candidate.name();
        }
        return existing.name();
    }

    public void shutdown() {
        HikariDataSource ds = this.dataSource;
        if (ds != null && !ds.isClosed()) {
            ds.close();
        }
        this.dataSource = null;
    }
}
