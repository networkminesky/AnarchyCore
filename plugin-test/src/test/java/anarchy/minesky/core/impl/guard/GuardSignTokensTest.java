package anarchy.minesky.core.impl.guard;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardSignTokensTest {

    @Test
    void nonceAndBatchTokenFitVanillaSignLine() {
        for (long seed = 0; seed < 10_000; seed += 37) {
            String session = GuardSignTokens.newSessionNonce(seed * 1_000_003L);
            assertEquals(6, session.length());
            for (int batch = 1; batch <= 9; batch++) {
                String token = GuardSignTokens.batchNonce(session, batch);
                assertTrue(token.length() <= GuardSignTokens.MAX_SIGN_CHARS,
                        "token de batch excedeu o limite: " + token);
            }
        }
    }

    @Test
    void effectiveFallbackUsesCompactNonceInsteadOfLongConcatenation() {
        GuardProbe probe = new GuardProbe(
                "meteorclient",
                "Meteor Client",
                "key.meteor-client.open-gui",
                "acg7f2meteor9k");

        String session = GuardSignTokens.newSessionNonce(0xDEADBEEFL);
        String batch = GuardSignTokens.batchNonce(session, 3);
        String effective = GuardSignTokens.effectiveFallback(probe, batch);

        assertEquals(batch, effective);
        assertTrue(effective.length() <= GuardSignTokens.MAX_SIGN_CHARS);
        assertTrue(!effective.contains("~"));
    }

    @Test
    void oversizedConfiguredFallbackIsTruncatedWhenNoNonceIsPresent() {
        GuardProbe probe = new GuardProbe(
                "probe",
                "Probe",
                "some.key",
                "fallback-muito-longo-que-nao-cabe-na-linha");
        String effective = GuardSignTokens.effectiveFallback(probe, "");
        assertTrue(effective.length() <= GuardSignTokens.MAX_SIGN_CHARS);
    }
}
