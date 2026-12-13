package anarchy.minesky.core.impl.referral;

import anarchy.minesky.core.impl.database.DatabaseManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class ReferralAnalyticsRepository {

    private final DatabaseManager database;

    public ReferralAnalyticsRepository(DatabaseManager database) {
        this.database = database;
    }

    public boolean isActive() {
        return database.isActive();
    }

    public CompletableFuture<ReferralAnalyticsReport> loadAsync(long sinceMillis) {
        if (!isActive()) {
            return CompletableFuture.completedFuture(null);
        }
        long since = Math.max(0L, sinceMillis);
        return database.submit(connection -> loadReport(connection, since));
    }

    public CompletableFuture<PlayerAnalytics> loadPlayerAsync(UUID uuid) {
        if (!isActive() || uuid == null) {
            return CompletableFuture.completedFuture(null);
        }
        return database.submit(connection -> loadPlayer(connection, uuid));
    }

    private static ReferralAnalyticsReport loadReport(Connection connection, long sinceMillis) throws SQLException {
        int joined = 0;
        int dialogSeen = 0;
        int answered = 0;
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT COUNT(*) AS joined,
                       COALESCE(SUM(referral_dialog_seen), 0) AS seen,
                       COALESCE(SUM(CASE
                           WHEN discovery_source IS NOT NULL AND discovery_source <> '' THEN 1
                           ELSE 0
                       END), 0) AS answered
                FROM ac_player_identity
                WHERE first_join_at >= ?
                """)) {
            ps.setLong(1, sinceMillis);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    joined = count(rs, "joined");
                    dialogSeen = count(rs, "seen");
                    answered = count(rs, "answered");
                }
            }
        }

        Map<String, Integer> sources = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT discovery_source AS source, COUNT(*) AS cnt
                FROM ac_player_identity
                WHERE first_join_at >= ?
                  AND discovery_source IS NOT NULL
                  AND discovery_source <> ''
                GROUP BY discovery_source
                ORDER BY cnt DESC, discovery_source ASC
                """)) {
            ps.setLong(1, sinceMillis);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String source = rs.getString("source");
                    if (source == null || source.isBlank()) {
                        continue;
                    }
                    sources.put(source, count(rs, "cnt"));
                }
            }
        }

        Map<String, Integer> statuses = new LinkedHashMap<>();
        for (ReferralStatus status : ReferralStatus.values()) {
            statuses.put(status.dbValue(), 0);
        }
        int redemptions = 0;
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT status, COUNT(*) AS cnt
                FROM ac_referral_redemptions
                WHERE created_at >= ?
                GROUP BY status
                """)) {
            ps.setLong(1, sinceMillis);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int count = count(rs, "cnt");
                    redemptions += count;
                    String status = rs.getString("status");
                    if (status != null) {
                        statuses.put(status, count);
                    }
                }
            }
        }

        int codes = scalar(connection, """
                SELECT COUNT(*) AS cnt FROM ac_referral_codes WHERE created_at >= ?
                """, sinceMillis);
        int blocked = scalar(connection, """
                SELECT COUNT(*) AS cnt FROM ac_referral_blocks WHERE blocked_at >= ?
                """, sinceMillis);

        return new ReferralAnalyticsReport(
                sinceMillis,
                joined,
                dialogSeen,
                answered,
                Map.copyOf(sources),
                Map.copyOf(statuses),
                codes,
                blocked,
                redemptions);
    }

    private static PlayerAnalytics loadPlayer(Connection connection, UUID uuid) throws SQLException {
        String discovery = null;
        Long recordedAt = null;
        boolean dialogSeen = false;
        Long firstJoinAt = null;
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT first_join_at, referral_dialog_seen, discovery_source, discovery_recorded_at
                FROM ac_player_identity
                WHERE player_uuid = ?
                """)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    firstJoinAt = rs.getLong("first_join_at");
                    dialogSeen = rs.getBoolean("referral_dialog_seen");
                    discovery = rs.getString("discovery_source");
                    long recorded = rs.getLong("discovery_recorded_at");
                    if (!rs.wasNull()) {
                        recordedAt = recorded;
                    }
                }
            }
        }

        String redemptionStatus = null;
        String redemptionCode = null;
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT status, code
                FROM ac_referral_redemptions
                WHERE invitee_uuid = ?
                """)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    redemptionStatus = rs.getString("status");
                    redemptionCode = rs.getString("code");
                }
            }
        }

        int referred = scalar(connection, """
                SELECT COUNT(*) AS cnt FROM ac_referral_redemptions WHERE referrer_uuid = ?
                """, uuid.toString());

        return new PlayerAnalytics(
                discovery,
                recordedAt,
                dialogSeen,
                firstJoinAt,
                redemptionStatus,
                redemptionCode,
                referred);
    }

    private static int scalar(Connection connection, String sql, long sinceMillis) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, sinceMillis);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? count(rs, "cnt") : 0;
            }
        }
    }

    private static int scalar(Connection connection, String sql, String uuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? count(rs, "cnt") : 0;
            }
        }
    }

    private static int count(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        if (rs.wasNull() || value <= 0L) {
            return 0;
        }
        return value > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) value;
    }
}
