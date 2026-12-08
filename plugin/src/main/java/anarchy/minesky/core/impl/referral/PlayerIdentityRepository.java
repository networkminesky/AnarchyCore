package anarchy.minesky.core.impl.referral;

import anarchy.minesky.core.impl.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class PlayerIdentityRepository {

    private final DatabaseManager database;

    public PlayerIdentityRepository(DatabaseManager database) {
        this.database = database;
    }

    public boolean isActive() {
        return database.isActive();
    }

    public long ensureFirstJoin(UUID uuid, String clientBrand) {
        if (!isActive()) {
            return System.currentTimeMillis();
        }
        Long result = database.querySync(connection -> upsertFirstJoin(connection, uuid, clientBrand));
        return result != null ? result : System.currentTimeMillis();
    }

    public Long getFirstJoinAt(UUID uuid) {
        if (!isActive()) {
            return null;
        }
        return database.querySync(connection -> selectFirstJoin(connection, uuid));
    }

    public String getDiscoverySource(UUID uuid) {
        if (!isActive()) {
            return null;
        }
        return database.querySync(connection -> selectDiscoverySource(connection, uuid));
    }

    public CompletableFuture<Boolean> saveDiscoverySourceAsync(UUID uuid, String sourceId) {
        if (!isActive() || uuid == null || sourceId == null || sourceId.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        String normalized = sourceId.trim().toLowerCase(Locale.ROOT);
        return database.submit(connection -> upsertDiscoverySource(connection, uuid, normalized));
    }

    private static long upsertFirstJoin(Connection connection, UUID uuid, String clientBrand) throws SQLException {
        long now = System.currentTimeMillis();
        String brand = clientBrand != null ? clientBrand : "";
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO ac_player_identity (player_uuid, first_join_at, client_brand)
                VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE player_uuid = player_uuid
                """)) {
            ps.setString(1, uuid.toString());
            ps.setLong(2, now);
            ps.setString(3, brand);
            ps.executeUpdate();
        }
        Long existing = selectFirstJoin(connection, uuid);
        return existing != null ? existing : now;
    }

    private static Long selectFirstJoin(Connection connection, UUID uuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT first_join_at FROM ac_player_identity WHERE player_uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return rs.getLong("first_join_at");
            }
        }
    }

    private static String selectDiscoverySource(Connection connection, UUID uuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT discovery_source FROM ac_player_identity WHERE player_uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return rs.getString("discovery_source");
            }
        }
    }

    private static boolean upsertDiscoverySource(Connection connection, UUID uuid, String sourceId) throws SQLException {
        String existing = selectDiscoverySource(connection, uuid);
        if (existing != null && !existing.isBlank()) {
            return false;
        }
        long now = System.currentTimeMillis();
        try (PreparedStatement update = connection.prepareStatement("""
                UPDATE ac_player_identity
                SET discovery_source = ?, discovery_recorded_at = ?
                WHERE player_uuid = ?
                  AND (discovery_source IS NULL OR discovery_source = '')
                """)) {
            update.setString(1, sourceId);
            update.setLong(2, now);
            update.setString(3, uuid.toString());
            if (update.executeUpdate() > 0) {
                return true;
            }
        }
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO ac_player_identity (player_uuid, first_join_at, client_brand, discovery_source, discovery_recorded_at)
                VALUES (?, ?, '', ?, ?)
                """)) {
            insert.setString(1, uuid.toString());
            insert.setLong(2, now);
            insert.setString(3, sourceId);
            insert.setLong(4, now);
            insert.executeUpdate();
            return true;
        } catch (SQLException duplicate) {
            if (!isDuplicatePlayer(duplicate)) {
                throw duplicate;
            }
        }
        try (PreparedStatement retry = connection.prepareStatement("""
                UPDATE ac_player_identity
                SET discovery_source = ?, discovery_recorded_at = ?
                WHERE player_uuid = ?
                  AND (discovery_source IS NULL OR discovery_source = '')
                """)) {
            retry.setString(1, sourceId);
            retry.setLong(2, now);
            retry.setString(3, uuid.toString());
            return retry.executeUpdate() > 0;
        }
    }

    private static boolean isDuplicatePlayer(SQLException error) {
        String state = error.getSQLState();
        return "23505".equals(state) || "23001".equals(state);
    }
}