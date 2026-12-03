package anarchy.minesky.core.playerlookup;

import anarchy.minesky.core.impl.playerlookup.PlayerLookupResolution;
import anarchy.minesky.core.impl.playerlookup.PlayerLookupResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerLookupResolutionTest {

    private static final UUID PIRATE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PREMIUM = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void sameNickTwoUuidsPicksDataFileWithoutAmbiguity() {
        var raw = List.of(
                new PlayerLookupResolution.Candidate(PIRATE, "Jotatoon_", 0, 5_000L),
                new PlayerLookupResolution.Candidate(PREMIUM, "Jotatoon_", 0, 1_000L));

        PlayerLookupResolution.DataFileProbe probe = new PlayerLookupResolution.DataFileProbe() {
            @Override
            public boolean hasDataFile(UUID uuid) {
                return uuid.equals(PREMIUM);
            }

            @Override
            public long dataFileLastModified(UUID uuid) {
                return uuid.equals(PREMIUM) ? 9_000L : 0L;
            }
        };

        PlayerLookupResult result = PlayerLookupResolution.pickBest("Jotatoon_", raw, probe);
        assertInstanceOf(PlayerLookupResult.Offline.class, result);
        assertEquals(PREMIUM, ((PlayerLookupResult.Offline) result).uuid());
        assertEquals("Jotatoon_", result.displayNameOrNull());
    }

    @Test
    void exactNickResolvesDespiteOtherPrefixMatches() {
        var raw = List.of(
                new PlayerLookupResolution.Candidate(PREMIUM, "Jotatoon_", 0, 1L),
                new PlayerLookupResolution.Candidate(UUID.randomUUID(), "Jotatoon_2", 1, 1L));

        PlayerLookupResult result = PlayerLookupResolution.pickBest("Jotatoon_", raw, null);
        assertInstanceOf(PlayerLookupResult.Offline.class, result);
        assertEquals(PREMIUM, ((PlayerLookupResult.Offline) result).uuid());
    }

    @Test
    void partialOfflinePrefixResolvesSingleNick() {
        UUID only = UUID.randomUUID();
        var raw = List.of(new PlayerLookupResolution.Candidate(only, "Jotatoon_", 1, 1L));

        PlayerLookupResult result = PlayerLookupResolution.pickBest("jot", raw, null);
        assertInstanceOf(PlayerLookupResult.Offline.class, result);
        assertEquals(only, ((PlayerLookupResult.Offline) result).uuid());
        assertEquals("Jotatoon_", result.displayNameOrNull());
    }

    @Test
    void ambiguityOnlyWhenDistinctNicksTieAtBestScore() {
        var raw = List.of(
                new PlayerLookupResolution.Candidate(UUID.randomUUID(), "Joao123", 1, 1L),
                new PlayerLookupResolution.Candidate(UUID.randomUUID(), "Jotatoon_", 1, 1L));

        PlayerLookupResult result = PlayerLookupResolution.pickBest("J", raw, null);
        assertInstanceOf(PlayerLookupResult.Ambiguous.class, result);
        PlayerLookupResult.Ambiguous ambiguous = (PlayerLookupResult.Ambiguous) result;
        assertTrue(ambiguous.suggestions().size() >= 2);
    }
}