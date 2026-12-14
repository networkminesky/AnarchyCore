package anarchy.minesky.core.impl.playerlookup;

import anarchy.minesky.core.impl.database.DatabaseManager;
import anarchy.minesky.core.impl.staffinventory.PlayerDataFileLocator;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Resolvedor central de nick parcial com anti-vanish e tratamento de ambiguidade.
 */
public final class PlayerLookup {

    private final @Nullable DatabaseManager database;
    private final @Nullable PlayerDataFileLocator playerDataFiles;
    private final PlayerLookupResolution.DataFileProbe dataFileProbe;

    public PlayerLookup(@Nullable DatabaseManager database) {
        this(database, null);
    }

    public PlayerLookup(@Nullable DatabaseManager database, @Nullable PlayerDataFileLocator playerDataFiles) {
        this.database = database;
        this.playerDataFiles = playerDataFiles;
        this.dataFileProbe = playerDataFiles == null ? null : new PlayerLookupResolution.DataFileProbe() {
            @Override
            public boolean hasDataFile(UUID uuid) {
                return playerDataFiles.exists(uuid);
            }

            @Override
            public long dataFileLastModified(UUID uuid) {
                return playerDataFiles.lastModified(uuid);
            }
        };
    }

    public @Nullable Player findOnline(CommandSender sender, String input) {
        PlayerLookupResult result = resolveOnline(sender, input);
        return result instanceof PlayerLookupResult.Online online ? online.player() : null;
    }

    public PlayerLookupResult resolveOnline(CommandSender sender, String input) {
        if (input == null || input.isBlank()) {
            return new PlayerLookupResult.NotFound("");
        }
        String query = input.trim();
        List<PlayerLookupResolution.Candidate> matches = collectOnlineCandidates(sender, query);
        return PlayerLookupResolution.pickBest(query, matches, null);
    }

    public PlayerLookupResult resolveCached(CommandSender sender, String input) {
        PlayerLookupResult online = resolveOnline(sender, input);
        if (online instanceof PlayerLookupResult.Online) {
            return online;
        }
        if (online instanceof PlayerLookupResult.Ambiguous) {
            return online;
        }
        return pickOffline(input, collectOfflineCandidates(input));
    }

    public CompletableFuture<PlayerLookupResult> resolveAnyAsync(CommandSender sender, String input) {
        PlayerLookupResult online = resolveOnline(sender, input);
        if (online instanceof PlayerLookupResult.Online) {
            return CompletableFuture.completedFuture(online);
        }
        if (online instanceof PlayerLookupResult.Ambiguous) {
            return CompletableFuture.completedFuture(online);
        }

        String query = input == null ? "" : input.trim();
        if (query.isEmpty()) {
            return CompletableFuture.completedFuture(new PlayerLookupResult.NotFound(query));
        }

        if (database == null || !database.isActive()) {
            return CompletableFuture.completedFuture(pickOffline(query, collectOfflineCandidates(query)));
        }

        // O scan local de OfflinePlayers e a consulta SQL rodam no executor do banco.
        return database.submit(connection -> {
            List<PlayerLookupResolution.Candidate> batch = new ArrayList<>(collectOfflineCandidates(query));
            batch.addAll(searchDatabase(connection, query));
            return pickOffline(query, batch);
        });
    }

    private PlayerLookupResult pickOffline(String query, List<PlayerLookupResolution.Candidate> candidates) {
        return PlayerLookupResolution.pickBest(query, candidates, dataFileProbe);
    }

    private List<PlayerLookupResolution.Candidate> collectOfflineCandidates(String input) {
        if (input == null || input.isBlank()) {
            return List.of();
        }
        String query = input.trim();
        Map<UUID, PlayerLookupResolution.Candidate> merged = new LinkedHashMap<>();

        OfflinePlayer exactCached = Bukkit.getOfflinePlayerIfCached(query);
        if (exactCached != null && exactCached.getName() != null) {
            addOfflineCandidate(merged, exactCached, query);
        }

        for (OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
            addOfflineCandidate(merged, offline, query);
        }

        return new ArrayList<>(merged.values());
    }

    private static void addOfflineCandidate(
            Map<UUID, PlayerLookupResolution.Candidate> merged,
            OfflinePlayer offline,
            String query) {
        String name = offline.getName();
        if (name == null || name.isBlank()) {
            return;
        }
        int score = PlayerLookupResolution.scoreName(name, query);
        if (score >= PlayerLookupResolution.SCORE_NONE) {
            return;
        }
        long recency = Math.max(offline.getLastPlayed(), 0L);
        PlayerLookupResolution.Candidate candidate =
                new PlayerLookupResolution.Candidate(offline.getUniqueId(), name, score, recency);
        PlayerLookupResolution.Candidate current = merged.get(candidate.uuid());
        if (current == null || candidate.score() < current.score()
                || (candidate.score() == current.score() && candidate.recencyMillis() > current.recencyMillis())) {
            merged.put(candidate.uuid(), candidate);
        }
    }

