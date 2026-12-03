package anarchy.minesky.core.impl.playerlookup;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Lógica pura de deduplicação, colapso por nick e desambiguação (testável sem Bukkit online).
 */
public final class PlayerLookupResolution {

    public static final int MAX_SUGGESTIONS = 5;
    public static final int SCORE_EXACT = 0;
    public static final int SCORE_PREFIX = 1;
    public static final int SCORE_CONTAINS = 2;
    public static final int SCORE_NONE = 99;

    public interface DataFileProbe {
        boolean hasDataFile(UUID uuid);

        long dataFileLastModified(UUID uuid);
    }

    public record Candidate(UUID uuid, String name, int score, long recencyMillis) {}

    private PlayerLookupResolution() {}

    public static int scoreName(String name, String query) {
        if (name == null || query == null) {
            return SCORE_NONE;
        }
        if (name.equalsIgnoreCase(query)) {
            return SCORE_EXACT;
        }
        String lowerName = name.toLowerCase(Locale.ROOT);
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        if (lowerName.startsWith(lowerQuery)) {
            return SCORE_PREFIX;
        }
        if (lowerName.contains(lowerQuery)) {
            return SCORE_CONTAINS;
        }
        return SCORE_NONE;
    }

    public static List<Candidate> dedupeByUuid(List<Candidate> input) {
        Map<UUID, Candidate> best = new LinkedHashMap<>();
        for (Candidate candidate : input) {
            Candidate current = best.get(candidate.uuid());
            if (current == null || isBetterCandidate(candidate, current)) {
                best.put(candidate.uuid(), candidate);
            }
        }
        return new ArrayList<>(best.values());
    }

    private static boolean isBetterCandidate(Candidate next, Candidate current) {
        if (next.score() != current.score()) {
            return next.score() < current.score();
        }
        return next.recencyMillis() > current.recencyMillis();
    }

    public static List<Candidate> collapseByNick(List<Candidate> input, DataFileProbe probe) {
        Map<String, List<Candidate>> grouped = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Candidate candidate : input) {
            grouped.computeIfAbsent(candidate.name(), key -> new ArrayList<>()).add(candidate);
        }
        List<Candidate> collapsed = new ArrayList<>(grouped.size());
        for (List<Candidate> sameNick : grouped.values()) {
            collapsed.add(pickBestUuidForNick(sameNick, probe));
        }
        return collapsed;
    }

    static Candidate pickBestUuidForNick(List<Candidate> sameNick, DataFileProbe probe) {
        return sameNick.stream()
                .max(Comparator
                        .comparing((Candidate c) -> probe.hasDataFile(c.uuid()))
                        .thenComparing(c -> probe.dataFileLastModified(c.uuid()))
                        .thenComparingLong(Candidate::recencyMillis)
                        .thenComparingInt(c -> -c.score())
                        .thenComparing(c -> c.uuid().toString()))
                .orElse(sameNick.getFirst());
    }

    public static PlayerLookupResult pickBest(String query, List<Candidate> raw, @Nullable DataFileProbe probe) {
        if (raw == null || raw.isEmpty()) {
            return new PlayerLookupResult.NotFound(query);
        }
        DataFileProbe effective = probe == null ? noopProbe() : probe;

        List<Candidate> deduped = dedupeByUuid(raw);
        List<Candidate> collapsed = collapseByNick(deduped, effective);

        List<Candidate> exactByName = collapsed.stream()
                .filter(candidate -> candidate.name().equalsIgnoreCase(query))
                .toList();
        if (exactByName.size() == 1) {
            return toResult(exactByName.getFirst());
        }

        int bestScore = collapsed.stream().mapToInt(Candidate::score).min().orElse(SCORE_NONE);
        List<Candidate> best = collapsed.stream()
                .filter(candidate -> candidate.score() == bestScore)
                .sorted(Comparator.comparing(candidate -> candidate.name().toLowerCase(Locale.ROOT)))
                .toList();

        if (best.isEmpty()) {
            return new PlayerLookupResult.NotFound(query);
        }

        if (best.size() == 1) {
            return toResult(best.getFirst());
        }

        List<String> distinctNames = best.stream()
                .map(Candidate::name)
                .distinct()
                .toList();
        if (distinctNames.size() == 1) {
            return toResult(best.getFirst());
        }

        List<String> suggestions = distinctNames.stream()
                .limit(MAX_SUGGESTIONS)
                .toList();
        return new PlayerLookupResult.Ambiguous(query, suggestions);
    }

    private static PlayerLookupResult toResult(Candidate winner) {
        if (Bukkit.getServer() != null) {
            Player live = Bukkit.getPlayer(winner.uuid());
            if (live != null && live.isOnline()) {
                return new PlayerLookupResult.Online(live);
            }
        }
        return new PlayerLookupResult.Offline(winner.uuid(), winner.name());
    }

    private static DataFileProbe noopProbe() {
        return new DataFileProbe() {
            @Override
            public boolean hasDataFile(UUID uuid) {
                return false;
            }

            @Override
            public long dataFileLastModified(UUID uuid) {
                return 0L;
            }
        };
    }
}