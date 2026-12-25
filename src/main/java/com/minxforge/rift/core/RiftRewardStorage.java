package com.minxforge.rift.core;

import com.minxforge.rift.MinxRift;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.logging.Level;

public final class RiftRewardStorage {

    private final MinxRift plugin;
    private final DatabaseManager databaseManager;
    private final AsyncExecutor asyncExecutor;

    public RiftRewardStorage(MinxRift plugin, DatabaseManager databaseManager, AsyncExecutor asyncExecutor) {
        this.plugin = plugin;
        this.databaseManager = databaseManager;
        this.asyncExecutor = asyncExecutor;
    }

    public void recordBossReward(
            UUID uuid,
            String username,
            long shardsToAdd,
            double damageToAdd,
            boolean incrementClear,
            boolean incrementKill,
            String rankName
    ) {
        if (uuid == null) {
            return;
        }
        String safeName = (username == null || username.isBlank()) ? "Unknown" : username;
        String safeRank = (rankName == null || rankName.isBlank()) ? "E_RANK" : rankName;

        asyncExecutor.execute(() -> {
            if (!databaseManager.isReady()) {
                plugin.getLogger().warning("Database not ready; skipped persisting reward for " + safeName);
                return;
            }

            String sql = """
                    INSERT INTO player_rift_stats (
                        uuid, username, rifts_entered, rifts_cleared, highest_rank,
                        kills, damage_dealt, shards, keystone_crafted, codex_given, last_seen
                    ) VALUES (?, ?, 0, ?, ?, ?, ?, ?, 0, 0, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        username = excluded.username,
                        rifts_cleared = rifts_cleared + excluded.rifts_cleared,
                        kills = kills + excluded.kills,
                        damage_dealt = damage_dealt + excluded.damage_dealt,
                        shards = shards + excluded.shards,
                        last_seen = excluded.last_seen;
                    """;

            try (Connection connection = databaseManager.getConnection();
                 PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.setString(1, uuid.toString());
                stmt.setString(2, safeName);
                stmt.setInt(3, incrementClear ? 1 : 0);
                stmt.setString(4, safeRank);
                stmt.setInt(5, incrementKill ? 1 : 0);
                stmt.setDouble(6, Math.max(0.0, damageToAdd));
                stmt.setLong(7, Math.max(0L, shardsToAdd));
                stmt.setLong(8, System.currentTimeMillis());
                stmt.executeUpdate();
            } catch (SQLException ex) {
                plugin.getLogger().log(Level.WARNING, "Failed to persist boss reward for " + safeName, ex);
            }
        });
    }
}