    private static List<PlayerLookupResolution.Candidate> searchDatabase(Connection connection, String query)
            throws SQLException {
        Map<UUID, PlayerLookupResolution.Candidate> merged = new LinkedHashMap<>();
        collectDbTable(connection, """
                SELECT uuid, latest_nickname, updated_at FROM ac_player_data
                WHERE LOWER(latest_nickname) LIKE LOWER(?)
                LIMIT 64
                """, "%" + query + "%", merged, query, true);
        collectDbTable(connection, """
                SELECT uuid, player_name,
                       GREATEST(COALESCE(last_join_at, 0), COALESCE(last_quit_at, 0)) AS seen,
                       updated_at
                FROM ac_player_presence
                WHERE LOWER(player_name) LIKE LOWER(?)
                LIMIT 64
                """, "%" + query + "%", merged, query, false);
        return new ArrayList<>(merged.values());
    }

    private static void collectDbTable(
            Connection connection,
            String sql,
            String likePattern,
            Map<UUID, PlayerLookupResolution.Candidate> merged,
            String query,
            boolean useUpdatedAtOnly) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, likePattern);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString(1));
                    String name = rs.getString(2);
                    if (name == null || name.isBlank()) {
                        continue;
                    }
                    long recency = 0L;
                    if (useUpdatedAtOnly) {
                        Timestamp updated = rs.getTimestamp(3);
                        if (updated != null) {
                            recency = updated.getTime();
                        }
                    } else {
                        recency = Math.max(rs.getLong(3), 0L);
                        Timestamp updated = rs.getTimestamp(4);
                        if (updated != null) {
                            recency = Math.max(recency, updated.getTime());
                        }
                    }
                    int score = PlayerLookupResolution.scoreName(name, query);
                    if (score >= PlayerLookupResolution.SCORE_NONE) {
                        continue;
                    }
                    PlayerLookupResolution.Candidate candidate =
                            new PlayerLookupResolution.Candidate(uuid, name, score, recency);
                    PlayerLookupResolution.Candidate current = merged.get(uuid);
                    if (current == null || candidate.score() < current.score()
                            || (candidate.score() == current.score()
                            && candidate.recencyMillis() > current.recencyMillis())) {
                        merged.put(uuid, candidate);
                    }
                }
            }
        }
    }

    public List<String> tabOnlineNames(CommandSender sender, String partial) {
        String needle = partial == null ? "" : partial.toLowerCase(Locale.ROOT);
        List<String> startsWith = new ArrayList<>();
        List<String> contains = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!isVisibleTo(sender, online)) {
                continue;
            }
            String name = online.getName();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.startsWith(needle)) {
                startsWith.add(name);
            } else if (needle.isEmpty() || lower.contains(needle)) {
                contains.add(name);
            }
        }
        startsWith.sort(String.CASE_INSENSITIVE_ORDER);
        contains.sort(String.CASE_INSENSITIVE_ORDER);
        List<String> result = new ArrayList<>(startsWith.size() + contains.size());
        result.addAll(startsWith);
        result.addAll(contains);
        return result;
    }

    public List<String> tabAnyNames(CommandSender sender, String partial) {
        String needle = partial == null ? "" : partial.toLowerCase(Locale.ROOT);
        Map<String, String> names = new LinkedHashMap<>();

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!isVisibleTo(sender, online)) {
                continue;
            }
            addTabName(names, online.getName(), needle);
        }

        if (!needle.isEmpty()) {
            OfflinePlayer exactCached = Bukkit.getOfflinePlayerIfCached(partial);
            if (exactCached != null && exactCached.getName() != null) {
                addTabName(names, exactCached.getName(), needle);
            }
        }

        for (OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
            String name = offline.getName();
            if (name == null) {
                continue;
            }
            addTabName(names, name, needle);
        }

        return names.values().stream()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .limit(32)
                .toList();
    }

    private static void addTabName(Map<String, String> sink, String name, String needle) {
        String key = name.toLowerCase(Locale.ROOT);
        if (sink.containsKey(key)) {
            return;
        }
        if (needle.isEmpty() || key.startsWith(needle) || key.contains(needle)) {
            sink.put(key, name);
        }
    }

    private static List<PlayerLookupResolution.Candidate> collectOnlineCandidates(CommandSender sender, String query) {
        List<PlayerLookupResolution.Candidate> matches = new ArrayList<>();
        Player exact = Bukkit.getPlayerExact(query);
        if (exact != null && isVisibleTo(sender, exact)) {
            matches.add(new PlayerLookupResolution.Candidate(
                    exact.getUniqueId(), exact.getName(), PlayerLookupResolution.SCORE_EXACT, Long.MAX_VALUE));
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!isVisibleTo(sender, online)) {
                continue;
            }
            if (exact != null && online.getUniqueId().equals(exact.getUniqueId())) {
                continue;
            }
            int score = PlayerLookupResolution.scoreName(online.getName(), query);
            if (score < PlayerLookupResolution.SCORE_NONE) {
                matches.add(new PlayerLookupResolution.Candidate(
                        online.getUniqueId(), online.getName(), score, Long.MAX_VALUE));
            }
        }
        return matches;
    }

    private static boolean isVisibleTo(CommandSender sender, Player candidate) {
        if (!(sender instanceof Player viewer)) {
            return true;
        }
        return viewer.canSee(candidate);
    }
}